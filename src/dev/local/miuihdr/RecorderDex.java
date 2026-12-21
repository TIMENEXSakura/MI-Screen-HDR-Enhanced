package dev.local.miuihdr;

import java.io.IOException;
import java.lang.reflect.*;
import java.util.*;

/** Resolve independently per APK. Framework calls identify recorder roles;
 * the selected constructor and its callers must belong to the same graph. */
final class RecorderDex extends ScreenshotDex {
    private static final String SURFACE="Landroid/view/Surface;",MUX="Landroid/media/MediaMuxer;";
    private static final String RECORD="Landroid/media/AudioRecord;",CODEC="Landroid/media/MediaCodec;";
    static final String PREF="Landroidx/preference/Preference;", GROUP="Landroidx/preference/PreferenceGroup;";
    private final Set<String> candidates=new HashSet<>();
    private final List<Node> nodes=new ArrayList<>();
    private static final class Node {
        final Hit h;
        Hit permissionFlag;
        final List<Hit> calls=new ArrayList<>(),reads=new ArrayList<>(),writes=new ArrayList<>();
        final Set<Hit> playbackFields=new HashSet<>();
        final Set<String> strings=new HashSet<>();
        final Map<Hit,Hit> saved=new HashMap<>();
        Node(Hit hit){h=hit;}
        boolean calls(String owner,String name){
            for(Hit x:calls)if(x.owner().equals(owner)&&x.name().equals(name))return true;
            return false;
        }
        List<Hit> matching(String owner,String sig){
            List<Hit> out=new ArrayList<>();
            for(Hit x:calls)if(x.owner().equals(owner)&&x.proto().equals(sig)&&!out.contains(x))out.add(x);
            return out;
        }
    }
    static RecorderDex scan(String apk,String... splits)throws IOException{
        RecorderDex r=new RecorderDex();r.readApk(apk);
        if(splits!=null)for(String path:splits)r.readApk(path);
        r.link();r.nodes.clear();r.candidates.clear();return r;
    }
    void fields(Reader r,String owner,int count){
        boolean prefs=false,rows=false;
        for(int j=0,id=0;j<count;j++){
            id+=r.leb();r.leb();
            String t=r.type(r.u(r.i(84)+8*id+2));
            if(t.equals(RECORD)||t.equals(MUX)||t.equals("Landroid/opengl/EGLDisplay;"))candidates.add(owner);
            if(t.equals("Landroid/content/SharedPreferences;"))prefs=true;
            if(t.endsWith("Preference;"))rows=true;
        }
        if(prefs&&rows)candidates.add(owner);
    }
    void index(Reader r,String owner,int m,String sig,int code){
        boolean full=candidates.contains(owner)||owner.equals(PREF)||owner.equals(GROUP)
                ||owner.endsWith("/DropDownPreference;")||owner.endsWith("/ScreenRecorderApplication;");
        boolean thread=sig.equals("()V")&&r.str(r.i(m+4)).equals("run");
        if(!full&&!thread&&!sig.equals("(J)V")&&!sig.equals("(Z)V"))return;
        Node n=new Node(new Hit(owner,r.str(r.i(m+4)),sig));
        Hit last=null,lastFlag=null;int built=-1;boolean playback=false;
        for(int p=code+16,end=p+2*r.i(code+12);p<end;){
            int op=r.b[p]&255;
            if(op==0&&r.b[p+1]!=0)break;
            if(op==0x1a||op==0x1b){
                String value=r.str(op==0x1a?r.u(p+2):r.i(p+2));
                n.strings.add(value);
                if("android.permission.RECORD_AUDIO".equals(value))n.permissionFlag=lastFlag;
            }
            if(op==0x0c&&last!=null&&last.owner().equals("Landroid/media/AudioRecord$Builder;")
                    &&last.name().equals("build")&&playback)built=r.b[p+1]&255;
            if((op>=0x6e&&op<=0x72)||(op>=0x74&&op<=0x78)){
                int ref=r.methods+8*r.u(p+2);
                last=new Hit(r.type(r.u(ref)),r.str(r.i(ref+4)),r.proto(ref));n.calls.add(last);
                if(last.owner().equals("Landroid/media/AudioRecord$Builder;"))
                    if(last.name().equals("<init>"))playback=false;
                    else if(last.name().equals("setAudioPlaybackCaptureConfig"))playback=true;
            }
            if(op>=0x52&&op<=0x5f){
                int f=r.i(84)+8*r.u(p+2);
                Hit field=new Hit(r.type(r.u(f)),r.str(r.i(f+4)),r.type(r.u(f+2)));
                if(op==0x55)lastFlag=field;
                if(op<=0x58)n.reads.add(field);
                else{
                    n.writes.add(field);
                    if(op==0x5b&&field.proto().equals(RECORD)&&built==(r.b[p+1]&15))n.playbackFields.add(field);
                    built=-1;
                    if(last!=null&&last.proto().equals("()I")&&op==0x59)n.saved.put(last,field);
                    last=null;
                }
            }
            p+=2*r.width(op);
        }
        if(full||n.calls("Landroid/view/SurfaceControl;","setGlobalHdrEnabled")||(sig.equals("(Z)V")&&n.strings.contains("setGlobalHdrEnabled")
                &&n.calls("Ljava/lang/reflect/Method;","invoke"))||n.strings.contains("TimeSyncer")||(thread&&(n.calls(RECORD,"read")||
                n.strings.contains("VideoThread start running..."))))nodes.add(n);
    }
    private void fieldsOf(String key,List<Hit> fields,String type,String owner){
        for(Hit x:fields)if(x.owner().equals(owner)&&x.proto().equals(type))add(key,x);
    }
    private void link(){
        for(Node n:nodes){
            Hit h=n.h;String o=h.owner(),s=h.proto();
            if(s.equals("()V")){
                if(n.calls("Landroid/media/MediaFormat;","createVideoFormat")&&n.calls("Landroid/media/MediaCodec;","createInputSurface"))
                    for(Hit c:n.calls)if(c.name().equals("<init>")&&c.proto().matches("\\(Landroid/view/Surface;L[^;]+;JIL[^;]+;\\)V")){
                        String params=c.proto().substring(1+SURFACE.length());
                        String cfg=params.substring(0,params.indexOf(';')+1);
                        // The legacy monolithic recorder builds an identical EGL surface,
                        // but never reads a dedicated config field on the video owner.
                        if(n.reads.stream().anyMatch(f->f.owner().equals(o)&&f.proto().equals(cfg))
                           &&nodes.stream().anyMatch(v->v.h.owner().equals(o)&&v.h.name().equals("<init>")&&
                              v.h.proto().equals("(Landroid/content/Context;"+MUX+"I)V"))){
                            add("prepare",h);add("constructor",c);
                        }
                    }
                if(n.strings.contains("startRun ..."))add("runCore",h);
                if(n.strings.contains("video recorder has readied!"))add("videoReady",h);
                if(n.strings.contains("audio recorder has readied!"))add("audioReady",h);
                if(n.calls("Landroid/media/MediaMuxer;","start"))add("mux",h);
                if(n.strings.contains("ScreenRecorderSettings")&&n.strings.contains("onResume, density: "))add("resume",h);
                if(n.calls("Landroid/content/ContentResolver;","unregisterContentObserver")&&n.calls("Landroid/content/SharedPreferences;","unregisterOnSharedPreferenceChangeListener"))add("destroy",h);
            }
            if(s.equals("(J)V")&&n.strings.contains("TimeSyncer")&&n.strings.stream().anyMatch(x->x.contains("mAudioFrameDelayUs")))add("delay",h);
            if(s.equals("(Landroid/os/Bundle;)V")&&n.calls("Landroid/content/ContentResolver;","registerContentObserver")&&n.strings.contains("privacy_policy"))add("create",h);
            if(n.strings.contains("miui.screenrecorder.bitrates")&&s.equals("()V")){
                add("preferences",h);
                for(Hit x:n.calls)if(x.owner().equals(PREF)&&x.proto().startsWith("(Landroidx/preference/Preference$")&&x.proto().endsWith(";)V"))add("listen:"+o,x);
                for(Hit x:n.writes)if(x.proto().endsWith("Preference;"))add("list:"+o,x);
            }
            if(o.equals(PREF)){
                if(s.equals("(Ljava/lang/CharSequence;)V")&&n.calls("Landroid/text/TextUtils;","equals"))
                    add(n.strings.stream().anyMatch(x->x.contains("SummaryProvider"))?"summary":"title",h);
                if(s.equals("()Landroid/content/Context;"))add("context",h);
                if(n.calls("Landroid/content/SharedPreferences$Editor;","putString"))fieldsOf("key",n.reads,"Ljava/lang/String;",o);
            }
            if(o.equals(GROUP)&&s.equals("("+PREF+")Z")&&n.calls("Ljava/util/Collections;","binarySearch")&&n.calls("Ljava/util/List;","add"))add("add",h);
            if(o.endsWith("/DropDownPreference;")){
                if(s.equals("([Ljava/lang/CharSequence;)V"))add(n.calls("Landroid/widget/ArrayAdapter;","addAll")?"entries":"values",h);
                if(s.equals("(Ljava/lang/String;)V")&&n.calls("Landroid/text/TextUtils;","equals"))add("value",h);
            }
        }
        try{linkVideo(unique("prepare",null),unique("constructor",null));}
        catch(NoSuchMethodException ambiguous){/* mandatory roles checked at registration */}
        try{
            Hit mux=unique("mux",unique("runCore",null).owner()),delay=unique("delay",null);
            for(Node n:nodes)if(n.h.equals(mux))for(Hit call:n.matching(delay.owner(),"()V"))add("reset",call);
            linkAudio(delay,unique("prepare",null).owner());
        }catch(NoSuchMethodException unavailable){/* optional, never disable the video adapter */}
    }
    /** Match the system-audio path by ownership and data flow. Never infer the
     * internal input from field order or use a microphone as its substitute. */
    private void linkAudio(Hit delay,String video)throws NoSuchMethodException {
        for(Node n:nodes){
            String o=n.h.owner(),sig=n.h.proto();
            if(sig.equals("([BI)V")&&n.calls(CODEC,"dequeueInputBuffer")&&n.calls(CODEC,"queueInputBuffer")
                    &&n.calls(CODEC,"getInputBuffer")&&n.matching(delay.owner(),"()J").size()==1)add("pcm",n.h);
            if(o.equals(video)&&sig.equals("()V")&&n.calls.contains(delay)&&n.calls(CODEC,"dequeueOutputBuffer")){
                fieldsOf("videoCodec",n.reads,CODEC,video);
                add("videoDrain",n.h);
                for(Hit clock:n.matching(delay.owner(),"(J)J"))add("videoClock",clock);
                for(Hit position:n.matching(delay.owner(),"()J"))add("audioPosition",position);
            }
        }
        Hit input=unique("pcm",null);
        String audio=input.owner();
        Node submit=null,start=null,drain=null,eos=null,init=null;
        for(Node n:nodes){
            if(n.h.equals(input))submit=n;
            if(!n.h.proto().equals("()V"))continue;
            if(n.h.name().equals("run")&&n.calls(RECORD,"read")&&
                    (!n.matching(audio,"("+audio+"[BI)V").isEmpty()||n.calls.contains(input)))add("audioLoop",n.h);
            if(!n.h.owner().equals(audio))continue;
            if(n.calls(RECORD,"startRecording")&&n.calls(CODEC,"start")){start=n;add("audioStart",n.h);}
            if(n.calls(RECORD,"stop")&&n.calls(CODEC,"stop"))add("audioStop",n.h);
            if(n.calls(CODEC,"dequeueOutputBuffer")&&n.calls(CODEC,"releaseOutputBuffer")){drain=n;add("audioDrain",n.h);}
            if(n.calls(CODEC,"dequeueInputBuffer")&&n.calls(CODEC,"queueInputBuffer")){eos=n;add("audioEnd",n.h);}
            if(n.calls("Landroid/media/AudioRecord$Builder;","setAudioPlaybackCaptureConfig")
                 &&n.calls("Landroid/media/AudioRecord$Builder;","build")){init=n;add("audioInit",n.h);}
        }
        for(String role:new String[]{"audioStart","audioStop","audioDrain","audioEnd","audioInit","audioLoop",
                "audioPosition","videoClock","videoDrain"})unique(role,null);
        if(submit==null||start==null||drain==null||eos==null||init==null||
                !submit.calls.contains(drain.h)||!eos.calls.contains(drain.h))return;
        // The PCM writer and drain share a codec, a running flag and the
        // mux-ready flag. Only the running flag is set by AudioRecord startup.
        for(Hit f:submit.reads){
            if(f.proto().equals(CODEC)&&start.reads.contains(f)&&drain.reads.contains(f))add("audioCodec",f);
            if(f.proto().equals("Z")&&drain.reads.contains(f))
                add(start.writes.contains(f)?"audioRunning":"audioMux",f);
            if(f.proto().equals("J")&&submit.writes.contains(f)&&eos.reads.contains(f)&&drain.writes.contains(f))add("audioPts",f);
        }
        // Follow the return value of AudioRecord.Builder.build() to its field.
        // A second audio input or an ambiguous builder path disables this adapter.
        for(Hit f:init.playbackFields)if(start.reads.contains(f))add("playbackInput",f);
        for(Hit f:start.reads)if(f.proto().equals(RECORD)&&!init.playbackFields.contains(f))add("otherInput",f);
        for(String role:new String[]{"audioRunning","audioMux","audioCodec","audioPts","playbackInput","otherInput"})unique(role,null);
        for(Hit f:drain.reads)if(f.proto().equals("Landroid/media/MediaCodec$BufferInfo;"))add("audioInfo",f);
        for(Hit f:start.writes)if(f.proto().equals("I"))add("audioBlock",f);
        // Only change playback channels if both the microphone branch
        // and the matching AAC initializer are identified on this build.
        if(init.permissionFlag!=null&&init.calls("Landroid/content/Context;","checkSelfPermission")
            &&init.calls(RECORD,"<init>")&&init.permissionFlag.proto().equals("Z")){
            for(Node n:nodes){
                if(n.h.equals(unique("audioLoop",null))&&n.reads.contains(init.permissionFlag))
                    add("micEnabled",init.permissionFlag);
                if(n.h.owner().equals(audio)&&n.h.proto().equals("(I)V")&&init.calls.contains(n.h)
                        &&n.calls("Landroid/media/MediaFormat;","createAudioFormat")
                        &&n.calls(CODEC,"configure")&&n.strings.contains("audio/mp4a-latm")
                        &&n.strings.contains("channel-mask")&&n.strings.contains("max-input-size"))
                    for(Hit field:n.writes)if(field.proto().equals("I")&&submit.reads.contains(field))
                        add("aacChannels",n.h);
            }
        }
        Hit info=unique("audioInfo",null);
        for(Node n:nodes){
            if(n.h.proto().equals("(I)V")&&drain.calls.contains(n.h)&&n.reads.contains(info)
                    &&n.calls(CODEC,"getOutputBuffer")&&n.calls(MUX,"writeSampleData"))add("audioWrite",n.h);
        }
        unique("audioWrite",null);
        add("audioValidated",input);
    }
    private void linkVideo(Hit prepare,Hit ctor)throws NoSuchMethodException{
        String video=prepare.owner(),surface=ctor.owner(),params=ctor.proto().substring(1+SURFACE.length());
        String config=params.substring(0,params.indexOf(';')+1),callback=params.substring(config.length()+2,params.length()-2);
        for(Node n:nodes)if(n.h.equals(prepare)){
            if(n.calls(CODEC,"createEncoderByType")&&n.calls.contains(new Hit(CODEC,"configure",
                    "(Landroid/media/MediaFormat;Landroid/view/Surface;Landroid/media/MediaCrypto;I)V")))add("hdrFactory",prepare);
            List<Hit> dimensions=n.matching(config,"()I");
            if(dimensions.size()<3)return;
            for(Node init:nodes)if(init.h.equals(ctor)){
                fieldsOf("callback",init.writes,callback,surface);
                Hit w=init.saved.get(dimensions.get(0)),h=init.saved.get(dimensions.get(1));
                if(w==null||h==null||w.equals(h))return;
                add("width",w);add("height",h);
                for(Hit getter:init.matching(config,"()I"))if(dimensions.contains(getter)&&!getter.equals(dimensions.get(0))&&!getter.equals(dimensions.get(1)))add("fps",getter);
            }
            fieldsOf("settings",n.reads,config,video);
            for(Hit getter:n.matching(surface,"()"+SURFACE))add("getter",getter);
        }
        for(Node n:nodes){
            Hit h=n.h;String s=h.proto(),o=h.owner();
            if(o.equals(surface)){
                if(s.equals("(J)V")&&n.calls("Landroid/opengl/EGLExt;","eglPresentationTimeANDROID"))add("present",h);
                if(s.equals("(Landroid/view/Surface;)V")&&n.calls("Landroid/opengl/EGL14;","eglCreateWindowSurface"))add("initialize",h);
                if(h.equals(unique("getter",surface)))fieldsOf("input",n.reads,SURFACE,surface);
                if(!s.equals("()V"))continue;
                if(n.calls("Landroid/opengl/EGL14;","eglMakeCurrent"))add("current",h);
                if(n.calls("Landroid/graphics/SurfaceTexture;","setDefaultBufferSize")&&n.calls(SURFACE,"<init>"))add("texture",h);
                if(n.calls(SURFACE,"release")&&n.calls("Landroid/graphics/SurfaceTexture;","release"))add("release",h);
                if(n.calls("Landroid/os/HandlerThread;","quitSafely")){
                    add("finish",h);
                    for(Hit call:n.matching(callback,"()V"))add("callbackStop",call);
                }else if(n.calls("Ljava/util/concurrent/atomic/AtomicBoolean;","set")){
                    if(n.calls("Landroid/os/HandlerThread;","<init>"))add("run",h);
                    else add("halt",h);
                }
            }
            if(s.equals("()V")&&h.name().equals("run")&&n.strings.contains("VideoThread start running...")
                    &&!n.matching(video,"("+video+")V").isEmpty())add("videoLoop",h);
            if(o.equals(video)&&s.equals("()V")){
                if(n.calls("Landroid/media/MediaCodec;","start")){
                    add("start",h);for(Hit time:n.matching(surface,"(J)V"))add("time",time);
                }
                if(n.calls("Landroid/media/MediaCodec;","stop"))add("stop",h);
                if(n.calls("Landroid/media/MediaCodec;","dequeueOutputBuffer"))
                    for(Hit call:n.calls)if(call.proto().equals("(Ljava/lang/Exception;)V")&&n.reads.stream().anyMatch(f->f.proto().equals(call.owner()))){
                        fieldsOf("listener",n.reads,call.owner(),o);add("callbackError",call);
                    }
            }
        }
        Hit start=unique("start",video),stop=unique("stop",video);
        for(Node n:nodes){
            if(n.h.equals(start)&&!n.calls.contains(unique("run",surface)))throw new NoSuchMethodException("unlinked run");
            if(n.h.equals(stop)&&(!n.calls.contains(unique("halt",surface))||!n.calls.contains(unique("finish",surface))))throw new NoSuchMethodException("unlinked stop");
        }
        // Optional. Match only a recorder helper called by both lifecycle methods.
        Node begin=null,end=null;
        for(Node n:nodes){
            if(n.h.equals(start))begin=n;
            if(n.h.equals(stop))end=n;
        }
        if(begin!=null&&end!=null)for(Node n:nodes){
            if(n.h.proto().equals("(Z)V")&&begin.calls.contains(n.h)&&end.calls.contains(n.h)
                    &&((n.strings.contains("setGlobalHdrEnabled")&&n.calls("Ljava/lang/reflect/Method;","invoke"))
                        ||n.calls("Landroid/view/SurfaceControl;","setGlobalHdrEnabled")))add("globalHdr",n.h);
        }
        add("validated",ctor);
    }
    Method method(ClassLoader cl,String role,String owner)throws Exception{return unique(role,owner).resolve(cl);}
    Field field(ClassLoader cl,String role,String owner)throws Exception{
        Hit h=unique(role,owner);Field f=type(cl,h.owner()).getDeclaredField(h.name());f.setAccessible(true);
        if(!java.lang.invoke.MethodType.methodType(f.getType()).toMethodDescriptorString().equals("()"+h.proto()))throw new NoSuchFieldException(role);
        return f;
    }
}
