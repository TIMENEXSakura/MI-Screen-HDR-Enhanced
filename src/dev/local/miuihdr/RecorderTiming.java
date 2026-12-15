package dev.local.miuihdr;

import android.os.SystemClock;
import android.util.Log;
import java.lang.reflect.Method;

/** Read-only startup milestones for Xiaomi 4.16.3.4.1. No PCM, video buffers
 * or filenames. Never change arguments, return values or recording timing. */
final class RecorderTiming {
    private static volatile long start;
    private static void mark(String event) {
        long now=SystemClock.elapsedRealtime();
        if("prepare".equals(event))start=now;
        long t=now-start;
        if(start!=0&&t>=0&&t<10000)
            Log.i("MiHdrTiming","ms="+t+" "+event+" backend="+RecorderHook.actual);
    }
    private static void observe(Method target,String event) {
        HookRuntime.add(target,new HookRuntime.Callback(){
            @Override protected void before(HookRuntime.Call call){mark(event);}
        });
    }
    static void install(ClassLoader loader) throws Exception {
        Class<?> core=loader.loadClass("Z.j"),sync=loader.loadClass("i0.k");
        Method prepare=RecorderHook.method(core,"f0"),run=RecorderHook.method(core,"o0"),
            audioReady=RecorderHook.method(core,"g"),videoReady=RecorderHook.method(core,"c"),
            reset=RecorderHook.method(sync,"g"),delay=RecorderHook.method(sync,"a",long.class);
        for(Method m:new Method[]{prepare,run,audioReady,videoReady,reset,delay})
            if(m.getReturnType()!=void.class)return;
        RecorderHook.field(sync,"e",long.class);
        RecorderHook.field(core,"i",boolean.class);
        observe(prepare,"prepare");observe(run,"start_audio_then_video");
        observe(audioReady,"audio_format_ready");observe(videoReady,"video_format_ready");
        observe(reset,"muxer_started_sync_reset");
        HookRuntime.add(delay,new HookRuntime.Callback(){
            @Override protected void after(HookRuntime.Call call){
                if(!call.hasThrowable())mark("audio_delay_us="+call.args[0]);
            }
        });
    }
}
