package dev.local.miuihdr;

import android.content.Context;
import android.media.AudioFormat;
import android.media.AudioPlaybackCaptureConfiguration;
import android.media.AudioRecord;
import android.os.Bundle;
import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.util.Collections;
import java.util.Map;
import java.util.WeakHashMap;

/** Only Xiaomi's validated audio initialization is in scope. Keep the same
 * projection, permissions, AudioRecord instance and routing policy. */
final class RecorderReserve {
    private static volatile int extra;
    private static final class Plan {
        final int capacity,block,reserve,gain;
        final boolean stereo;
        int micFrames,playbackFrames;
        Plan(Bundle b){
            gain=PcmGain.validOrZero(b.getInt(PcmGain.KEY,0));
            capacity=AudioBufferPolicy.capacity(b.getInt(AudioBufferPolicy.BUFFER,AudioBufferPolicy.AUTO));
            block=AudioBufferPolicy.block(b.getInt(AudioBufferPolicy.BLOCK,AudioBufferPolicy.READ));
            reserve=capacity==AudioBufferPolicy.AUTO?extra:0;
            stereo=b.getBoolean("stereo_playback",RecorderOptions.defaultOn("stereo_playback"));
        }
        int bytes(int minimum,int channels){
            return AudioBufferPolicy.requestedBytes(capacity,reserve,minimum,channels);
        }
    }
    private static final Map<Object,Plan> plans=Collections.synchronizedMap(new WeakHashMap<>());
    static int gain(Object owner){
        Plan plan=plans.get(owner);
        return plan!=null?plan.gain:PcmGain.validOrZero(RecorderCommunication.current().getInt(PcmGain.KEY,0));
    }
    static int block(Object owner){
        Plan plan=plans.get(owner);
        return plan!=null?plan.block:new Plan(RecorderCommunication.current()).block;
    }
    static String target(Object owner,boolean playback){
        Plan p=plans.get(owner);
        if(p==null)return "";
        int frames=playback?p.playbackFrames:p.micFrames;
        return frames>0?" · 申请 "+frames+" 帧":"";
    }
    static void pressure(Object owner,int actual,long worstUs,int gaps){
        Plan p=plans.get(owner);
        if(p!=null&&p.capacity==AudioBufferPolicy.AUTO)
            extra=AudioBufferPolicy.reserve(extra,actual,worstUs,gaps);
    }
    private static final class Build {
        final Plan plan;
        final boolean stereo;
        boolean queried,inPlayback,adjusted;
        Object builder;
        AudioFormat format;
        int playbackBytes;
        Build(Plan plan,boolean stereo){this.plan=plan;this.stereo=stereo;}
    }
    private static final ThreadLocal<Build> building=new ThreadLocal<>();

