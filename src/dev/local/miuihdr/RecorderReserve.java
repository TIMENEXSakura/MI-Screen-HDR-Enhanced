package dev.local.miuihdr;

import android.media.AudioFormat;
import android.media.AudioPlaybackCaptureConfiguration;
import android.media.AudioRecord;
import java.lang.reflect.Method;

/** Do not force extra latency or change a running AudioRecord. Only ask for
 * headroom on a later playback capture after observed read pressure. */
final class RecorderReserve {
    private static final ThreadLocal<Object> building=new ThreadLocal<>();
    private static final Object START=new Object();

    private static volatile int extra;
    static void pressure(int actual,long worstUs,int gaps){
        extra=AudioBufferPolicy.reserve(extra,actual,worstUs,gaps);
    }

    static void install(Method init)throws Exception{
        if(!HookRuntime.deoptimize(init))return;
        HookRuntime.add(init,new HookRuntime.Callback(){
            protected void before(HookRuntime.Call c){
                if(RecorderHook.audioSync&&extra>0)building.set(START);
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
                    int min=AudioRecord.getMinBufferSize(AudioBufferPolicy.RATE,
                        AudioFormat.CHANNEL_IN_MONO,AudioFormat.ENCODING_PCM_16BIT);
                    if(min>0 && extra*2>min)((AudioRecord.Builder)c.thisObject).setBufferSizeInBytes(extra*2);
                }
            });
    }
}
