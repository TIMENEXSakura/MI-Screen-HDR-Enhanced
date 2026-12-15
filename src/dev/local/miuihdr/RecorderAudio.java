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
 * input/mix/codec combinations keep the entire vendor path. */
final class RecorderAudio {
    private static final int AAC=CaptureClock.AAC, BYTES=2;
    private static volatile Session current;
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
                Session s=current;
                if(s==null||c.thisObject!=Thread.currentThread())return;
                s.thread=Thread.currentThread();
                // One AAC access unit per read; the hardware record buffer stays intact.
                if(block.getInt(s.owner)>=AAC*BYTES)block.setInt(s.owner,AAC*BYTES);
            }
        });
        HookRuntime.add(present,new HookRuntime.Callback(){
            protected void before(HookRuntime.Call c){
                Session s=current;
                if(s!=null&&s.videoBase>0&&s.surface==0)s.surface=now();
            }
        });
        HookRuntime.add(videoClock,new HookRuntime.Callback(){
            protected void after(HookRuntime.Call c){
                Session s=current;if(s==null||s.videoStart!=0||c.hasThrowable())return;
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
        });
        HookRuntime.add(pcm,new HookRuntime.Callback(){
            protected void before(HookRuntime.Call c){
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
            protected void after(HookRuntime.Call c){
                Session s=current;if(s==null||s.owner!=c.thisObject)return;
                try{s.report();}finally{current=null;RecorderCommunication.ping();}
            }
        });
        HookRuntime.add(begin,new HookRuntime.Callback(){
            protected void before(HookRuntime.Call c)throws Exception{
                if(!installed||!RecorderHook.audioSync){RecorderHook.audioStatus="采用系统音频时序";return;}
                current=null;RecorderHook.audioStatus="采用系统音频时序";
                AudioRecord tap=(AudioRecord)playback.get(c.thisObject);
                MediaCodec codec=(MediaCodec)codecField.get(c.thisObject);
                if(tap==null||other.get(c.thisObject)!=null||codec==null||tap.getState()!=AudioRecord.STATE_INITIALIZED||
                        tap.getChannelCount()!=1||tap.getAudioFormat()!=AudioFormat.ENCODING_PCM_16BIT||
                        tap.getSampleRate()!=44100||tap.getBufferSizeInFrames()<=0)return;
                // This AAC-LC implementation was measured with a known continuous
                // marker. Other encoders have different priming and must be profiled.
                if(!"c2.android.aac.encoder".equals(codec.getName()))return;
                current=new Session(c.thisObject,tap,codec);
            }
            protected void after(HookRuntime.Call c)throws Exception{
                Session s=current;if(s==null||s.owner!=c.thisObject)return;
                if(c.hasThrowable()){current=null;return;}
                try{s.primed.await(85,TimeUnit.MILLISECONDS);}
                catch(InterruptedException e){Thread.currentThread().interrupt();}
            }
        });
        installed=true;
    }

    private static final class Session {
        final Object owner;
        final MediaCodec codec;
        final AudioRecord tap;
        final CaptureClock clock;
        final AudioTimestamp stamp=new AudioTimestamp();
        final PcmFifo fifo;
        final CountDownLatch primed=new CountDownLatch(1);
        final long begin=now();
        volatile Thread thread;
        volatile boolean owned;
        volatile long videoBase,surface,videoStart,headUs;
        long readFrames,submitted,outputFrames,discarded,previous=-1;
        int packets,reads,retries,peak,priming;
        Session(Object o,AudioRecord a,MediaCodec c) {
            owner=o;tap=a;codec=c;
            clock=new CaptureClock(a.getSampleRate(),a.getBufferSizeInFrames());
            fifo=new PcmFifo(a.getSampleRate()*BYTES*2);
        }
        void read(byte[] input,int bytes)throws Exception{
            if(bytes<=0||!running.getBoolean(owner))return;
            if(bytes>input.length||bytes%BYTES!=0)throw new IllegalArgumentException("PCM alignment");
            long t=now();
            readFrames+=bytes/BYTES;reads++;
            if(reads<16||reads%4==0){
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
            if(!clock.anchor(v,t-begin>275000))return;
            // Drop only samples captured before the first displayed frame. Do
            // not scan for nonzero PCM: a deliberately silent opening is valid.
            long skip=Math.min(fifo.size()/BYTES,Math.max(0L,clock.start-discarded));
            if(skip>0){fifo.discard((int)skip*BYTES);discarded+=skip;}
            if(fifo.size()<AAC*BYTES){drain.invoke(owner);return;}
            long deadline=now()+14000;
            while(fifo.size()>=AAC*BYTES&&running.getBoolean(owner)&&now()<deadline){
                int index=codec.dequeueInputBuffer(2200);
                if(index<0){
                    retries++;drain.invoke(owner);
                    continue;
                }
                ByteBuffer in=codec.getInputBuffer(index);
                if(in==null||in.capacity()<AAC*BYTES)throw new IllegalStateException("AAC input capacity");
                in.clear();fifo.copy(in,AAC*BYTES);
                long time=clock.micros(submitted);
                codec.queueInputBuffer(index,0,AAC*BYTES,time,0);
                submitted+=AAC;fifo.discard(AAC*BYTES);
                pts.setLong(owner,time);
                drain.invoke(owner);
            }
            if(reads%44==0||reads==12)report();
        }
        void packet(HookRuntime.Call c)throws Exception{
            MediaCodec.BufferInfo data=(MediaCodec.BufferInfo)info.get(owner);
            if(data.size<=0||(data.flags&MediaCodec.BUFFER_FLAG_CODEC_CONFIG)!=0)return;
            // FDK AAC-LC contributes two warm-up access units (2048 samples).
            // Omit these before the muxer, leaving the first captured PCM intact.
            if(priming<2*AAC){
                priming+=AAC;c.setResult(null);return;
            }
            long time=Math.max(previous+1,clock.nextPacket(outputFrames));
            data.presentationTimeUs=time;pts.setLong(owner,time);
            outputFrames+=AAC;packets++;previous=time;
        }
        void report(){
            RecorderHook.audioStatus=(packets==0?"采用系统音频时序":clock.timestamped?"系统声音已按采样时钟对齐":"系统声音已按读取时间对齐")+
                "|pcm="+readFrames+" start="+clock.start+" lag="+clock.transport+" submitted="+submitted+
                " packets="+packets+" retries="+retries+" skips="+clock.rejected+" gaps="+clock.losses+
                " adjust="+clock.correction+" peak="+peak+" base="+(videoBase-begin)+" first="+(videoStart-begin)+
                " warm="+priming+" frames="+fifo.size()/BYTES;
        }
    }
}
