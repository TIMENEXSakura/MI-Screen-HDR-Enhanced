#include <aaudio/AAudio.h>
#include <jni.h>
#include <atomic>
#include <cmath>
#include <vector>
#include <ctime>

namespace {
// Playback and JNI calls belong to the calibration activity only. Generate
// samples before launch. The low latency callback only copies stereo PCM.
AAudioStream* player=nullptr;
std::atomic<bool> failed{false};
std::vector<int16_t> samples;
size_t cursor=0;
int64_t origin=0, last=0;
aaudio_data_callback_result_t audio(AAudioStream*,void*,void* data,int32_t frames){
    auto dst=static_cast<int16_t*>(data);
    for(int i=0;i<frames;i++){
        int16_t v=cursor<samples.size()?samples[cursor++]:0;
        *dst++=v;*dst++=v;
    }
    return AAUDIO_CALLBACK_RESULT_CONTINUE;
}
void error(AAudioStream*,void*,aaudio_result_t){failed.store(true);}
void closePlayer(){
    if(player){AAudioStream_requestStop(player);AAudioStream_close(player);player=nullptr;}
    cursor=origin=last=0;
}
bool start(int frames){
    AAudioStreamBuilder* b=nullptr;
    if(AAudio_createStreamBuilder(&b)!=AAUDIO_OK)return false;
    AAudioStreamBuilder_setPackageName(b,"dev.local.miuihdr");
    AAudioStreamBuilder_setDirection(b,AAUDIO_DIRECTION_OUTPUT);
    AAudioStreamBuilder_setFormat(b,AAUDIO_FORMAT_PCM_I16);
    AAudioStreamBuilder_setChannelCount(b,2);
    AAudioStreamBuilder_setSampleRate(b,48000);
    AAudioStreamBuilder_setSharingMode(b,AAUDIO_SHARING_MODE_SHARED);
    AAudioStreamBuilder_setPerformanceMode(b,AAUDIO_PERFORMANCE_MODE_LOW_LATENCY);
    AAudioStreamBuilder_setUsage(b,AAUDIO_USAGE_GAME);
    AAudioStreamBuilder_setContentType(b,AAUDIO_CONTENT_TYPE_MUSIC);
    AAudioStreamBuilder_setAllowedCapturePolicy(b,AAUDIO_ALLOW_CAPTURE_BY_ALL);
    AAudioStreamBuilder_setBufferCapacityInFrames(b,frames);
    AAudioStreamBuilder_setFramesPerDataCallback(b,frames);
    AAudioStreamBuilder_setDataCallback(b,audio,nullptr);
    AAudioStreamBuilder_setErrorCallback(b,error,nullptr);
    failed.store(false);
    auto result=AAudioStreamBuilder_openStream(b,&player);
    AAudioStreamBuilder_delete(b);
    if(result!=AAUDIO_OK)return false;
    AAudioStream_setBufferSizeInFrames(player,frames);
    if(AAudioStream_getChannelCount(player)!=2||AAudioStream_getSampleRate(player)!=48000||
       AAudioStream_getFormat(player)!=AAUDIO_FORMAT_PCM_I16||AAudioStream_requestStart(player)!=AAUDIO_OK){
        closePlayer();return false;
    }
    return true;
}
}
extern "C" JNIEXPORT jboolean JNICALL Java_dev_local_miuihdr_SyncActivity_begin(JNIEnv* env,jclass,jintArray markers){
    closePlayer();
    samples.assign(48000*15,0);
    for(jsize i=0;i<env->GetArrayLength(markers);i++){
        jint ms;env->GetIntArrayRegion(markers,i,1,&ms);
        if(ms<0||ms>14500)return false;
        for(int j=0;j<4800;j++)samples[ms*48+j]=int16_t(4000*std::sin(j*2*M_PI/48));
    }
    return start(48)||start(96);
}
extern "C" JNIEXPORT jlong JNICALL Java_dev_local_miuihdr_SyncActivity_position(JNIEnv*,jclass,jlong expected){
    if(!player||failed.load())return -2;
    int64_t frame=0,stamp=0;
    if(AAudioStream_getTimestamp(player,CLOCK_MONOTONIC,&frame,&stamp)==AAUDIO_OK &&
       frame>=0 && stamp>last && std::abs(expected-stamp)<250000000){
        last=stamp;origin=stamp-frame*1000000000LL/48000;
    }
    return last&&expected-last<300000000?(expected-origin)/1000:-1;
}
extern "C" JNIEXPORT jint JNICALL Java_dev_local_miuihdr_SyncActivity_end(JNIEnv*,jclass){
    int n=player?AAudioStream_getXRunCount(player):0;
    closePlayer();
    return n;
}
