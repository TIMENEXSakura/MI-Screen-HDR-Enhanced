package dev.local.miuihdr;

import android.media.*;
import android.os.SystemClock;
import java.lang.reflect.*;
import java.nio.ByteBuffer;
import java.util.Arrays;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;

/** Xiaomi retains control of capture, permission, shutdown, muxer and output.
 * All codec operations below run on the original audio thread. Unsupported
 * input/mix/codec combinations retain vendor encoding and timing. */
final class RecorderAudio {
    private static final int AAC=CaptureClock.AAC;
    private static volatile Session current;
    private static volatile Object readOwner;
    // Keep the gain through the last read while finish() drains the encoder.
    private record ReaderGain(Object owner,PcmGain processor,boolean duplicate){}
    private static final ThreadLocal<ReaderGain> readerGain=new ThreadLocal<>();
    private static boolean supported(AudioRecord a){
        return a!=null&&a.getState()==AudioRecord.STATE_INITIALIZED&&(a.getSampleRate()==AudioBufferPolicy.RATE||a.getSampleRate()==RecorderRate.RATE)&&
            a.getAudioFormat()==AudioFormat.ENCODING_PCM_16BIT&&(a.getChannelCount()==1||a.getChannelCount()==2);
    }
    // The vendor sizes both short[] mix inputs and the single-source byte[]
    // from the same codec field immediately before the first read.
    private static void configureReader(Object owner)throws IllegalAccessException{
        AudioRecord tap=(AudioRecord)playback.get(owner),mic=(AudioRecord)other.get(owner);
        if(tap==null&&mic==null)return;
        if((tap!=null&&!supported(tap))||(mic!=null&&!supported(mic)))return;
        int channels=(tap!=null?tap:mic).getChannelCount();
        if(mic!=null&&mic.getChannelCount()!=channels)return;
        int db=RecorderReserve.gain(owner);
        boolean duplicate=channels==1&&RecorderReserve.outputChannels(owner,channels)==2;
        if(db!=0||duplicate)readerGain.set(new ReaderGain(owner,db==0?null:new PcmGain(db),duplicate));
        int old=block.getInt(owner);
        int size=AudioBufferPolicy.readBytes(old,RecorderReserve.block(owner),channels);
        if(size<old)block.setInt(owner,size);
        String source=tap==null?(channels==2?Lang.pick("麦克风双声道","Stereo microphone"):Lang.pick("麦克风","Microphone")):mic==null?(channels==2?Lang.pick("内录双声道","Stereo device audio"):Lang.pick("内录单声道","Mono device audio")):Lang.pick("混录","Mixed audio");
        String capacity=tap==null?Integer.toString(mic.getBufferSizeInFrames()):
            Integer.toString(tap.getBufferSizeInFrames())+(mic==null?"":" / "+mic.getBufferSizeInFrames());
        RecorderHook.audioStatus=source+RecorderReserve.target(owner,tap!=null)+Lang.pick(" · 录屏增益 "," · Recording gain ")+PcmGain.label(db)+Lang.pick(" · 实际缓冲 "," · Actual buffer ")+capacity+Lang.pick(" 帧 · 每次读取 "," frames · Read ")+size/(2*channels)+Lang.pick(" 帧"," frames");
        RecorderCommunication.ping();
    }
    private static volatile boolean installed;
    private static Field playback,other,codecField,block,mux,running,info,pts;
    private static Method drain;
    private static long now(){return SystemClock.elapsedRealtimeNanos()/1000L;}
    private static String reason=Lang.pick("当前录屏版本使用系统音频时序","This recorder uses system audio timing");
    static void unavailable(Throwable failure){
        installed=false;HookRuntime.log("Recorder audio adapter inactive: "+failure);
    }
    static void videoStart(long nanos){
        Session s=current;if(s!=null)s.videoBase=nanos/1000;
        else if(!installed)RecorderHook.audioStatus=reason;
    }
    static boolean active(){Session s=current;return s!=null&&s.owned;}
    static void install(ClassLoader cl,RecorderDex d)throws Exception{
        d.unique("audioValidated",null);
        Method begin=d.method(cl,"audioStart",null),end=d.method(cl,"audioStop",null);
        Method pcm=d.method(cl,"pcm",null),loop=d.method(cl,"audioLoop",null);
        Method write=d.method(cl,"audioWrite",null),position=d.method(cl,"audioPosition",null);
        Method videoClock=d.method(cl,"videoClock",null),videoDrain=d.method(cl,"videoDrain",null);
        Method present=d.method(cl,"present",null);
        drain=d.method(cl,"audioDrain",null);drain.setAccessible(true);
        playback=d.field(cl,"playbackInput",null);other=d.field(cl,"otherInput",null);
        codecField=d.field(cl,"audioCodec",null);mux=d.field(cl,"audioMux",null);
        running=d.field(cl,"audioRunning",null);block=d.field(cl,"audioBlock",null);
        info=d.field(cl,"audioInfo",null);pts=d.field(cl,"audioPts",null);
        Class<?> owner=begin.getDeclaringClass();
        if(pcm.getDeclaringClass()!=owner||drain.getDeclaringClass()!=owner||end.getDeclaringClass()!=owner||
                !write.getDeclaringClass().isAssignableFrom(owner)||mux.equals(running)||playback.equals(other))
            throw new NoSuchMethodException("audio graph");
        for(Field f:new Field[]{playback,other,codecField,mux,running,block,info,pts})
            if(!f.getDeclaringClass().isAssignableFrom(owner))throw new NoSuchFieldException("audio owner");
        for(Method m:new Method[]{loop,drain,videoDrain,d.method(cl,"runCore",null)})
            if(!HookRuntime.deoptimize(m))throw new IllegalStateException("audio caller unavailable");
        for(Method m:owner.getDeclaredMethods())if(Arrays.equals(m.getParameterTypes(),new Class<?>[]{owner,byte[].class,int.class}))
            HookRuntime.deoptimize(m);
        for(Method m:present.getDeclaringClass().getDeclaredMethods())
            if(Arrays.equals(m.getParameterTypes(),new Class<?>[]{present.getDeclaringClass(),long.class}))HookRuntime.deoptimize(m);
        HookRuntime.add(loop,new HookRuntime.Callback(){
            protected void before(HookRuntime.Call c)throws Exception{
                Object owner=readOwner;
                if(owner==null||c.thisObject!=Thread.currentThread())return;
                Session s=current;
                if(s!=null&&s.owner==owner)s.thread=Thread.currentThread();
                configureReader(owner);
            }
            protected void after(HookRuntime.Call c){readerGain.remove();}
        });
        HookRuntime.add(present,new HookRuntime.Callback(){
            protected void before(HookRuntime.Call c){
                Session s=current;
                if(s!=null&&s.videoBase>0&&s.surface==0)s.surface=now();
            }
        });
        HookRuntime.add(videoClock,new HookRuntime.Callback(){
            protected void after(HookRuntime.Call c){
                Session s=current;if(s==null||c.hasThrowable())return;
                s.frame((Long)c.getResult());
                if(s.videoStart!=0)return;
                long raw=(Long)c.args[0],base=s.videoBase,stamp=s.surface,t=now();
                if(s.automatic||stamp==0){
                    long first=RecorderHook.firstCaptureUs(s.automatic);
                    if(first>0&&first<=t&&first>=s.begin-500000)stamp=first;
                }
                if(base==0||base>t||t-base>3000000)base=raw>t-3000000&&raw<=t?raw:t;
                s.videoStart=(stamp>=base-(s.automatic?250000:1000)&&stamp<=t)?stamp:base;
            }
        });
        // The sync decision must compare the current capture clocks. AAC
        // callbacks are queued, so the last packet already written lags behind.
        HookRuntime.add(position,new HookRuntime.Callback(){
            protected void before(HookRuntime.Call c){
                Session s=current;
                if(s!=null&&s.owned&&s.headUs>0&&s.videoStart>0)c.setResult(Math.max(0L,s.headUs-s.videoStart));
            }
        });
        HookRuntime.add(write,new HookRuntime.Callback(){
            protected void before(HookRuntime.Call c)throws Exception{
                Session s=current;
                if(s==null||!s.owned||s.owner!=c.thisObject||Thread.currentThread()!=s.thread)return;
                s.packet(c);
            }
            protected void after(HookRuntime.Call c){
                Session s=current;
                if(s!=null&&s.owner==c.thisObject&&s.outputFrames>=s.endFrame)s.complete.countDown();
            }
        });
        HookRuntime.add(pcm,new HookRuntime.Callback(){
            protected void before(HookRuntime.Call c){
                // Both the vendor encoder (including mixed audio and sync off)
                // and our sync path receive this one post-mix buffer.
                ReaderGain gain=readerGain.get();
                if(gain!=null&&c.thisObject==gain.owner()&&gain.processor()!=null)
                    c.args[0]=gain.processor().process((byte[])c.args[0],(Integer)c.args[1]);
                Session s=current;
                if(s==null||s.owner!=c.thisObject||Thread.currentThread()!=s.thread){
                    // An unexpected vendor codec may keep the encoder even
                    // after configuring stereo on a mono microphone.
                    if(gain!=null&&gain.duplicate()&&c.thisObject==gain.owner()){
                        int bytes=(Integer)c.args[1];
                        if(bytes>0&&bytes<=((byte[])c.args[0]).length&&(bytes&1)==0){
                            PcmFifo copy=new PcmFifo(2*bytes);
                            copy.appendMonoAsStereo((byte[])c.args[0],bytes);
                            ByteBuffer out=ByteBuffer.allocate(2*bytes);
                            copy.copy(out,2*bytes);c.args[0]=out.array();c.args[1]=2*bytes;
                        }
                    }
                    return;
                }
                try{
                    c.setResult(null);
                    s.owned=true;
                    s.read((byte[])c.args[0],(Integer)c.args[1]);
                }catch(Throwable e){
                    // Never retry a chunk that may already be in the encoder.
                    s.closeWarmup();s.primed.countDown();
                    RecorderHook.audioStatus=Lang.pick("系统音频编码失败","System audio encoding failed");
                    c.setThrowable(e instanceof InvocationTargetException&&e.getCause()!=null?e.getCause():e);
                }
            }
        });
        HookRuntime.add(end,new HookRuntime.Callback(){
            protected void before(HookRuntime.Call c){
                Session s=current;
                if(readOwner==c.thisObject)readOwner=null;
                if(s!=null&&s.owner==c.thisObject){s.closeWarmup();s.finish();}
            }
            protected void after(HookRuntime.Call c){
                Session s=current;if(s==null||s.owner!=c.thisObject)return;
                try{
                    if(!s.microphone&&s.packets>0)RecorderReserve.pressure(s.owner,s.capacity,s.worstUs,s.clock.losses);
                    s.report();
                }finally{current=null;RecorderCommunication.ping();}
            }
        });
        HookRuntime.add(begin,new HookRuntime.Callback(){
            protected void before(HookRuntime.Call c)throws Exception{
                Session old=current;if(old!=null)old.closeWarmup();
                current=null;RecorderHook.audioStatus=Lang.pick("沿用系统录音设置","Using system audio settings");
                readOwner=installed?c.thisObject:null;
                if(!installed||(!RecorderHook.audioSync&&!RecorderReserve.auto(c.thisObject)))return;
                AudioRecord tap=(AudioRecord)playback.get(c.thisObject);
                MediaCodec codec=(MediaCodec)codecField.get(c.thisObject);
                boolean mic=tap==null;
                AudioRecord input=(AudioRecord)other.get(c.thisObject);
                if((tap==null)==(input==null))return; // Mixed or silent recording
                if(mic){
                    tap=input;
                    int source=tap.getAudioSource();
                    if(source!=MediaRecorder.AudioSource.MIC&&source!=MediaRecorder.AudioSource.DEFAULT)return;
                }
                if(codec==null||tap.getState()!=AudioRecord.STATE_INITIALIZED||
                        (tap.getChannelCount()!=1&&tap.getChannelCount()!=2)||tap.getAudioFormat()!=AudioFormat.ENCODING_PCM_16BIT||
                        (tap.getSampleRate()!=44100&&tap.getSampleRate()!=48000)||tap.getBufferSizeInFrames()<=0)return;
                // This AAC-LC implementation was measured with a known continuous
                // marker. Other encoders have different priming and must be profiled.
                if(!"c2.android.aac.encoder".equals(codec.getName()))return;
                current=new Session(c.thisObject,tap,codec,mic);
                RecorderHook.audioStatus=mic?Lang.pick("正在同步麦克风","Syncing microphone"):Lang.pick("正在同步系统声音","Syncing device audio");
            }
            protected void after(HookRuntime.Call c)throws Exception{
                if(c.hasThrowable()){Session failed=current;if(failed!=null)failed.closeWarmup();current=null;readOwner=null;return;}
                Session s=current;if(s==null||s.owner!=c.thisObject)return;
                try{s.primed.await(85,TimeUnit.MILLISECONDS);}
                catch(InterruptedException e){Thread.currentThread().interrupt();}
            }
        });
        try{RecorderReserve.install(d.method(cl,"audioInit",null),d,cl,playback,other);}
        catch(Throwable failure){HookRuntime.log("Recording buffer setup unavailable: "+failure);}
        installed=true;
    }