    private static Field stereoSupport(RecorderDex dex,ClassLoader cl,Field playback,Field other){
        try{
            Field mic=dex.field(cl,"micEnabled",null);
            Method configure=dex.method(cl,"aacChannels",null);
            if(!mic.getDeclaringClass().isAssignableFrom(configure.getDeclaringClass()))return null;
            HookRuntime.add(configure,new HookRuntime.Callback(){
                protected void before(HookRuntime.Call c)throws Exception{
                    Build b=building.get();
                    if(b==null||!b.stereo||other.get(c.thisObject)!=null)return;
                    AudioRecord tap=(AudioRecord)playback.get(c.thisObject);
                    if(tap!=null&&tap.getState()==AudioRecord.STATE_INITIALIZED&&tap.getChannelCount()==2)
                        c.args[0]=2; // Xiaomi configures AAC mask, input size and sample accounting together
                }
            });
            return mic;
        }catch(Throwable e){
            HookRuntime.log("Using recorder's original channels: "+e);
            return null;
        }
    }
    static void install(Method init,RecorderDex dex,ClassLoader cl,Field playback,Field other)throws Exception{
        if(!HookRuntime.deoptimize(init))throw new IllegalStateException("audio init unavailable");
        Field mic=stereoSupport(dex,cl,playback,other);
        // On some releases AudioPolicy constructs a second builder and queries
        // a stereo byte count even when the final sink is mono.
        try{
            Class<?> policy=Class.forName("android.media.audiopolicy.AudioPolicy",false,cl);
            for(Method method:policy.getDeclaredMethods())
                if(method.getName().equals("createAudioRecordSink"))HookRuntime.deoptimize(method);
        }catch(Throwable ignored){HookRuntime.log("AudioPolicy call site not available");}
        HookRuntime.add(AudioRecord.class.getMethod("getMinBufferSize",int.class,int.class,int.class),
            new HookRuntime.Callback(){
                protected void after(HookRuntime.Call c){
                    Build b=building.get();
                    if(b==null||c.hasThrowable()||(int)c.args[0]!=AudioBufferPolicy.RATE||
                        (int)c.args[2]!=AudioFormat.ENCODING_PCM_16BIT)return;
                    int mask=(int)c.args[1];
                    int channels=mask==AudioFormat.CHANNEL_IN_MONO?1:mask==AudioFormat.CHANNEL_IN_STEREO?2:0;
                    int minimum=(int)c.getResult();
                    if(channels==0||minimum<=0)return;
                    if(b.inPlayback){
                        if(!b.adjusted&&b.playbackBytes>0){
                            b.adjusted=true;
                            c.setResult(b.playbackBytes);
                            HookRuntime.log("Playback sink bytes "+minimum+" -> "+b.playbackBytes+
                                " channels="+b.format.getChannelCount());
                        }
                    }else if(!b.queried){
                        b.queried=true;
                        int bytes=b.plan.bytes(minimum,channels);
                        b.plan.micFrames=bytes/(2*channels);
                        c.setResult(bytes);
                    }
                }
            });
        HookRuntime.add(AudioRecord.Builder.class.getMethod("setAudioFormat",AudioFormat.class),new HookRuntime.Callback(){
            protected void after(HookRuntime.Call c){
                Build b=building.get();
                if(b==null||b.inPlayback||c.hasThrowable())return;
                AudioFormat f=(AudioFormat)c.args[0];
                b.builder=null;
                if(f!=null&&f.getSampleRate()==AudioBufferPolicy.RATE&&f.getEncoding()==AudioFormat.ENCODING_PCM_16BIT&&
                    (f.getChannelCount()==1||f.getChannelCount()==2)){
                    b.format=f;b.builder=c.thisObject;
                }
            }
        });
        HookRuntime.add(AudioRecord.Builder.class.getMethod("setAudioPlaybackCaptureConfig",AudioPlaybackCaptureConfiguration.class),
            new HookRuntime.Callback(){
                protected void after(HookRuntime.Call c){
                    Build b=building.get();
                    if(b==null||b.inPlayback||c.thisObject==null||c.hasThrowable()||b.builder!=c.thisObject)return;
                    AudioRecord.Builder builder=(AudioRecord.Builder)c.thisObject;
                    if(b.stereo&&b.format.getChannelCount()==1){
                        AudioFormat stereo=new AudioFormat.Builder(b.format).setChannelMask(AudioFormat.CHANNEL_IN_STEREO).build();
                        builder.setAudioFormat(stereo);
                        b.format=stereo;
                    }
                    b.queried=true;
                    int channels=b.format.getChannelCount();
                    int mask=channels==1?AudioFormat.CHANNEL_IN_MONO:AudioFormat.CHANNEL_IN_STEREO;
                    int min=AudioRecord.getMinBufferSize(AudioBufferPolicy.RATE,mask,AudioFormat.ENCODING_PCM_16BIT);
                    if(min<=0)return;
                    b.playbackBytes=b.plan.bytes(min,channels);
                    builder.setBufferSizeInBytes(b.playbackBytes);
                    b.plan.playbackFrames=b.playbackBytes/(2*channels);
                }
            });
        HookRuntime.add(AudioRecord.Builder.class.getMethod("build"),new HookRuntime.Callback(){
            protected void before(HookRuntime.Call c){
                Build b=building.get();
                if(b!=null&&b.builder==c.thisObject&&b.playbackBytes>0)b.inPlayback=true;
            }
            protected void after(HookRuntime.Call c){
                Build b=building.get();
                if(b!=null&&b.builder==c.thisObject){
                    b.inPlayback=false;b.builder=null;
                }
            }
        });
        HookRuntime.add(init,new HookRuntime.Callback(){
            protected void before(HookRuntime.Call c)throws Exception{
                Context app=RecorderHook.context;
                Bundle settings=app==null?null:RecorderCommunication.recordingOptions(app);
                Plan plan=new Plan(settings!=null?settings:RecorderCommunication.current());
                plans.put(c.thisObject,plan);
                building.set(new Build(plan,plan.stereo&&mic!=null&&!mic.getBoolean(c.thisObject)));
            }
            protected void after(HookRuntime.Call c){building.remove();}
        });
    }
}
