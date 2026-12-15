package dev.local.miuihdr;

import java.io.IOException;
import java.lang.reflect.*;
import java.util.*;

/** Resolve independently per APK. Framework calls identify recorder roles;
 * the selected constructor and its callers must belong to the same graph. */
final class RecorderDex extends ScreenshotDex {
    private static final String SURFACE="Landroid/view/Surface;",MUX="Landroid/media/MediaMuxer;";
    static final String PREF="Landroidx/preference/Preference;", GROUP="Landroidx/preference/PreferenceGroup;";
    private final Set<String> candidates=new HashSet<>();
    private final List<Node> nodes=new ArrayList<>();
    private static final class Node {
        final Hit h;
        final List<Hit> calls=new ArrayList<>(),reads=new ArrayList<>(),writes=new ArrayList<>();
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
            if(t.equals(MUX)||t.equals("Landroid/opengl/EGLDisplay;"))candidates.add(owner);
            if(t.equals("Landroid/content/SharedPreferences;"))prefs=true;
            if(t.endsWith("Preference;"))rows=true;
        }
        if(prefs&&rows)candidates.add(owner);
    }
    void index(Reader r,String owner,int m,String sig,int code){
        boolean full=candidates.contains(owner)||owner.equals(PREF)||owner.equals(GROUP)
                ||owner.endsWith("/DropDownPreference;")||owner.endsWith("/ScreenRecorderApplication;");
        if(!full&&!sig.equals("(J)V"))return;
        Node n=new Node(new Hit(owner,r.str(r.i(m+4)),sig));
        Hit last=null;
        for(int p=code+16,end=p+2*r.i(code+12);p<end;){
            int op=r.b[p]&255;
            if(op==0&&r.b[p+1]!=0)break;
            if(op==0x1a||op==0x1b)n.strings.add(r.str(op==0x1a?r.u(p+2):r.i(p+2)));
            if((op>=0x6e&&op<=0x72)||(op>=0x74&&op<=0x78)){
                int ref=r.methods+8*r.u(p+2);
                last=new Hit(r.type(r.u(ref)),r.str(r.i(ref+4)),r.proto(ref));n.calls.add(last);
            }
            if(op>=0x52&&op<=0x5f){
                int f=r.i(84)+8*r.u(p+2);
                Hit field=new Hit(r.type(r.u(f)),r.str(r.i(f+4)),r.type(r.u(f+2)));
                if(op<=0x58)n.reads.add(field);
                else{
                    n.writes.add(field);
                    if(last!=null&&last.proto().equals("()I")&&op==0x59)n.saved.put(last,field);
                    last=null;
                }
            }
            p+=2*r.width(op);
        }
        if(full||n.strings.contains("TimeSyncer"))nodes.add(n);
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
        }catch(NoSuchMethodException unavailable){/* diagnostics are optional */}
    }
    private void linkVideo(Hit prepare,Hit ctor)throws NoSuchMethodException{
        String video=prepare.owner(),surface=ctor.owner(),params=ctor.proto().substring(1+SURFACE.length());
        String config=params.substring(0,params.indexOf(';')+1),callback=params.substring(config.length()+2,params.length()-2);
        for(Node n:nodes)if(n.h.equals(prepare)){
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
        add("validated",ctor);
    }
    Method method(ClassLoader cl,String role,String owner)throws Exception{return unique(role,owner).resolve(cl);}
    Field field(ClassLoader cl,String role,String owner)throws Exception{
        Hit h=unique(role,owner);Field f=type(cl,h.owner()).getDeclaredField(h.name());f.setAccessible(true);
        if(!java.lang.invoke.MethodType.methodType(f.getType()).toMethodDescriptorString().equals("()"+h.proto()))throw new NoSuchFieldException(role);
        return f;
    }
}
