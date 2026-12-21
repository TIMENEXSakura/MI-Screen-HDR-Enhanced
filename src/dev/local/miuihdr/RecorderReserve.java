package dev.local.miuihdr;

import android.content.Context;
import android.media.AudioFormat;
import android.media.AudioPlaybackCaptureConfiguration;
import android.media.AudioRecord;
import android.os.Bundle;
import java.lang.reflect.Method;
import java.util.Collections;
import java.util.Map;
import java.util.WeakHashMap;

/** Freeze the global policy once for both inputs of the Xiaomi audio session.
 * No change to other AudioRecords or to streams that have already started. */
final class RecorderReserve {
    private static volatile int extra;
    record Plan(int capacity,int block,int reserve) {
        static Plan from(Bundle b){
            int capacity=AudioBufferPolicy.capacity(b.getInt(AudioBufferPolicy.BUFFER,AudioBufferPolicy.AUTO));
            int block=AudioBufferPolicy.block(b.getInt(AudioBufferPolicy.BLOCK,AudioBufferPolicy.READ));
            return new Plan(capacity,block,capacity==AudioBufferPolicy.AUTO?extra:0);
        }
        int bytes(int minimum,int channels){
            return AudioBufferPolicy.requestedBytes(capacity,reserve,minimum,channels);
        }
    }
    private static final Map<Object,Plan> plans=Collections.synchronizedMap(new WeakHashMap<>());
    static Plan plan(Object owner){
        Plan plan=plans.get(owner);
        return plan!=null?plan:Plan.from(RecorderCommunication.current());
    }
    static void pressure(Object owner,int actual,long worstUs,int gaps){
        Plan p=plans.get(owner);
        if(p!=null&&p.capacity()==AudioBufferPolicy.AUTO)
            extra=AudioBufferPolicy.reserve(extra,actual,worstUs,gaps);
    }
    private static final class Build {
        final Plan plan;
        boolean queried;
        Object builder;
        int channels;
        Build(Plan plan){this.plan=plan;}
    }
    private static final ThreadLocal<Build> building=new ThreadLocal<>();

    static void install(Method init)throws Exception{
        if(!HookRuntime.deoptimize(init))throw new IllegalStateException("audio init unavailable");
        // Xiaomi passes this first result to the microphone constructor.
        // Keep the query scoped to the validated initialization thread.
        HookRuntime.add(AudioRecord.class.getMethod("getMinBufferSize",int.class,int.class,int.class),
            new HookRuntime.Callback(){
                protected void after(HookRuntime.Call c){
                    Build b=building.get();
                    if(b==null||b.queried||c.hasThrowable()||(int)c.args[0]!=AudioBufferPolicy.RATE||
                        (int)c.args[2]!=AudioFormat.ENCODING_PCM_16BIT)return;
                    int mask=(int)c.args[1];
                    int channels=mask==AudioFormat.CHANNEL_IN_MONO?1:mask==AudioFormat.CHANNEL_IN_STEREO?2:0;
                    if(channels==0)return;
                    b.queried=true;
                    int minimum=(int)c.getResult();
                    if(minimum>0)c.setResult(b.plan.bytes(minimum,channels));
                }
            });
        HookRuntime.add(AudioRecord.Builder.class.getMethod("setAudioFormat",AudioFormat.class),new HookRuntime.Callback(){
            protected void after(HookRuntime.Call c){
                Build b=building.get();
                if(b==null||c.hasThrowable())return;
                AudioFormat f=(AudioFormat)c.args[0];
                b.builder=null;
                if(f!=null&&f.getSampleRate()==AudioBufferPolicy.RATE&&f.getEncoding()==AudioFormat.ENCODING_PCM_16BIT&&
                    (f.getChannelCount()==1||f.getChannelCount()==2)){
                    b.channels=f.getChannelCount();b.builder=c.thisObject;
                }
            }
        });
        HookRuntime.add(AudioRecord.Builder.class.getMethod("setAudioPlaybackCaptureConfig",AudioPlaybackCaptureConfiguration.class),
            new HookRuntime.Callback(){
                protected void after(HookRuntime.Call c){
                    Build b=building.get();
                    if(b==null||c.thisObject==null||c.hasThrowable()||b.builder!=c.thisObject)return;
                    b.builder=null;b.queried=true;
                    if(b.plan.capacity()==AudioBufferPolicy.AUTO&&b.plan.reserve()==0)return;
                    int mask=b.channels==1?AudioFormat.CHANNEL_IN_MONO:AudioFormat.CHANNEL_IN_STEREO;
                    int min=AudioRecord.getMinBufferSize(AudioBufferPolicy.RATE,mask,AudioFormat.ENCODING_PCM_16BIT);
                    if(min>0)((AudioRecord.Builder)c.thisObject).setBufferSizeInBytes(b.plan.bytes(min,b.channels));
                }
            });
        HookRuntime.add(init,new HookRuntime.Callback(){
            protected void before(HookRuntime.Call c){
                Context app=RecorderHook.context;
                Bundle settings=app==null?null:RecorderCommunication.recordingOptions(app);
                Plan plan=Plan.from(settings!=null?settings:RecorderCommunication.current());
                plans.put(c.thisObject,plan);
                building.set(new Build(plan));
            }
            protected void after(HookRuntime.Call c){building.remove();}
        });
    }
}
