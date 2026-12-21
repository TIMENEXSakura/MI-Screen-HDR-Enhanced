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
    private record ReaderGain(Object owner,PcmGain processor){}
    private static final ThreadLocal<ReaderGain> readerGain=new ThreadLocal<>();
    private static boolean supported(AudioRecord a){
        return a!=null&&a.getState()==AudioRecord.STATE_INITIALIZED&&a.getSampleRate()==AudioBufferPolicy.RATE&&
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
        if(db!=0)readerGain.set(new ReaderGain(owner,new PcmGain(db)));
        int old=block.getInt(owner);
        int size=AudioBufferPolicy.readBytes(old,RecorderReserve.block(owner),channels);
        if(size<old)block.setInt(owner,size);
        String source=tap==null?"麦克风":mic==null?(channels==2?"内录双声道":"内录单声道"):"混录";
        String capacity=tap==null?Integer.toString(mic.getBufferSizeInFrames()):
            Integer.toString(tap.getBufferSizeInFrames())+(mic==null?"":" / "+mic.getBufferSizeInFrames());
        RecorderHook.audioStatus=source+RecorderReserve.target(owner,tap!=null)+" · 录屏增益 "+PcmGain.label(db)+" · 实际缓冲 "+capacity+" 帧 · 每次读取 "+size/(2*channels)+" 帧";
        RecorderCommunication.ping();
    }
    private static volatile boolean installed;
    private static Field playback,other,codecField,block,mux,running,info,pts;
    private static Method drain;
    private static long now(){return SystemClock.elapsedRealtimeNanos()/1000L;}
    private static String reason="当前录屏版本使用系统音频时序";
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
                if(stamp==0)stamp=RecorderHook.firstCaptureUs();
                if(base==0||base>t||t-base>3000000)base=raw>t-3000000&&raw<=t?raw:t;
                s.videoStart=(stamp>=base-1000&&stamp<=t)?stamp:base;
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
                if(gain!=null&&c.thisObject==gain.owner())
                    c.args[0]=gain.processor().process((byte[])c.args[0],(Integer)c.args[1]);
                Session s=current;if(s==null||s.owner!=c.thisObject||Thread.currentThread()!=s.thread)return;
                try{
                    c.setResult(null);
                    s.owned=true;
                    s.read((byte[])c.args[0],(Integer)c.args[1]);
                }catch(Throwable e){
                    // Never retry a chunk that may already be in the encoder.
                    s.primed.countDown();
                    RecorderHook.audioStatus="系统音频编码失败";
                    c.setThrowable(e instanceof InvocationTargetException&&e.getCause()!=null?e.getCause():e);
                }
            }
        });
        HookRuntime.add(end,new HookRuntime.Callback(){
            protected void before(HookRuntime.Call c){
                Session s=current;
                if(readOwner==c.thisObject)readOwner=null;
                if(s!=null&&s.owner==c.thisObject)s.finish();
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
                current=null;RecorderHook.audioStatus="沿用系统录音设置";
                readOwner=installed?c.thisObject:null;
                if(!installed||!RecorderHook.audioSync)return;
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
                        (tap.getChannelCount()!=1&&(mic||tap.getChannelCount()!=2))||tap.getAudioFormat()!=AudioFormat.ENCODING_PCM_16BIT||
                        tap.getSampleRate()!=44100||tap.getBufferSizeInFrames()<=0)return;
                // This AAC-LC implementation was measured with a known continuous
                // marker. Other encoders have different priming and must be profiled.
                if(!"c2.android.aac.encoder".equals(codec.getName()))return;
                current=new Session(c.thisObject,tap,codec,mic);
                RecorderHook.audioStatus=mic?"正在同步麦克风":"正在同步系统声音";
            }
            protected void after(HookRuntime.Call c)throws Exception{
                if(c.hasThrowable()){current=null;readOwner=null;return;}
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
        boolean precise,advanced;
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
        final int frameBytes;
        final String source;
        final byte[] silence;
        volatile long outputFrames,videoEndUs,endFrame=Long.MAX_VALUE;
        volatile long previous=-1;
        long lastFrame=-1,intervalUs,readFrames,submitted,discarded,stopWait;
        int padding;
        int packets,reads,retries,peak,priming;
        Session(Object o,AudioRecord a,MediaCodec c,boolean mic) {
            microphone=mic;
            owner=o;tap=a;codec=c;
            capacity=a.getBufferSizeInFrames();
            frameBytes=2*a.getChannelCount();
            source=(mic?"麦克风":frameBytes==4?"内录双声道":"内录单声道")+RecorderReserve.target(o,!mic)+" · 录屏增益 "+PcmGain.label(RecorderReserve.gain(o));
            silence=new byte[AAC*frameBytes];
            clock=new CaptureClock(a.getSampleRate(),capacity,mic);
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
            long target=timeline==null?clock.limit(videoEndUs,adjusted,delivered):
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
            if(bytes>input.length||bytes%frameBytes!=0)throw new IllegalArgumentException("PCM alignment");
            long t=now();
            long prior=readFrames;
            if(reads==0)firstBlock=bytes/frameBytes;
            if(reads>=4&&endFrame==Long.MAX_VALUE)worstUs=Math.max(worstUs,t-headUs);
            readFrames+=bytes/frameBytes;reads++;
            // Read after video initialization. Freeze profile with the first packet.
            if(clock.start<0){
                advanced=RecorderHook.advanced;
                precise=RecorderHook.extreme&&!advanced;
                if(advanced&&profile.isEmpty()){
                    String route=RecorderHook.syncKey;
                    profile=SyncFit.captureKey(route,microphone,capacity,frameBytes/2);
                    setting=SyncFit.setting(RecorderHook.syncProfiles,profile);
                    clock.fixed(setting);
                }else if(precise)clock.dynamic();
            }
            if(AudioBufferPolicy.observe(prior,readFrames,clock)){
                int rc=tap.getTimestamp(stamp,AudioTimestamp.TIMEBASE_BOOTTIME);
                clock.observe(readFrames,t,rc==AudioRecord.SUCCESS?stamp.framePosition:0,rc==AudioRecord.SUCCESS?stamp.nanoTime/1000:0);
            }
            headUs=t;
            if(clock.samples()>=2)primed.countDown();
            if(bytes>fifo.space())throw new IllegalStateException("Audio encoder blocked for 2 seconds");
            fifo.append(input,bytes);peak=Math.max(peak,fifo.size());
            if(!mux.getBoolean(owner))drain.invoke(owner);
            if(!mux.getBoolean(owner))return;
            long v=videoStart;
            if(v==0&&t-begin>500000)v=videoBase>0?videoBase:begin;
            boolean firstAnchor=clock.start<0;
            if(!clock.anchor(v,t-begin>275000))return;
            if(firstAnchor&&advanced&&RecorderHook.mp4Edits){
                long a=clock.audioOriginUs-begin,b=v-begin;
                if(clock.timestamped&&videoStart!=0&&v==videoStart&&Math.abs(a)<=3000000&&Math.abs(b)<=3000000){
                    Mp4Timeline.Start candidate=new Mp4Timeline.Start(a,b,clock.applied,2*AAC);
                    if(RecorderEdits.begin(owner,candidate))edits=candidate;
                }
                if(edits==null)RecorderHook.editStatus="起点或文件不可用，已沿用原同步方式";
            }
            // Drop only samples captured before the first displayed frame. Do
            // not scan for nonzero PCM: a deliberately silent opening is valid.
            long skip=edits!=null?0:Math.min(fifo.size()/frameBytes,Math.max(0L,clock.start-discarded));
            if(skip>0){fifo.discard((int)skip*frameBytes);discarded+=skip;}
            long deadline=now()+6000;
            boolean drained=false;
            while(running.getBoolean(owner)&&now()<deadline){
                long limit=endFrame;
                boolean flush=submitted>=limit;
                if(outputFrames>=limit)break;
                int silentFrames=edits!=null?0:(int)Math.min(AAC,Math.max(0L,clock.leadingSilence-submitted));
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
                long time=clock.micros(submitted+(long)padding*AAC);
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
                if(advanced)RecorderCommunication.ping();
            }
        }
        void packet(HookRuntime.Call c)throws Exception{
            MediaCodec.BufferInfo data=(MediaCodec.BufferInfo)info.get(owner);
            if(data.size<=0||(data.flags&MediaCodec.BUFFER_FLAG_CODEC_CONFIG)!=0)return;
            // FDK AAC-LC contributes two warm-up access units (2048 samples).
            // In metadata mode keep both for decoder pre-roll. No captured
            // samples are discarded, advanced or padded for synchronization.
            if(priming<2*AAC){
                if(edits==null)c.setResult(null);
                else{
                    data.presentationTimeUs=clock.micros(priming);
                    pts.setLong(owner,data.presentationTimeUs);
                }
                priming+=AAC;return;
            }
            if(outputFrames>=endFrame){c.setResult(null);return;}
            long time=edits!=null?clock.micros(outputFrames+priming):
                Math.max(previous+1,clock.nextPacket(outputFrames));
            data.presentationTimeUs=time;pts.setLong(owner,time);
            outputFrames+=AAC;packets++;previous=time;
        }
        void report(){
            String label=edits!=null?"高级校准 · 保留原始音轨":precise?"极限模式 · 动态同步":advanced?
                (setting==Integer.MIN_VALUE?"高级校准 · 未设置偏移":clock.calibrated?
                "高级校准 · 声音"+(clock.applied<0?"延后 ":"提前 ")+SyncFit.label(clock.applied):"高级校准 · 本次未采用校准值")
                :"已按采样时钟对齐";
            RecorderHook.audioStatus=(packets==0?"沿用系统录音设置":
                source+" · "+(clock.timestamped?label:"已按读取时间对齐")+
                " · 实际缓冲 "+capacity+" 帧 · 首次读取 "+firstBlock+" 帧")+
                "|profile="+(advanced&&clock.timestamped&&packets>0?profile:"")+" applied="+clock.applied+" pcm="+readFrames+" start="+clock.start+" lag="+clock.transport+" submitted="+submitted+
                " packets="+packets+" retries="+retries+" skips="+clock.rejected+" gaps="+clock.losses+
                " adjust="+clock.correction+" peak="+peak+" base="+(videoBase-begin)+" first="+(videoStart-begin)+
                " capacity="+capacity+" maxReadUs="+worstUs+" warm="+priming+" frames="+fifo.size()/frameBytes+" stop="+stopWait+" last="+videoEndUs+
                " limit="+(endFrame==Long.MAX_VALUE?-1:endFrame)+" flush="+padding;
        }
    }
}
