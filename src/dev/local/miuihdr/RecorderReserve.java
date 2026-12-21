package dev.local.miuihdr;

import android.content.Context;
import android.media.AudioFormat;
import android.media.AudioPlaybackCaptureConfiguration;
import android.media.AudioRecord;
import android.media.MediaCodecList;
import android.media.MediaFormat;
import android.media.MediaRecorder;
import android.os.Bundle;
import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.util.Collections;
import java.util.Map;
import java.util.WeakHashMap;

/** Only Xiaomi's validated audio initialization is in scope. Keep the same
 * projection, permissions and routing policy. */
final class RecorderReserve {
    private static volatile int extra,extra48;
    private static final class Plan {
        final int capacity,block,gain;
        final boolean stereo,automatic,micStereo;
        volatile boolean autoInput;
        volatile int outputChannels;
        volatile int rate=AudioBufferPolicy.RATE;
        int micFrames,playbackFrames;
        Plan(Bundle b){
            gain=PcmGain.validOrZero(b.getInt(PcmGain.KEY,0));
            capacity=AudioBufferPolicy.capacity(b.getInt(AudioBufferPolicy.BUFFER,AudioBufferPolicy.AUTO));
            block=AudioBufferPolicy.block(b.getInt(AudioBufferPolicy.BLOCK,AudioBufferPolicy.READ));
            automatic=b.getBoolean("audio_sync",true)&&b.getBoolean("auto_sync",false)&&!b.getBoolean("advanced_sync",false);
            micStereo=b.getBoolean("stereo_mic",false);
            stereo=b.getBoolean("stereo_playback",RecorderOptions.defaultOn("stereo_playback"));
        }
        int bytes(int minimum,int channels){
            int reserve=rate==RecorderRate.RATE?extra48:extra;
            return AudioBufferPolicy.requestedBytes(capacity,reserve,minimum,channels);
        }
    }
    private static final Map<Object,Plan> plans=Collections.synchronizedMap(new WeakHashMap<>());
    static boolean auto(Object owner){
        Plan plan=plans.get(owner);
        return plan!=null&&plan.autoInput;
    }
    static int outputChannels(Object owner,int input){
        Plan plan=plans.get(owner);
        return plan!=null&&plan.outputChannels>0?plan.outputChannels:input;
    }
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
        String rate=p.autoInput?" · "+(p.rate==RecorderRate.RATE?"48":"44.1")+" kHz":"";
        return rate+(frames>0?Lang.pick(" · 申请 "," · Requested ")+frames+Lang.pick(" 帧"," frames"):"");
    }
    static void pressure(Object owner,int actual,long worstUs,int gaps){
        Plan p=plans.get(owner);
        if(p==null||p.capacity!=AudioBufferPolicy.AUTO)return;
        if(p.rate==RecorderRate.RATE){
            // AudioBufferPolicy.reserve uses the legacy 44.1 kHz clock.
            long equivalentUs=Math.min(1000000L,Math.max(0L,worstUs))*RecorderRate.RATE/AudioBufferPolicy.RATE;
            extra48=AudioBufferPolicy.reserve(extra48,actual,equivalentUs,gaps);
        }else extra=AudioBufferPolicy.reserve(extra,actual,worstUs,gaps);
    }
    private static final class Build {
        final Plan plan;
        final Object owner;
        final boolean stereo,autoPlayback,autoMic,stereoMic;
        boolean queried,inPlayback,adjusted,configuringAac,playbackSeen;
        Object builder;
        AudioFormat format;
        int playbackBytes;
        Build(Object owner,Plan plan,boolean known,boolean micEnabled){
            this.owner=owner;this.plan=plan;
            autoPlayback=known&&!micEnabled&&plan.automatic;
            stereoMic=known&&micEnabled&&plan.micStereo;
            autoMic=known&&micEnabled&&plan.automatic;
            stereo=known&&!micEnabled&&(plan.stereo||autoPlayback);
        }
    }
    private static final ThreadLocal<Build> building=new ThreadLocal<>();
    private static boolean rateHook;

    // The Xiaomi codec initializer contains a literal 44100. Override only
    // its AAC format, after observing the exact rate of its initialized tap.
    private static boolean installRate(Method configure){
        try{
            if(!HookRuntime.deoptimize(configure))return false;
            HookRuntime.add(MediaFormat.class.getMethod("createAudioFormat",String.class,int.class,int.class),
                new HookRuntime.Callback(){
                    protected void before(HookRuntime.Call c){
                        Build b=building.get();
                        if(b!=null&&b.configuringAac&&b.plan.rate==RecorderRate.RATE&&
                                RecorderRate.MIME.equals(c.args[0])&&(int)c.args[1]==AudioBufferPolicy.RATE)
                            c.args[1]=RecorderRate.RATE;
                    }
                });
            return true;
        }catch(Throwable e){
            HookRuntime.log("Keeping Xiaomi's sample rate: "+e);
            return false;
        }
    }

    // In i0.i.l() the standalone microphone uses the five-int constructor
    // after any playback builder. Retain its original mono channel mask and
    // source. Only the capture rate and the corresponding byte count change.
    private static void installMicRate(Field playback){
        try{
            HookRuntime.add(AudioRecord.class.getConstructor(int.class,int.class,int.class,int.class,int.class),
                new HookRuntime.Callback(){
                    protected void before(HookRuntime.Call c)throws Exception{
                        Build b=building.get();
                        if(b==null||!b.autoMic||b.playbackSeen||b.inPlayback||!b.queried||
                                (int)c.args[0]!=MediaRecorder.AudioSource.MIC||
                                (int)c.args[1]!=AudioBufferPolicy.RATE||
                                (int)c.args[2]!=AudioFormat.CHANNEL_IN_MONO||
                                (int)c.args[3]!=AudioFormat.ENCODING_PCM_16BIT||
                                (int)c.args[4]!=b.plan.micFrames*2||playback.get(b.owner)!=null||
                                !RecorderRate.available(2))return;
                        if(b.stereoMic&&!MicStereo.supports(RecorderHook.context,RecorderRate.RATE))return;
                        int min=AudioRecord.getMinBufferSize(RecorderRate.RATE,AudioFormat.CHANNEL_IN_MONO,
                            AudioFormat.ENCODING_PCM_16BIT);
                        if(min<=0)return;
                        b.plan.rate=RecorderRate.RATE;
                        int bytes=b.plan.bytes(min,1);
                        b.plan.micFrames=bytes/2;
                        c.args[1]=RecorderRate.RATE;
                        c.args[4]=bytes;
                    }
                });
        }catch(Throwable e){HookRuntime.log("Keeping Xiaomi's microphone rate: "+e);}
    }

    private static boolean stereo44(){
        try{
            MediaCodecList codecs=new MediaCodecList(MediaCodecList.REGULAR_CODECS);
            MediaFormat byType=new MediaFormat();
            byType.setString(MediaFormat.KEY_MIME,RecorderRate.MIME);
            return RecorderRate.ENCODER.equals(codecs.findEncoderForFormat(byType))&&
                RecorderRate.ENCODER.equals(codecs.findEncoderForFormat(RecorderRate.format(AudioBufferPolicy.RATE,2)));
        }catch(RuntimeException unsupported){return false;}
    }

    // Only swap a stopped, initialized microphone before the vendor starts
    // its reader. Never start a second stream. Keep the original on failure.
    private static AudioRecord stereoInput(Build b,Field other,AudioRecord mono){
        int rate=mono.getSampleRate();
        if(mono.getChannelCount()!=1||mono.getRecordingState()!=AudioRecord.RECORDSTATE_STOPPED||
            mono.getAudioFormat()!=AudioFormat.ENCODING_PCM_16BIT||!MicStereo.supports(RecorderHook.context,rate)||
            !(rate==RecorderRate.RATE?RecorderRate.available(2):rate==AudioBufferPolicy.RATE&&stereo44()))return mono;
        AudioRecord candidate=null;
        try{
            b.queried=true;
            int mask=AudioFormat.CHANNEL_IN_STEREO,pcm=AudioFormat.ENCODING_PCM_16BIT;
            int min=AudioRecord.getMinBufferSize(rate,mask,pcm);
            if(min<=0)return mono;
            int bytes=b.plan.bytes(min,2);
            candidate=new AudioRecord(mono.getAudioSource(),rate,mask,pcm,bytes);
            if(candidate.getState()!=AudioRecord.STATE_INITIALIZED||candidate.getChannelCount()!=2||
                    candidate.getSampleRate()!=rate||candidate.getChannelConfiguration()!=mask||
                    candidate.getAudioFormat()!=pcm)return mono;
            other.set(b.owner,candidate);
            AudioRecord selected=candidate;candidate=null;
            b.plan.micFrames=bytes/4;
            try{mono.release();}catch(RuntimeException ignored){}
            return selected;
        }catch(ReflectiveOperationException|RuntimeException ignored){return mono;}
        finally{if(candidate!=null)try{candidate.release();}catch(RuntimeException ignored){}}
    }

    private static Field stereoSupport(RecorderDex dex,ClassLoader cl,Field playback,Field other){
        try{
            Field mic=dex.field(cl,"micEnabled",null);
            Method configure=dex.method(cl,"aacChannels",null);
            if(!mic.getDeclaringClass().isAssignableFrom(configure.getDeclaringClass()))return null;
            boolean rateReady=installRate(configure);
            HookRuntime.add(configure,new HookRuntime.Callback(){
                protected void before(HookRuntime.Call c)throws Exception{
                    Build b=building.get();
                    if(b==null||c.thisObject!=b.owner)return;
                    AudioRecord tap=(AudioRecord)playback.get(c.thisObject);
                    AudioRecord input=(AudioRecord)other.get(c.thisObject);
                    if((tap==null)==(input==null))return;
                    boolean microphone=tap==null;
                    if(microphone){
                        if((!b.autoMic&&!b.stereoMic)||b.playbackSeen)return;
                        tap=input;
                        int source=tap.getAudioSource();
                        if(source!=MediaRecorder.AudioSource.MIC&&source!=MediaRecorder.AudioSource.DEFAULT)return;
                    }
                    if(tap.getState()!=AudioRecord.STATE_INITIALIZED)return;
                    if(microphone&&b.stereoMic)tap=stereoInput(b,other,tap);
                    int channels=tap.getChannelCount();
                    if((b.stereo||microphone&&b.stereoMic)&&channels==2)c.args[0]=2;
                    if(microphone&&!b.autoMic)return;
                    if(!microphone&&!b.autoPlayback)return;
                    int rate=tap.getSampleRate();
                    if((rate!=AudioBufferPolicy.RATE&&rate!=RecorderRate.RATE)||
                            (channels!=1&&channels!=2)||tap.getAudioFormat()!=AudioFormat.ENCODING_PCM_16BIT)return;
                    // The 48 kHz paths were checked against the default stereo
                    // AAC encoder before touching either capture format.
                    int output=channels==2||rate==RecorderRate.RATE||stereo44()?2:1;
                    b.plan.rate=rate;
                    b.plan.outputChannels=output;
                    b.plan.autoInput=true;
                    c.args[0]=output;
                    b.configuringAac=true;
                    try{AacPriming.prepare(rate,output);}
                    catch(Throwable e){HookRuntime.log("AAC warm-up probe unavailable: "+e);}
                }
                protected void after(HookRuntime.Call c){
                    Build b=building.get();
                    if(b!=null&&c.thisObject==b.owner)b.configuringAac=false;
                }
            });
            rateHook=rateReady;
            if(rateReady)installMicRate(playback);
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
                    if(b==null||c.hasThrowable()||((int)c.args[0]!=AudioBufferPolicy.RATE&&
                        (int)c.args[0]!=RecorderRate.RATE)||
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
                if(f!=null&&(f.getSampleRate()==AudioBufferPolicy.RATE||
                        (b.autoPlayback&&f.getSampleRate()==RecorderRate.RATE))&&f.getEncoding()==AudioFormat.ENCODING_PCM_16BIT&&
                    (f.getChannelCount()==1||f.getChannelCount()==2)){
                    b.format=f;b.builder=c.thisObject;
                }
            }
        });
        HookRuntime.add(AudioRecord.Builder.class.getMethod("setAudioPlaybackCaptureConfig",AudioPlaybackCaptureConfiguration.class),
            new HookRuntime.Callback(){
                protected void after(HookRuntime.Call c){
                    Build b=building.get();
                    if(b==null||b.inPlayback||c.thisObject==null||c.hasThrowable())return;
                    b.playbackSeen=true;
                    if(b.builder!=c.thisObject)return;
                    AudioRecord.Builder builder=(AudioRecord.Builder)c.thisObject;
                    b.queried=true;
                    int channels=b.stereo?2:b.format.getChannelCount();
                    int mask=channels==1?AudioFormat.CHANNEL_IN_MONO:AudioFormat.CHANNEL_IN_STEREO;
                    int rate=b.format.getSampleRate();
                    int min=0;
                    if(rateHook&&b.autoPlayback&&RecorderRate.available(channels)){
                        min=AudioRecord.getMinBufferSize(RecorderRate.RATE,mask,AudioFormat.ENCODING_PCM_16BIT);
                        if(min>0)rate=RecorderRate.RATE;
                    }
                    if(min<=0)min=AudioRecord.getMinBufferSize(rate,mask,AudioFormat.ENCODING_PCM_16BIT);
                    if(min<=0)return;
                    if(rate!=b.format.getSampleRate()||channels!=b.format.getChannelCount()){
                        AudioFormat playbackFormat=new AudioFormat.Builder(b.format)
                            .setSampleRate(rate).setChannelMask(mask).build();
                        builder.setAudioFormat(playbackFormat);
                        b.format=playbackFormat;
                    }
                    b.plan.rate=rate;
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
                building.set(new Build(c.thisObject,plan,mic!=null,mic!=null&&mic.getBoolean(c.thisObject)));
            }
            protected void after(HookRuntime.Call c){building.remove();}
        });
    }
}
