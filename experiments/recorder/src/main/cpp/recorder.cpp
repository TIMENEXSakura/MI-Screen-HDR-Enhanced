#include "graphics.h"
#include "frame_gate.h"
#include "fixed_cadence.h"
#include "fence_wait.h"
#include "capture_frame.h"
#include "capture_origin.h"
#include <android/native_window_jni.h>
#include <android/log.h>
#include <media/NdkImageReader.h>
#include <jni.h>
#include <poll.h>
#include <unistd.h>
#include <cerrno>
#include <thread>
#include <mutex>
#include <condition_variable>
#include <chrono>
#include <ctime>
#include <sstream>
#include <iomanip>
#include <utility>

namespace {
using Clock=std::chrono::steady_clock;
std::string jsonString(const std::string& value) {
    std::ostringstream out; out<<'"';
    for(unsigned char c:value) {
        if(c=='"'||c=='\\') out<<'\\'<<c;
        else if(c<32) out<<"\\u"<<std::hex<<std::setw(4)<<std::setfill('0')<<static_cast<int>(c)<<std::dec;
        else out<<c;
    }
    return out.str()+'"';
}
struct ReleaseCapture { void operator()(AImage* image,int fence) const { AImage_deleteAsync(image,fence); } };
using PendingImage=CaptureFrame<AImage,ReleaseCapture>;
class Engine {
    AImageReader* reader=nullptr;
    ANativeWindow* encoder=nullptr;
    ANativeWindow* input=nullptr;
    std::thread thread;
    std::mutex mutex;
    std::condition_variable wake;
    bool quitting=false, available=false, initialized=false, active=true;
    int64_t baseTimestamp=0, firstTimestamp=0, firstCaptureUs=0, producerUs=0;
    std::string error, driver;
    uint64_t acquired=0, rendered=0, rateLimited=0, badTimestamps=0;
    uint64_t fenceTimeouts=0, repeated=0, missed=0, generation=0;
    bool fixedRate=false;
    static int64_t nowNs(){
        return std::chrono::duration_cast<std::chrono::nanoseconds>(Clock::now().time_since_epoch()).count();
    }
    int fenceTimeoutMs=2000;
    bool fatalTimeout=false;
    std::string warning;
    double totalMs=0, maxMs=0;
    int width=0,height=0,fps=0;
    bool vulkan=false;
    int hs=0, source=0;
    bool hlg=false;
    uint64_t hdrFrames=0;
    static void onImage(void* context,AImageReader*) {
        auto* self=static_cast<Engine*>(context);
        std::lock_guard<std::mutex> lock(self->mutex);
        self->available=true; self->wake.notify_all();
    }
    void run() {
        auto renderer=vulkan?makeVulkan():makeGles();
        try {
            renderer->hs=hs*.1f;renderer->hlg=hlg;
            renderer->init(encoder,width,height);
            { std::lock_guard<std::mutex> lock(mutex); driver=renderer->description; initialized=true; wake.notify_all(); }
            FrameGate gate(fps);
            FixedCadence cadence(fps);
            ImagePtr held;
            int heldColor=0;
            uint64_t epoch=0;
            bool fixed=false;
            int64_t previousInput=0;
            auto submit=[&](ImagePtr image,int encoding,int64_t pts,bool duplicate){
                {std::lock_guard<std::mutex> lock(mutex);
                 if(quitting||!active||epoch!=generation)return;}
                auto start=Clock::now();
                renderer->render(std::move(image),pts);
                double ms=std::chrono::duration<double,std::milli>(Clock::now()-start).count();
                std::lock_guard<std::mutex> lock(mutex);
                rendered++;if(duplicate)repeated++;
                source=encoding;if(encoding>=1&&encoding<=3)hdrFrames++;
                totalMs+=ms;maxMs=std::max(maxMs,ms);
            };
            auto repeat=[&](){
                if(held)submit(held,heldColor,cadence.take(),true);
            };
            while(true) {
                {
                    std::unique_lock<std::mutex> lock(mutex);
                    if(epoch!=generation){
                        epoch=generation;held.reset();previousInput=0;gate.reset();
                    }
                    fixed=fixedRate&&active;
                    if(fixed&&held){
                        // A steady deadline drives the encoder even when the screen
                        // stops producing callbacks. Never sleep relative to render time.
                        auto due=Clock::time_point(std::chrono::nanoseconds(cadence.deadline()));
                        wake.wait_until(lock,due,[&]{return quitting||generation!=epoch;});
                    }else wake.wait(lock,[&]{return quitting||available||generation!=epoch;});
                    if(quitting)break;
                    if(generation!=epoch)continue;
                    available=false;
                }
                if(held){
                    const auto now=nowNs();
                    auto lost=cadence.recover(now);
                    if(lost){
                        std::lock_guard<std::mutex> lock(mutex);
                        missed+=lost;warning="Encoder fell behind fixed cadence";
                    }
                    // Give a new capture its own current slot after a scheduling
                    // stall. Do not compress the wall-clock gap into one frame.
                    for(auto n=cadence.backlog(now);n>0;--n)repeat();
                }
                // Acquire each image/fence pair separately. Some implementations
                // of acquireLatestImageAsync reuse the newest fd while releasing
                // older images; never rely on that path for fence ownership.
                auto pending=acquireNewestFrame<PendingImage>([&] {
                    AImage* raw=nullptr;int fence=-1;
                    auto result=AImageReader_acquireNextImageAsync(reader,&raw,&fence);
                    if(result==AMEDIA_IMGREADER_NO_BUFFER_AVAILABLE)return PendingImage{};
                    require(result==AMEDIA_OK&&raw,"Cannot acquire capture image: "+std::to_string(result));
                    return PendingImage{raw,fence};
                },6);
                if(!pending){repeat();continue;}
                // A bounded drain may leave queued input; probe it once more even
                // if the producer has stopped sending onImageAvailable callbacks.
                if(!fixed){std::lock_guard<std::mutex> lock(mutex);available=true;}
                const int fence=pending.fence;
                if(fence>=0) {
                    int limit;bool fatal;
                    {std::lock_guard<std::mutex> lock(mutex);limit=fenceTimeoutMs;fatal=fatalTimeout;}
                    auto waited=waitCaptureFence(fence,limit,[&]{
                        {std::lock_guard<std::mutex> lock(mutex);if(quitting||!active||generation!=epoch)return true;}
                        // Never read pixels while their producer is still writing.
                        if(held&&nowNs()>=cadence.deadline()+1'000'000'000LL/fps)repeat();
                        return false;
                    },held?std::max(1,500/fps):50);
                    if(waited.state==FenceState::Cancelled)continue;
                    if(waited.state==FenceState::TimedOut) {
                        uint64_t count;
                        {std::lock_guard<std::mutex> lock(mutex);count=++fenceTimeouts;warning="Input frame wait timed out after "+std::to_string(waited.elapsedMs)+" ms; frame skipped";}
                        if(fatal)throw std::runtime_error("Capture producer fence timed out (stop-on-timeout enabled)");
                        if(count==1 || count%10==0)__android_log_print(ANDROID_LOG_WARN,"MiuiHdrRecorder","Input fence timeout: waited=%d ms, skipped=%llu; recording continues",waited.elapsedMs,static_cast<unsigned long long>(count));
                        continue;
                    }
                    require(waited.state==FenceState::Ready,"Capture fence wait failed: errno="+std::to_string(waited.error)+", events="+std::to_string(waited.events)+", waited_ms="+std::to_string(waited.elapsedMs));
                }
                pending.ready();auto image=imagePtr(pending.releaseImage());
                int64_t timestamp=0;
                require(AImage_getTimestamp(image.get(),&timestamp)==AMEDIA_OK,"Missing capture timestamp");
                int64_t outputTimestamp=timestamp;
                { std::lock_guard<std::mutex> lock(mutex);
                  if(!active||generation!=epoch) continue;
                  if(baseTimestamp>0) { if(firstTimestamp==0) firstTimestamp=timestamp; outputTimestamp=baseTimestamp+timestamp-firstTimestamp; }
                }
                FrameGate::Result decision=fixed?
                    (timestamp>previousInput?FrameGate::Accepted:FrameGate::Invalid):gate.accept(timestamp);
                { std::lock_guard<std::mutex> lock(mutex); acquired++; if(decision==FrameGate::RateLimited) rateLimited++; if(decision==FrameGate::Invalid) badTimestamps++; }
                if(decision!=FrameGate::Accepted){repeat();continue;}
                previousInput=timestamp;
                // Capture the first accepted frame, not the time the encoder was configured.
                if(!firstCaptureUs) {
                    timespec boot{},mono{};clock_gettime(CLOCK_MONOTONIC,&mono);clock_gettime(CLOCK_BOOTTIME,&boot);
                    std::lock_guard<std::mutex> lock(mutex);
                    firstCaptureUs=boot.tv_sec*1000000LL+boot.tv_nsec/1000;
                    producerUs=captureOriginUs(timestamp,mono.tv_sec*1000000000LL+mono.tv_nsec,
                        boot.tv_sec*1000000000LL+boot.tv_nsec);
                }
                AHardwareBuffer* buffer=nullptr; require(AImage_getHardwareBuffer(image.get(),&buffer)==AMEDIA_OK && buffer,"Missing capture hardware buffer");
                AHardwareBuffer_Desc desc{}; AHardwareBuffer_describe(buffer,&desc);
                int encoding=hs?colorSource(image.get()):0;
                require((hs&&(desc.format==AHARDWAREBUFFER_FORMAT_R10G10B10A2_UNORM||desc.format==AHARDWAREBUFFER_FORMAT_R16G16B16A16_FLOAT))||desc.format==AHARDWAREBUFFER_FORMAT_R8G8B8A8_UNORM || desc.format==AHARDWAREBUFFER_FORMAT_R8G8B8X8_UNORM,"Unsupported capture buffer format");
                AImageCropRect crop{}; require(AImage_getCropRect(image.get(),&crop)==AMEDIA_OK && crop.left>=0 && crop.top>=0 && crop.right>crop.left && crop.bottom>crop.top && crop.right<=static_cast<int32_t>(desc.width) && crop.bottom<=static_cast<int32_t>(desc.height),"Invalid capture crop");
                if(fixed){
                    if(!held)cadence.begin(nowNs(),outputTimestamp);
                    held=image;heldColor=encoding;
                    outputTimestamp=cadence.take();
                }
                submit(std::move(image),encoding,outputTimestamp,false);
            }
            renderer->finish();
        } catch(const std::exception& e) {
            std::lock_guard<std::mutex> lock(mutex); error=e.what(); initialized=true; wake.notify_all();
        }
        // GPU objects and EGL contexts are destroyed on their owning worker.
        renderer.reset();
    }
public:
    void init(ANativeWindow* window,int w,int h,int rate,bool vk,int ratio=0,bool useHlg=false) {
        hlg=useHlg;
        hs=ratio;
        encoder=window; width=w; height=h; fps=rate; vulkan=vk;
        require(w>0 && h>0 && w<=8192 && h<=8192 && (rate>=1 && rate<=240),"Invalid capture settings");
        if(hs) {
            require(hs>=10&&hs<=80,"Invalid HS ratio");
            require(AImageReader_newWithDataSpace(width,height,AHARDWAREBUFFER_USAGE_GPU_SAMPLED_IMAGE,6,
                AHARDWAREBUFFER_FORMAT_R10G10B10A2_UNORM,ADATASPACE_BT2020_PQ,&reader)==AMEDIA_OK,"10-bit reader unavailable");
        }else require(AImageReader_newWithUsage(width,height,AIMAGE_FORMAT_RGBA_8888,AHARDWAREBUFFER_USAGE_GPU_SAMPLED_IMAGE,6,&reader)==AMEDIA_OK,"RGBA capture reader unavailable");
        require(AImageReader_getWindow(reader,&input)==AMEDIA_OK && input,"Capture input Surface unavailable");
        AImageReader_ImageListener listener{this,onImage}; require(AImageReader_setImageListener(reader,&listener)==AMEDIA_OK,"Capture listener unavailable");
        thread=std::thread([this]{run();});
        std::unique_lock<std::mutex> lock(mutex); wake.wait(lock,[&]{return initialized;}); require(error.empty(),error);
    }
    ANativeWindow* window() const { return input; }
    void configure(bool enabled,int64_t base) {
        std::lock_guard<std::mutex> lock(mutex);
        if(active!=enabled||(base>0&&baseTimestamp!=base))++generation;
        active=enabled;
        if(base>0 && baseTimestamp!=base) { baseTimestamp=base; firstTimestamp=0; }
        wake.notify_all();
    }
    void setFixedRate(bool fixed){
        std::lock_guard<std::mutex> lock(mutex);
        fixedRate=fixed;++generation;wake.notify_all();
    }
    void setInputWait(int milliseconds,bool fatal) {
        require(milliseconds==500||milliseconds==1000||milliseconds==2000||milliseconds==5000||milliseconds==10000,"Invalid frame wait duration");
        std::lock_guard<std::mutex> lock(mutex);fenceTimeoutMs=milliseconds;fatalTimeout=fatal;
    }
    void requestStop() { std::lock_guard<std::mutex> lock(mutex); quitting=true; wake.notify_all(); }
    void stop() {
        requestStop();
        if(thread.joinable()) thread.join();
    }
    std::string stats() {
        std::lock_guard<std::mutex> lock(mutex);
        std::ostringstream out;
        out<<"{\"backend\":"<<jsonString(vulkan?"vulkan":"gles")<<",\"driver\":"<<jsonString(driver)
           <<",\"hs\":"<<hs<<",\"source\":"<<source<<",\"hdr_frames\":"<<hdrFrames
           <<",\"fixed_fps\":"<<(fixedRate?fps:0)<<",\"repeated\":"<<repeated<<",\"missed\":"<<missed
           <<",\"acquired\":"<<acquired<<",\"first_capture_us\":"<<firstCaptureUs<<",\"producer_us\":"<<producerUs<<",\"submitted\":"<<rendered<<",\"rate_limited\":"<<rateLimited
           <<",\"invalid_timestamps\":"<<badTimestamps<<",\"submit_and_wait_ms_mean\":"<<(rendered?totalMs/rendered:0)
           <<",\"submit_and_wait_ms_max\":"<<maxMs<<",\"fence_timeouts\":"<<fenceTimeouts<<",\"fence_timeout_ms\":"<<fenceTimeoutMs
           <<",\"warning\":"<<jsonString(warning)<<",\"error\":"<<jsonString(error)<<"}";
        return out.str();
    }
    ~Engine() { stop(); if(reader) AImageReader_delete(reader); if(encoder) ANativeWindow_release(encoder); }
};
void fail(JNIEnv* env,const char* message) { env->ThrowNew(env->FindClass("java/lang/IllegalStateException"),message); }
}
extern "C" JNIEXPORT jlong JNICALL Java_dev_local_recorderlab_NativeBridge_create(JNIEnv* env,jclass,jobject surface,jint width,jint height,jint fps,jboolean vulkan) {
    try {
        auto engine=std::make_unique<Engine>(); ANativeWindow* window=ANativeWindow_fromSurface(env,surface);
        require(window!=nullptr,"Encoder surface unavailable"); engine->init(window,width,height,fps,vulkan);
        return reinterpret_cast<jlong>(engine.release());
    } catch(const std::exception& e) { fail(env,e.what()); return 0; }
}
extern "C" JNIEXPORT jlong JNICALL Java_dev_local_recorderlab_NativeBridge_createHdr(JNIEnv* env,jclass,jobject surface,jint width,jint height,jint fps,jboolean vulkan,jint hs,jboolean hlg) {
    try {
        auto engine=std::make_unique<Engine>(); ANativeWindow* window=ANativeWindow_fromSurface(env,surface);
        require(window!=nullptr,"Encoder surface unavailable"); engine->init(window,width,height,fps,vulkan,hs,hlg);
        return reinterpret_cast<jlong>(engine.release());
    } catch(const std::exception& e) { fail(env,e.what()); return 0; }
}
extern "C" JNIEXPORT jobject JNICALL Java_dev_local_recorderlab_NativeBridge_inputSurface(JNIEnv* env,jclass,jlong handle) {
    if(!handle) { fail(env,"No capture engine"); return nullptr; }
    return ANativeWindow_toSurface(env,reinterpret_cast<Engine*>(handle)->window());
}
extern "C" JNIEXPORT jstring JNICALL Java_dev_local_recorderlab_NativeBridge_stats(JNIEnv* env,jclass,jlong handle) {
    if(!handle) return env->NewStringUTF("{}");
    return env->NewStringUTF(reinterpret_cast<Engine*>(handle)->stats().c_str());
}
extern "C" JNIEXPORT jstring JNICALL Java_dev_local_recorderlab_NativeBridge_stop(JNIEnv* env,jclass,jlong handle) {
    if(!handle) return env->NewStringUTF("{}");
    std::unique_ptr<Engine> engine(reinterpret_cast<Engine*>(handle)); engine->stop();
    return env->NewStringUTF(engine->stats().c_str());
}

extern "C" JNIEXPORT void JNICALL Java_dev_local_recorderlab_NativeBridge_configure(JNIEnv*,jclass,jlong handle,jboolean active,jlong base) {
    if(handle) reinterpret_cast<Engine*>(handle)->configure(active,base);
}
extern "C" JNIEXPORT void JNICALL Java_dev_local_recorderlab_NativeBridge_requestStop(JNIEnv*,jclass,jlong handle) {
    if(handle) reinterpret_cast<Engine*>(handle)->requestStop();
}
extern "C" JNIEXPORT void JNICALL Java_dev_local_recorderlab_NativeBridge_setInputWait(JNIEnv* env,jclass,jlong handle,jint milliseconds,jboolean fatal) {
    try {require(handle!=0,"No capture engine");reinterpret_cast<Engine*>(handle)->setInputWait(milliseconds,fatal);}
    catch(const std::exception& e){fail(env,e.what());}
}

extern "C" JNIEXPORT void JNICALL Java_dev_local_recorderlab_NativeBridge_setFixedRate(JNIEnv*,jclass,jlong handle,jboolean fixed) {
    if(handle) reinterpret_cast<Engine*>(handle)->setFixedRate(fixed);
}
