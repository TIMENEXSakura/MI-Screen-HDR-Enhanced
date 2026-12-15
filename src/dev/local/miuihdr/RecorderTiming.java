package dev.local.miuihdr;

import android.os.SystemClock;
import android.util.Log;
import java.lang.reflect.Method;

/** Startup events. The sample clock supersedes vendor delay feedback only
 * while it actually owns the current audio input. */
final class RecorderTiming {
    private static volatile long start;
    private static void mark(String event) {
        long now=SystemClock.elapsedRealtime();
        if("start_audio_then_video".equals(event))start=now;
        long t=now-start;
        if(start!=0&&t>=0&&t<10000)
            Log.i("MiHdrTiming","ms="+t+" "+event+" backend="+RecorderHook.actual);
    }
    private static void observe(Method target,String event) {
        HookRuntime.add(target,new HookRuntime.Callback(){
            @Override protected void before(HookRuntime.Call call){mark(event);}
        });
    }
    static void install(ClassLoader loader,RecorderDex d) throws Exception {
        String core=d.unique("runCore",null).owner();
        Method run=d.method(loader,"runCore",core),audioReady=d.method(loader,"audioReady",core),
            videoReady=d.method(loader,"videoReady",core),reset=d.method(loader,"reset",null),delay=d.method(loader,"delay",null);
        observe(run,"start_audio_then_video");
        observe(audioReady,"audio_format_ready");observe(videoReady,"video_format_ready");
        observe(reset,"muxer_started_sync_reset");
        HookRuntime.add(delay,new HookRuntime.Callback(){
            @Override protected void before(HookRuntime.Call call){
                if(RecorderAudio.active())call.setResult(null);
            }
            @Override protected void after(HookRuntime.Call call){
                if(!RecorderAudio.active()&&!call.hasThrowable())mark("audio_delay_us="+call.args[0]);
            }
        });
    }
}
