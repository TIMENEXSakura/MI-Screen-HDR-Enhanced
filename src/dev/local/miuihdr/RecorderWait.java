package dev.local.miuihdr;

import android.media.MediaCodec;
import java.lang.reflect.Field;
import java.lang.reflect.Method;

/** Only the known video encoder's short timed poll is eligible. Wait in
 * MediaCodec so that a new output wakes the consumer immediately. Audio,
 * synchronous polls, UI playback and every other codec are untouched. */
final class RecorderWait {
    private static Field video;
    private static volatile MediaCodec active;
    private static volatile Thread reader;
    static void install(ClassLoader loader,RecorderDex d)throws Exception{
        String owner=d.unique("prepare",null).owner();
        Field target=d.field(loader,"videoCodec",owner);
        Method drain=d.method(loader,"videoDrain",owner);
        Method loop=d.method(loader,"videoLoop",null);
        Method output=MediaCodec.class.getMethod("dequeueOutputBuffer",MediaCodec.BufferInfo.class,long.class);
        if(!HookRuntime.deoptimize(drain))return;
        HookRuntime.add(loop,new HookRuntime.Callback(){
            protected void before(HookRuntime.Call c){if(c.thisObject==Thread.currentThread())reader=Thread.currentThread();}
            protected void after(HookRuntime.Call c){if(Thread.currentThread()==reader)reader=null;}
        });
        HookRuntime.add(output,new HookRuntime.Callback(){
            protected void before(HookRuntime.Call c){
                if(c.thisObject==active&&Thread.currentThread()==reader&&(Long)c.args[1]==500L)c.args[1]=8000L;
            }
        });
        video=target;
    }
    static void started(Object recorder,boolean enabled){
        active=null;
        if(!enabled||video==null)return;
        try{active=(MediaCodec)video.get(recorder);}catch(ReflectiveOperationException ignored){}
    }
    static void stop(){active=null;}
}
