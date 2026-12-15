package dev.local.miuihdr;

import android.media.AudioFormat;
import android.media.AudioPlaybackCaptureConfiguration;
import android.media.AudioRecord;
import java.lang.reflect.Method;

/** Extra capacity for short codec stalls; the recorder still reads 1024 PCM
 * frames at a time. Never change microphone or mixed-input configurations. */
final class RecorderReserve {
    private static final ThreadLocal<Object> building=new ThreadLocal<>();
    private static final Object START=new Object();

    static void install(Method init)throws Exception{
        if(!HookRuntime.deoptimize(init))return;
        HookRuntime.add(init,new HookRuntime.Callback(){
            protected void before(HookRuntime.Call c){
                if(RecorderHook.audioSync&&RecorderHook.efficientVideo)building.set(START);
            }
            protected void after(HookRuntime.Call c){building.remove();}
        });
        HookRuntime.add(AudioRecord.Builder.class.getMethod("setAudioFormat",AudioFormat.class),new HookRuntime.Callback(){
            protected void after(HookRuntime.Call c){
                if(building.get()!=START||c.hasThrowable())return;
                AudioFormat f=(AudioFormat)c.args[0];
                if(f!=null&&f.getSampleRate()==44100&&f.getChannelCount()==1&&
                    f.getEncoding()==AudioFormat.ENCODING_PCM_16BIT)building.set(c.thisObject);
            }
        });
        HookRuntime.add(AudioRecord.Builder.class.getMethod("setAudioPlaybackCaptureConfig",AudioPlaybackCaptureConfiguration.class),
            new HookRuntime.Callback(){
                protected void after(HookRuntime.Call c){
                    if(c.thisObject==null||c.hasThrowable()||building.get()!=c.thisObject)return;
                    building.remove();
                    ((AudioRecord.Builder)c.thisObject).setBufferSizeInBytes(44100*2);
                }
            });
    }
}