    private static final class Session {
        final Object owner;
        final MediaCodec codec;
        final AudioRecord tap;
        final CaptureClock clock;
        final int capacity;
        final boolean microphone;
        long worstUs;
        int firstBlock;
        boolean announced;
        boolean advanced;
        final boolean automatic;
        final int rate;
        final RecorderWarmup warmup;
        final LoopbackCheck loopback;
        int primingFrames=2*AAC;
        boolean measured;
        String routeInfo="";
        void closeWarmup(){if(warmup!=null)warmup.close();}
        volatile Mp4Timeline.Start edits;
        String profile="";
        int setting;
        final AudioTimestamp stamp=new AudioTimestamp();
        final PcmFifo fifo;
        final CountDownLatch primed=new CountDownLatch(1);
        final long begin=now();
        volatile Thread thread;
        volatile boolean owned;
        volatile long videoBase,surface,videoStart,headUs;
        final CountDownLatch complete=new CountDownLatch(1);
        final int inputBytes,frameBytes;
        final String source;
        final byte[] silence;
        volatile long outputFrames,videoEndUs,endFrame=Long.MAX_VALUE;
        volatile long previous=-1;
        long lastFrame=-1,intervalUs,readFrames,submitted,discarded,stopWait;
        int padding;
        int packets,reads,retries,peak,priming;
        Session(Object o,AudioRecord a,MediaCodec c,boolean mic) {
            microphone=mic;
            rate=a.getSampleRate();
            automatic=RecorderReserve.auto(o);
            inputBytes=2*a.getChannelCount();
            frameBytes=automatic?2*RecorderReserve.outputChannels(o,a.getChannelCount()):inputBytes;
            warmup=automatic&&!mic?new RecorderWarmup(a):null;
            loopback=automatic&&!mic&&rate==48000?new LoopbackCheck():null;
            if(automatic)AacPriming.prepare(rate,frameBytes/2);
            owner=o;tap=a;codec=c;
            capacity=a.getBufferSizeInFrames();
            source=(mic?(inputBytes==4?Lang.pick("麦克风双声道","Stereo microphone"):inputBytes!=frameBytes?Lang.pick("麦克风单声道复制到双声道","Mono microphone duplicated to stereo"):Lang.pick("麦克风","Microphone")):frameBytes==4?Lang.pick("内录双声道","Stereo device audio"):Lang.pick("内录单声道","Mono device audio"))+RecorderReserve.target(o,!mic)+Lang.pick(" · 录屏增益 "," · Recording gain ")+PcmGain.label(RecorderReserve.gain(o));
            silence=new byte[AAC*frameBytes];
            clock=new CaptureClock(a.getSampleRate(),capacity,mic);
            if(automatic)clock.automatic(-1);
            fifo=new PcmFifo(a.getSampleRate()*frameBytes*2);
        }
        void frame(long normalized){
            if(normalized<0||normalized<lastFrame)return;
            long diff=normalized-lastFrame;
            if(lastFrame>=0&&diff>=3000&&diff<=50000)
                intervalUs=intervalUs==0?diff:(intervalUs*7+diff)/8;
            lastFrame=normalized;
            videoEndUs=normalized+intervalUs;
        }
        // Xiaomi releases its display and stops the video and audio tracks
        // on separate workers. Keep the *existing* reader alive just long
        // enough for the last captured samples and delayed AAC units. Never
        // call MediaCodec or the muxer from this stop worker.
        void finish(){
            if(!owned||outputFrames==0||thread==null||!thread.isAlive()||Thread.currentThread()==thread||
                    videoEndUs<=0||!muxReady())return;
            long t=now();
            updateLimit();
            try{
                if(endFrame>outputFrames)complete.await(290,TimeUnit.MILLISECONDS);
            }catch(InterruptedException e){Thread.currentThread().interrupt();}
            finally{stopWait=now()-t;}
        }
        boolean muxReady(){
            try{return mux.getBoolean(owner)&&running.getBoolean(owner);}
            catch(IllegalAccessException ignored){return false;}
        }
        void updateLimit(){
            // Include any final video buffer released concurrently. Round the
            // end to the nearest complete AAC unit, not to a new wall-clock tick.
            long delivered=outputFrames,adjusted=previous-clock.micros(Math.max(0,delivered-AAC));
            Mp4Timeline.Start timeline=edits;
            // Retain the actual recording interval. Calibration affects only
            // the edit list and must never change the number of PCM frames.
            long target=automatic?clock.limit(videoEndUs+(loopback==null?0:Math.max(0,loopback.correction())),0,delivered):
                timeline==null?clock.limit(videoEndUs,adjusted,delivered):
                clock.limit(videoEndUs+timeline.video()-timeline.audio(),0,delivered);
            endFrame=endFrame==Long.MAX_VALUE?target:Math.max(endFrame,target);
            if(endFrame<=delivered)complete.countDown();
        }
        void read(byte[] input,int bytes)throws Exception{
            if(bytes<=0||!running.getBoolean(owner))return;
            if(endFrame!=Long.MAX_VALUE){
                updateLimit();
                if(outputFrames>=endFrame)return;
            }
            if(bytes>input.length||bytes%inputBytes!=0)throw new IllegalArgumentException("PCM alignment");
            long t=now();
            long prior=readFrames;
            if(reads==0)firstBlock=bytes/inputBytes;
            if(reads>=4&&endFrame==Long.MAX_VALUE)worstUs=Math.max(worstUs,t-headUs);
            readFrames+=bytes/inputBytes;reads++;
            // Read after video initialization. Freeze profile with the first packet.
            if(clock.start<0){
                advanced=!automatic&&RecorderHook.advanced;
                if(advanced&&profile.isEmpty()){
                    String route=RecorderHook.syncKey;
                    profile=SyncFit.captureKey(route,microphone,capacity,frameBytes/2);
                    setting=SyncFit.setting(RecorderHook.syncProfiles,profile);
                    clock.fixed(setting);
                }
            }
            if(AudioBufferPolicy.observe(prior,readFrames,clock)){
                int rc=tap.getTimestamp(stamp,AudioTimestamp.TIMEBASE_BOOTTIME);
                clock.observe(readFrames,t,rc==AudioRecord.SUCCESS?stamp.framePosition:0,rc==AudioRecord.SUCCESS?stamp.nanoTime/1000:0);
            }
            if(loopback!=null)loopback.read(input,bytes,inputBytes/2,clock,edits!=null);
            headUs=t;
            if(clock.samples()>=2)primed.countDown();
            if(bytes/inputBytes>fifo.space()/frameBytes)throw new IllegalStateException("Audio encoder blocked for 2 seconds");
            if(inputBytes==frameBytes)fifo.append(input,bytes);
            else fifo.appendMonoAsStereo(input,bytes);
            peak=Math.max(peak,fifo.size());
            if(!mux.getBoolean(owner))drain.invoke(owner);
            if(!mux.getBoolean(owner))return;
            long v=videoStart;
            if(v==0&&t-begin>500000)v=videoBase>0?videoBase:begin;
            boolean firstAnchor=clock.start<0;
            if(firstAnchor&&automatic){
                int measuredFrames=AacPriming.samples(rate,frameBytes/2);
                if(t-begin<350000&&((warmup!=null&&!warmup.queried)||measuredFrames<1))return;
                TeePatch.Result route=warmup==null?null:warmup.route;
                clock.automatic(route==null?-1:route.delayUs());
                routeInfo=microphone?Lang.pick("麦克风采样时钟","Microphone clock"):route==null?Lang.pick("环回查询超时，沿用读取时钟","Loopback check timed out. Using read time"):route.label();
                measured=measuredFrames>0;
                primingFrames=measured?measuredFrames:2*AAC;
            }
            if(!clock.anchor(v,t-begin>(automatic?400000:275000)))return;
            if(firstAnchor&&(automatic||advanced&&RecorderHook.mp4Edits)){
                long a=clock.audioOriginUs-begin,b=v-begin;
                if((automatic||clock.timestamped&&videoStart!=0&&v==videoStart)&&Math.abs(a)<=3000000&&Math.abs(b)<=3000000){
                    Mp4Timeline.Start candidate=new Mp4Timeline.Start(a,b,clock.applied,primingFrames,automatic);
                    if(RecorderEdits.begin(owner,candidate,loopback))edits=candidate;
                }
                if(edits==null){
                    if(!measured||primingFrames%AAC!=0){primingFrames=2*AAC;measured=false;}
                    RecorderHook.editStatus=Lang.pick("起点或文件不可用，已沿用原预热处理","Start time or file unavailable. Using standard priming");
                }
            }
            // Drop only samples captured before the first displayed frame. Do
            // not scan for nonzero PCM: a deliberately silent opening is valid.
            long skip=edits!=null&&!automatic?0:Math.min(fifo.size()/frameBytes,Math.max(0L,clock.start-discarded));
            if(skip>0){fifo.discard((int)skip*frameBytes);discarded+=skip;}
            if(automatic&&discarded>=clock.start&&submitted>=clock.leadingSilence&&endFrame==Long.MAX_VALUE
                    &&!clock.phase.align(fifo,frameBytes/2))return;
            long deadline=now()+6000;
            boolean drained=false;
            while(running.getBoolean(owner)&&now()<deadline){
                long limit=endFrame;
                boolean flush=submitted>=limit;
                if(outputFrames>=limit)break;
                int silentFrames=edits!=null&&!automatic?0:(int)Math.min(AAC,Math.max(0L,clock.leadingSilence-submitted));
                int pcmBytes=(AAC-silentFrames)*frameBytes;
                if(flush?padding>=4:fifo.size()<pcmBytes){if(!drained&&limit!=Long.MAX_VALUE)drain.invoke(owner);break;}
                int index=codec.dequeueInputBuffer(1000);
                if(index<0){
                    retries++;drain.invoke(owner);drained=true;
                    if(!flush&&fifo.size()<=AAC*frameBytes*2)break;
                    continue;
                }
                ByteBuffer in=codec.getInputBuffer(index);
                if(in==null||in.capacity()<AAC*frameBytes)throw new IllegalStateException("AAC input capacity");
                in.clear();
                if(flush)in.put(silence);
                else{
                    if(silentFrames>0)in.put(silence,0,silentFrames*frameBytes);
                    fifo.copy(in,pcmBytes);
                }
                long raw=submitted+(long)padding*AAC;
                long time=automatic?AutoPhase.pts(raw,rate):clock.micros(raw);
                codec.queueInputBuffer(index,0,AAC*frameBytes,time,0);
                // Zero input pushes delayed output out of the encoder, but
                // no extra access unit past the video boundary is muxed.
                if(flush)padding++;
                else{submitted+=AAC;fifo.discard(pcmBytes);}
                pts.setLong(owner,time);
                drain.invoke(owner);drained=true;
            }
            boolean ready=!announced&&packets>0&&clock.timestamped;
            if(reads%88==0||ready)report();
            if(ready){
                announced=true;
                if(advanced||automatic)RecorderCommunication.ping();
            }
        }
        void packet(HookRuntime.Call c)throws Exception{
            MediaCodec.BufferInfo data=(MediaCodec.BufferInfo)info.get(owner);
            if(data.size<=0||(data.flags&MediaCodec.BUFFER_FLAG_CODEC_CONFIG)!=0)return;
            // FDK AAC-LC contributes two warm-up access units (2048 samples).
            // Automatic mode aligns PCM once. Keep encoder pre-roll on disk
            // if the matching MP4 edit handle is available.
            if(priming<primingFrames){
                if(edits==null)c.setResult(null);
                else{
                    data.presentationTimeUs=automatic?AutoPhase.pts(priming,rate):clock.micros(priming);
                    pts.setLong(owner,data.presentationTimeUs);
                }
                priming+=AAC;return;
            }
            if(outputFrames>=endFrame){c.setResult(null);return;}
            long time=automatic?AutoPhase.pts(outputFrames+(edits==null?0:priming),rate):
                edits!=null?clock.micros(outputFrames+priming):
                Math.max(previous+1,clock.nextPacket(outputFrames));
            data.presentationTimeUs=time;pts.setLong(owner,time);
            outputFrames+=AAC;packets++;previous=time;
        }
        void report(){
            String label=automatic?Lang.pick("全自动同步 · ","Automatic · ")+routeInfo+" · AAC "+primingFrames+(measured?Lang.pick(" 帧实测"," frames measured"):Lang.pick(" 帧回退"," frames estimated"))+
                Lang.pick(" · 阶跃修正 "," · Clock corrections: ")+clock.phase.events+Lang.pick(" 次"," times")+(loopback!=null&&edits!=null?" · "+loopback.status():""):edits!=null?Lang.pick("自定义模式 · 保留原始音轨","Custom · Original audio kept"):advanced?
                (setting==Integer.MIN_VALUE?Lang.pick("自定义模式 · 未设置偏移","Custom · No offset"):clock.calibrated?
                Lang.pick("自定义模式 · 声音","Custom · Audio ")+(clock.applied<0?Lang.pick("延后 ","delayed "):Lang.pick("提前 ","advanced "))+SyncFit.label(clock.applied):Lang.pick("自定义模式 · 本次未采用校准值","Custom · No calibration applied"))
                :Lang.pick("已按采样时钟对齐","Aligned to the sample clock");
            RecorderHook.audioStatus=(packets==0?Lang.pick("沿用系统录音设置","Using system audio settings"):
                source+" · "+(clock.timestamped?label:Lang.pick("已按读取时间对齐","Aligned to read time"))+
                Lang.pick(" · 实际缓冲 "," · Actual buffer ")+capacity+Lang.pick(" 帧 · 首次读取 "," frames · First read ")+firstBlock+Lang.pick(" 帧"," frames"))+
                "|profile="+(advanced&&clock.timestamped&&packets>0?profile:"")+" applied="+clock.applied+" pcm="+readFrames+" start="+clock.start+" lag="+clock.transport+" submitted="+submitted+
                " packets="+packets+" retries="+retries+" skips="+clock.rejected+" gaps="+clock.losses+
                " adjust="+clock.correction+" peak="+peak+" base="+(videoBase-begin)+" first="+(videoStart-begin)+
                " capacity="+capacity+" maxReadUs="+worstUs+" warm="+priming+" frames="+fifo.size()/frameBytes+" stop="+stopWait+" last="+videoEndUs+
                " limit="+(endFrame==Long.MAX_VALUE?-1:endFrame)+" flush="+padding;
        }
    }
}
