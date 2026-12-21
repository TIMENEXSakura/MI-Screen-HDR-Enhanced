package dev.local.miuihdr;

import android.app.Application;
import android.content.Context;
import android.os.*;
import android.view.Surface;
import android.hardware.display.VirtualDisplay;
import android.media.projection.MediaProjection;
import android.widget.Toast;
import dev.local.recorderlab.NativeBridge;
import java.lang.ref.WeakReference;
import java.lang.reflect.*;
import java.util.*;
import java.util.concurrent.*;
import org.json.JSONObject;

/** Adapter for Xiaomi's EncodeDecodeSurface graph. The native recorder keeps
 * owning its encoder, muxer, audio, controls, output path and recording session. */
final class RecorderHook {
    static volatile Context context;
    static volatile String phase="loaded", detail="", actual="idle";
    static volatile boolean compatible;
    static volatile String audioStatus="",editStatus="",hdrStatus="";
    private static final ThreadLocal<Bundle> preparedOptions=new ThreadLocal<>();
    static volatile boolean mp4Edits,audioSync,efficientVideo,automatic,advanced;
    static volatile String syncKey="";
    static volatile String syncProfiles="";
    private static final Map<Object,Session> sessions=Collections.synchronizedMap(new WeakHashMap<>());
    private static final ThreadLocal<Object> configuring=new ThreadLocal<>();
    private static final ScheduledExecutorService monitor=Executors.newSingleThreadScheduledExecutor(r -> {Thread t=new Thread(r,"mi-hdr-recorder-status");t.setDaemon(true);return t;});
    private static final Handler main=new Handler(Looper.getMainLooper());
    private static volatile Session active;
    private static Method callbackStop, callbackError;
    private static Field callback, codecListener;
    private static final class Session {
        long handle, base;
        boolean closed;
        String backend="vulkan",hdr="";
        volatile boolean mirrorRequested;
        synchronized boolean accepts(Object name,Object surface){
            return RecorderMirror.applies(name,surface,input,!hdr.isEmpty(),closed);
        }
        void report(JSONObject data){
            if(hdr.isEmpty()||data.optLong("submitted")==0)return;
            String source=data.optLong("hdr_frames")>0?Lang.pick("已检测到 HDR 标记","HDR metadata detected"):Lang.pick("未检测到 HDR 标记，画面可能已转为 SDR","HDR metadata missing. The image may be SDR");
            String next=hdr+" · "+source+(mirrorRequested?"":Lang.pick(" · 未启用屏幕增益修复"," · Screen gain fix inactive"));
            if(!next.equals(hdrStatus)){hdrStatus=next;RecorderCommunication.ping();}
        }
        Surface input;
        final WeakReference<Object> owner;
        Session(long h,Surface s,Object recorder) {handle=h;input=s;owner=new WeakReference<>(recorder);}
        synchronized void configure(boolean running,long time) {
            if(closed)return; if(time>0)base=time; NativeBridge.configure(handle,running,base);
        }
        synchronized String stats() {return closed?"{}":NativeBridge.stats(handle);}
        synchronized void close() {
            if(closed)return;closed=true;
            try{detail=NativeBridge.stats(handle);report(new JSONObject(detail));}catch(Exception ignored){}
            long closing=handle;handle=0;NativeBridge.requestStop(closing);
            // Xiaomi stops its encoder drain loop before releasing its renderer.
            // Return to that cleanup promptly so codec.stop can unblock the WSI.
            Thread cleanup=new Thread(() -> {
                try { HookRuntime.log("Recorder final stats="+NativeBridge.stop(closing)); }
                catch(Throwable e){HookRuntime.log("Recorder cleanup: "+e);}
                finally {if(input!=null){input.release();input=null;}}
            },"mi-hdr-recorder-release");cleanup.setDaemon(true);cleanup.start();
            if(active==this)active=null;
        }
    }
    static void install(ClassLoader loader,String process,android.content.pm.ApplicationInfo info) {
        try {
            RecorderDex dex=RecorderDex.scan(info.sourceDir,info.splitSourceDirs);
            // The entry now waits for Application and module verification.
            context=HookObjects.currentApplication();
            if(context==null)return;
            RecorderCommunication.start(context,process);
            installGraph(loader,process,dex);
            compatible=true;
            try {RecorderWait.install(loader,dex);}catch(Throwable failure){HookRuntime.log("Video codec wait unavailable: "+failure);}
            try {RecorderEdits.install(loader,dex);}catch(Throwable e){HookRuntime.log("MP4 timeline unavailable: "+e);}
            try {RecorderAudio.install(loader,dex);}catch(Throwable failure){
                RecorderAudio.unavailable(failure);
            }
            try {RecorderTiming.install(loader,dex);} catch(Throwable e){HookRuntime.log("Recorder timing unavailable: "+e);}
            try { RecorderPreferences.install(loader,dex); } catch(Throwable e) {detail=Lang.pick("小米设置页接入失败：","Recorder settings unavailable: ")+e;HookRuntime.log(detail);}
            try { RecorderExtraFps.install(loader,dex); } catch(Throwable e) {HookRuntime.log("Additional frame rates unavailable: "+e);}
            monitor.scheduleWithFixedDelay(RecorderHook::check,1,2,TimeUnit.SECONDS);
            HookRuntime.log("Xiaomi recorder graph adapter installed; shared backend settings connected");
        }catch(Throwable e){compatible=false;detail=Lang.pick("录屏接口未适配：","Unsupported recording API: ")+e;phase="unsupported";HookRuntime.log(detail);}
    }
    private static void installGraph(ClassLoader loader,String process,RecorderDex d)throws Exception {
        String sf=d.unique("validated",null).owner(),v=d.unique("prepare",null).owner();
        Class<?> surface=RecorderDex.type(loader,sf);
        Field width=d.field(loader,"width",sf),height=d.field(loader,"height",sf),input=d.field(loader,"input",sf);
        Field settings=d.field(loader,"settings",v);
        Class<?> config=settings.getType();
        callback=d.field(loader,"callback",sf);callbackStop=d.method(loader,"callbackStop",null);
        codecListener=d.field(loader,"listener",v);callbackError=d.method(loader,"callbackError",null);
        Method fps=d.method(loader,"fps",null),prepare=d.method(loader,"prepare",v),start=d.method(loader,"start",v),stop=d.method(loader,"stop",v);
        Method initialize=d.method(loader,"initialize",sf),current=d.method(loader,"current",sf),
            texture=d.method(loader,"texture",sf),release=d.method(loader,"release",sf),time=d.method(loader,"time",sf),
            run=d.method(loader,"run",sf),halt=d.method(loader,"halt",sf),finish=d.method(loader,"finish",sf),getter=d.method(loader,"getter",sf);
        for(Method m:new Method[]{fps,callbackStop,callbackError})m.setAccessible(true);
        if(fps.getDeclaringClass()!=config||callbackStop.getDeclaringClass()!=callback.getType()||
                callbackError.getDeclaringClass()!=codecListener.getType())throw new NoSuchMethodException("Recorder callback types");
        HookRuntime.log("Resolved recorder "+prepare+" surface="+sf+" fps="+fps);
        if(fps.getReturnType()!=int.class || getter.getReturnType()!=Surface.class)throw new NoSuchMethodException("Recorder graph shape changed");
        Constructor<?> constructor=surface.getDeclaredConstructor(Surface.class,config,long.class,int.class,callback.getType());
        if(!HookRuntime.deoptimize(constructor)||!HookRuntime.deoptimize(prepare)||!HookRuntime.deoptimize(start)||!HookRuntime.deoptimize(stop))
            throw new IllegalStateException(Lang.pick("无法确认录屏调用链去优化，保留原生后端","Couldn’t verify hooks. Using system renderer."));
        // Resolve the whole adapter before installing interception points.
        RecorderHdr.install(loader,d);
        try{installHdrMirror();}catch(Throwable unsupported){
            HookRuntime.log("HDR virtual display unavailable: "+unsupported);
        }
        HookRuntime.add(prepare,new HookRuntime.Callback(){
            @Override protected void before(HookRuntime.Call c){
                if(context==null)try{
                    Context owner=RecorderContext.owner(c.thisObject);
                    if(owner!=null){context=owner;RecorderCommunication.start(owner,process);}
                }catch(Throwable e){HookRuntime.log("Recorder owner context unavailable: "+e);}
                mp4Edits=false;editStatus="";audioSync=false;efficientVideo=false;automatic=false;advanced=false;syncKey="";syncProfiles="";audioStatus="";
                Bundle options=context==null?null:RecorderCommunication.recordingOptions(context);
                preparedOptions.set(options);RecorderHdr.begin(c.thisObject,options);
                configuring.set(c.thisObject);phase="prepared";detail="";RecorderCommunication.ping();}
            @Override protected void after(HookRuntime.Call c){configuring.remove();preparedOptions.remove();RecorderHdr.finish(c.thisObject,c.hasThrowable());if(c.hasThrowable()){phase="error";detail=Lang.pick("小米录屏准备失败：","Recorder setup failed: ")+detail;}RecorderCommunication.ping();}
        });
        HookRuntime.add(initialize,new HookRuntime.Callback(){@Override protected void before(HookRuntime.Call c){
            Context app=context;
            if(!compatible||configuring.get()==null)return;
            if(app==null){HookRuntime.log("No recorder context at encoder initialization");return;}
            try {
                Bundle options=preparedOptions.get();
                if(options==null){
                    detail=Lang.pick("无法读取设置，本次使用系统录屏","Can’t read settings. Using system recording.");
                    notifyError(detail);return;
                }
                HookRuntime.log("Recorder startup backend="+options.getString("backend")+" cached="+options.getBoolean("settings_cached")+" revision="+options.getLong("settings_revision"));
                audioSync=options.getBoolean("audio_sync",true);
                efficientVideo=options.getBoolean("efficient_video",true);
                Object recorder=configuring.get();
                boolean vk="vulkan".equals(options.getString("backend"));
                advanced=audioSync&&options.getBoolean("advanced_sync",false);
                mp4Edits=advanced&&options.getBoolean("mp4_edit_list",false);
                if(mp4Edits)editStatus=Lang.pick("未写入 MP4 标记，等待可用的单路音视频时钟","Waiting for audio and video timestamps");
                automatic=audioSync&&!advanced&&options.getBoolean("auto_sync",false);
                long ready=RecorderHdr.take((Surface)c.args[0]);
                boolean fixed=options.getBoolean("fixed_fps",true);
                if(!automatic&&!advanced&&!vk&&!fixed&&ready==0)return;
                int rate=0;
                if(advanced||ready==0)try{rate=(Integer)fps.invoke(settings.get(recorder));}
                catch(Throwable e){if(ready==0){if(vk||fixed)throw e;return;}}
                if(advanced){
                    try{
                        syncKey=SyncRoute.key(app,vk?"vulkan":"gles",rate,width.getInt(c.thisObject),height.getInt(c.thisObject));
                        syncProfiles=options.getString(SyncFit.TABLE,"");
                    }catch(Exception ignored){syncKey="";}
                }
                if(!automatic&&!vk&&!fixed&&ready==0)return;
                long handle=ready!=0?ready:NativeBridge.create((Surface)c.args[0],width.getInt(c.thisObject),height.getInt(c.thisObject),rate,vk);
                try {
                    NativeBridge.setInputWait(handle,options.getInt("timeout_ms",2000),options.getBoolean("timeout_fatal",false));
                    NativeBridge.configure(handle,false,0);
                    NativeBridge.setFixedRate(handle,fixed);
                    Session session=new Session(handle,NativeBridge.inputSurface(handle),recorder);
                    session.backend=vk?"vulkan":"gles";
                    if(ready!=0){
                        session.hdr=hdrStatus;
                        monitor.execute(RecorderMirror::available);
                    }
                    sessions.put(c.thisObject,session); input.set(c.thisObject,session.input);
                }catch(Throwable e){NativeBridge.stop(handle);throw e;}
                c.setResult(null);phase="prepared";actual=vk?"vulkan":"gles";detail=ready!=0?hdrStatus:options.getBoolean("settings_cached",false)
                    ?Lang.pick("录屏已就绪，暂时沿用上次的配置。","Ready with the last saved settings."):fixed?Lang.pick("固定帧率已就绪","Fixed frame rate ready"):Lang.pick("Vulkan 已就绪","Vulkan ready");
            }catch(Throwable e){
                phase="error";actual="idle";detail=e.toString();HookRuntime.log("Recorder initialization failed: "+e);
                c.setThrowable(new IllegalStateException(Lang.pick("无法启动所选录屏模式，请检查录屏设置","Recording mode unavailable. Check recording settings."),e));notifyError(detail);
            }
        }});
        for(Method target:new Method[]{current,texture})HookRuntime.add(target,new HookRuntime.Callback(){@Override protected void before(HookRuntime.Call c){if(sessions.containsKey(c.thisObject))c.setResult(null);}});
        HookRuntime.add(time,new HookRuntime.Callback(){@Override protected void before(HookRuntime.Call c){RecorderAudio.videoStart((Long)c.args[0]);Session s=sessions.get(c.thisObject);if(s!=null){s.configure(false,(Long)c.args[0]);c.setResult(null);}}});
        HookRuntime.add(run,new HookRuntime.Callback(){@Override protected void before(HookRuntime.Call c){Session s=sessions.get(c.thisObject);if(s!=null){s.configure(true,0);active=s;phase="recording";actual=s.backend;c.setResult(null);}}});
        HookRuntime.add(halt,new HookRuntime.Callback(){@Override protected void before(HookRuntime.Call c){Session s=sessions.get(c.thisObject);if(s!=null){s.configure(false,0);c.setResult(null);}}});
        HookRuntime.add(release,new HookRuntime.Callback(){@Override protected void before(HookRuntime.Call c){Session s=sessions.get(c.thisObject);if(s!=null){s.close();c.setResult(null);}}});
        HookRuntime.add(finish,new HookRuntime.Callback(){@Override protected void before(HookRuntime.Call c)throws Throwable{
            Session s=sessions.get(c.thisObject);if(s==null)return;
            s.close();c.setResult(null);
            try {callbackStop.invoke(callback.get(c.thisObject));}catch(Throwable e){HookRuntime.log("Recorder stop callback: "+e);}
        }});
        HookRuntime.add(start,new HookRuntime.Callback(){
            @Override protected void before(HookRuntime.Call c){RecorderHdr.enter(c.thisObject);}
            @Override protected void after(HookRuntime.Call c){
            RecorderHdr.leave(c.thisObject,c.hasThrowable());
            if(c.hasThrowable()){phase="error";detail=Lang.pick("小米录屏未能开始","Xiaomi Screen Recorder couldn’t start.");RecorderCommunication.ping();return;}
            phase="recording";if(active==null)actual="gles";
            RecorderWait.started(c.thisObject,efficientVideo);
            RecorderCommunication.ping();
        }});
        HookRuntime.add(stop,new HookRuntime.Callback(){@Override protected void before(HookRuntime.Call c){RecorderHdr.enter(c.thisObject);RecorderWait.stop();}@Override protected void after(HookRuntime.Call c){RecorderHdr.leave(c.thisObject,true);phase="idle";actual="idle";RecorderCommunication.ping();}});
    }
    private static void installHdrMirror()throws Exception{
        // The core & legacy engines use the same MediaProjection API. Require
        // the exact 10-bit input Surface from a live, successfully prepared
        // session. Never change flags, display selection, or projection grants.
        Method create=MediaProjection.class.getDeclaredMethod("createVirtualDisplay",
                String.class,int.class,int.class,int.class,int.class,Surface.class,
                VirtualDisplay.Callback.class,Handler.class);
        HookRuntime.add(create,new HookRuntime.Callback(){
            @Override protected void before(HookRuntime.Call c){
                if(c.args[5]==null)return;
                Session[] copy;
                synchronized(sessions){copy=sessions.values().toArray(new Session[0]);}
                for(Session session:copy){
                    if(!session.accepts(c.args[0],c.args[5])||!RecorderMirror.available())continue;
                    synchronized(session){
                        if(!session.accepts(c.args[0],c.args[5]))return;
                        if(!RecorderMirror.global())c.args[0]=RecorderMirror.NAME;
                        c.setObjectExtra("mirror",session);
                    }
                    return;
                }
            }
            @Override protected void after(HookRuntime.Call c){
                Session session=(Session)c.getObjectExtra("mirror");
                if(session!=null&&!c.hasThrowable()&&c.getResult()!=null)session.mirrorRequested=true;
            }
        });
    }
    static long firstCaptureUs(boolean producer) {
        Session session=active;
        if(session==null)return 0;
        try{return new JSONObject(session.stats()).optLong(producer?"producer_us":"first_capture_us",0);}
        catch(Exception ignored){return 0;}
    }
    private static void check() {
        try {
            Session session=active;if(session==null)return;
            String stats=session.stats();detail=stats;
            JSONObject data=new JSONObject(stats);session.report(data);
            String error=data.optString("error");
            if(error.isEmpty())return;
            phase="error";actual="idle";session.configure(false,0);active=null;notifyError(error);
            Object recorder=session.owner.get();
            if(recorder!=null){Object listener=codecListener.get(recorder);if(listener!=null)callbackError.invoke(listener,new IllegalStateException(session.backend+": "+error));}
        }catch(Throwable e){HookRuntime.log("Recorder monitor: "+e);}
    }
    static void notifyError(String error){Context app=context;if(app!=null)main.post(() -> Toast.makeText(app,Lang.pick("录屏：","Recording: ")+error,Toast.LENGTH_LONG).show());}
}
