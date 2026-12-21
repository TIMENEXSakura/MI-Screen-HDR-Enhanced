package dev.local.miuihdr;

import android.media.*;
import android.os.SystemClock;
import java.util.concurrent.*;

/** One silent playback track for an automatic playback recording. No focus
 * request, routing changes or extra capture stream. All track operations are
 * serialized off the recorder's audio thread, including aborts during startup. */
final class RecorderWarmup {
    private static final ScheduledExecutorService io=Executors.newSingleThreadScheduledExecutor(task->{
        Thread thread=new Thread(task,"mi-recorder-startup");thread.setDaemon(true);return thread;
    });
    private volatile boolean done;
    private AudioTrack silence;
    private ScheduledFuture<?> guard;
    volatile TeePatch.Result route;
    volatile boolean queried;
    volatile boolean warmed;
    RecorderWarmup(AudioRecord tap){
        io.execute(()->begin(tap));
    }
    private static boolean active(AudioRecord tap){
        return tap.getState()==AudioRecord.STATE_INITIALIZED&&tap.getRecordingState()==AudioRecord.RECORDSTATE_RECORDING;
    }
    private void begin(AudioRecord tap){
        if(done)return;
        try{
            long deadline=SystemClock.elapsedRealtime()+300;
            if(!play(AudioTrack.PERFORMANCE_MODE_LOW_LATENCY))play(AudioTrack.PERFORMANCE_MODE_NONE);
            while(!done&&!active(tap)&&SystemClock.elapsedRealtime()<deadline)SystemClock.sleep(5);
            if(done||!active(tap))return;
            // A vendor abort can release AudioRecord without its normal stop
            // callback. Never leave an infinite static track running in that case.
            if(warmed)guard=io.scheduleWithFixedDelay(()->{
                try{if(!done&&active(tap))return;}catch(Throwable ignored){}
                done=true;
                release();
            },1,1,TimeUnit.SECONDS);
            TeePatch.Result previous=null;
            for(int n=0;!done&&n<6&&SystemClock.elapsedRealtime()<deadline&&active(tap);n++){
                if(n>0)SystemClock.sleep(20);
                if(done||!active(tap)||SystemClock.elapsedRealtime()>=deadline)break;
                TeePatch.Result next=TeePatch.estimate(tap,RecorderHook.context,silence);
                // Match both period and rate information, not just rounded ms.
                if(next.delayUs()>=0&&next.equals(previous)){
                    route=next;
                    return;
                }
                previous=next;
            }
            route=previous!=null&&previous.delayUs()<0?previous:new TeePatch.Result(-1,Lang.pick("环回路径不稳定，沿用读取时钟","Unstable audio route. Using read time"));
        }catch(Throwable error){HookRuntime.log("Loopback timing unavailable: "+error);}
        finally{
            queried=true;
            if(done||guard==null)release();
        }
    }
    private boolean play(int mode){
        if(done)return false;
        try{
            int frames=4096;
            AudioAttributes attr=new AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_MEDIA)
                .setContentType(AudioAttributes.CONTENT_TYPE_MUSIC)
                .setAllowedCapturePolicy(AudioAttributes.ALLOW_CAPTURE_BY_ALL).build();
            AudioFormat format=new AudioFormat.Builder().setSampleRate(48000).setEncoding(AudioFormat.ENCODING_PCM_16BIT)
                .setChannelMask(AudioFormat.CHANNEL_OUT_STEREO).build();
            silence=new AudioTrack.Builder().setAudioAttributes(attr).setAudioFormat(format)
                .setTransferMode(AudioTrack.MODE_STATIC).setPerformanceMode(mode).setBufferSizeInBytes(frames*4).build();
            // Static mode is STATE_NO_STATIC_DATA until the first complete write.
            if(done||silence.write(new byte[frames*4],0,frames*4)!=frames*4||
                    silence.getState()!=AudioTrack.STATE_INITIALIZED||silence.setLoopPoints(0,frames,-1)!=AudioTrack.SUCCESS||done)
                return false;
            silence.play();
            warmed=!done&&silence.getPlayState()==AudioTrack.PLAYSTATE_PLAYING;
            return warmed;
        }catch(Throwable failure){return false;}
        finally{if(!warmed)release();}
    }
    void close(){
        if(!done){done=true;io.execute(this::release);}
    }
    private void release(){
        if(guard!=null){guard.cancel(false);guard=null;}
        if(silence!=null){
            try{silence.stop();}catch(Throwable ignored){}
            try{silence.release();}catch(Throwable ignored){}
            silence=null;
        }
        warmed=false;
    }
}
