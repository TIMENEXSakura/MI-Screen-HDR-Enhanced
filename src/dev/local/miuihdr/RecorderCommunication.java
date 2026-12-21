package dev.local.miuihdr;

import android.content.Context;
import android.content.SharedPreferences;
import android.app.Application;
import android.net.Uri;
import android.os.*;
import java.util.UUID;
import java.util.concurrent.*;
import org.json.JSONObject;

/** Both settings screens use the same provider; recorder processes never run su. */
final class RecorderCommunication {
    private static final Uri URI=Uri.parse("content://dev.local.miuihdr.options");
    private static final ScheduledExecutorService io=Executors.newSingleThreadScheduledExecutor(r->{Thread t=new Thread(r,"mi-hdr-recorder-ipc");t.setDaemon(true);return t;});
    private static final Handler main=new Handler(Looper.getMainLooper());
    private static Context context;
    private static boolean started;
    private static final String RECORDER_PACKAGE="com.miui.screenrecorder";
    private static Bundle state=new Bundle();
    static synchronized Bundle current(){return new Bundle(state);}
    private static synchronized Bundle adopt(Bundle reply) {
        if(reply==null)throw new IllegalStateException(Lang.pick("未收到主模块的设置回报","No reply from the manager"));
        Bundle next=new Bundle(reply);
        // A heartbeat already in flight must not undo a newer confirmed save.
        if(next.getLong("settings_revision",-1)<state.getLong("settings_revision",-1)) {
            next.putString("sync_profiles",state.getString("sync_profiles",""));
            next.putString("backend",state.getString("backend"));
            for(String key:RecorderOptions.PICKS)next.putString(key,state.getString(key,"auto"));
            next.putInt(PcmGain.KEY,state.getInt(PcmGain.KEY,0));
            next.putInt(AudioBufferPolicy.BUFFER,state.getInt(AudioBufferPolicy.BUFFER,AudioBufferPolicy.AUTO));
            next.putInt(AudioBufferPolicy.BLOCK,state.getInt(AudioBufferPolicy.BLOCK,AudioBufferPolicy.READ));
            next.putInt(RecorderOptions.HS,state.getInt(RecorderOptions.HS,RecorderOptions.DEFAULT_HS));
            next.putInt("timeout_ms",state.getInt("timeout_ms",2000));
            next.putBoolean("timeout_fatal",state.getBoolean("timeout_fatal",false));
            for(String key:RecorderOptions.SWITCHES)next.putBoolean(key,state.getBoolean(key,RecorderOptions.defaultOn(key)));
            next.putLong("settings_revision",state.getLong("settings_revision"));
        }
        state=next;return new Bundle(state);
    }
    static Bundle settings(Context app,boolean refresh) {
        Bundle request=new Bundle();request.putBoolean("refresh",refresh);
        Bundle reply=adopt(app.getContentResolver().call(URI,"recorder_settings",null,request));
        rememberConfirmed(app,reply);
        return reply;
    }
    // Never wait on the encoder thread for an unbounded provider launch.
    // Use one worker and coalesce concurrent starts. A late successful reply
    // refreshes the next recording, never an active encoder.
    private static final ExecutorService startup=Executors.newSingleThreadExecutor(r->{
        Thread t=new Thread(r,"mi-hdr-recorder-config");t.setDaemon(true);return t;
    });
    private static Future<Bundle> pending;
    private static synchronized Future<Bundle> fetch(Context app){
        if(pending==null||pending.isDone())pending=startup.submit(()->settings(app,false));
        return pending;
    }
    static Bundle recordingOptions(Context app){
        Bundle cached=readConfirmed(app);
        try{return fetch(app).get(cached==null?1200:180,TimeUnit.MILLISECONDS);}
        catch(InterruptedException e){Thread.currentThread().interrupt();}
        catch(ExecutionException|TimeoutException e){HookRuntime.log("Recorder settings: "+e);}
        if(cached!=null)cached.putBoolean("settings_cached",true);
        return cached;
    }
    private static SharedPreferences recorderCache(Context app) {
        if(app==null || !RECORDER_PACKAGE.equals(app.getPackageName()))return null;
        String process=Application.getProcessName();
        if(process==null || !(process.equals(RECORDER_PACKAGE)||process.startsWith(RECORDER_PACKAGE+":")))return null;
        return app.getSharedPreferences("mi_hdr_recorder_snapshot_v1_"+Integer.toHexString(process.hashCode()),Context.MODE_PRIVATE);
    }
    private static synchronized void rememberConfirmed(Context app,Bundle value) {
        try {
            SharedPreferences p=recorderCache(app);if(p==null||value==null)return;
            if(!value.containsKey("backend")||!value.containsKey("timeout_ms")||!value.containsKey("timeout_fatal")||!value.containsKey("settings_revision"))return;
            RecorderSnapshot s=RecorderSnapshot.validate(value.getString("backend"),value.getInt("timeout_ms"),value.getBoolean("timeout_fatal"),value.getLong("settings_revision",-1));
            if(s==null||s.revision<state.getLong("settings_revision",-1))return;
            String profiles=value.getString("sync_profiles","");
            int hs=RecorderOptions.ratio(value.getInt(RecorderOptions.HS,RecorderOptions.DEFAULT_HS));
            int capacity=AudioBufferPolicy.capacity(value.getInt(AudioBufferPolicy.BUFFER,AudioBufferPolicy.AUTO));
            int block=AudioBufferPolicy.block(value.getInt(AudioBufferPolicy.BLOCK,AudioBufferPolicy.READ));
            int gain=PcmGain.validOrZero(value.getInt(PcmGain.KEY,0));
            boolean same=gain==p.getInt(PcmGain.KEY,Integer.MIN_VALUE)&&capacity==p.getInt(AudioBufferPolicy.BUFFER,Integer.MIN_VALUE)
                    &&block==p.getInt(AudioBufferPolicy.BLOCK,-1)&&hs==p.getInt(RecorderOptions.HS,-1)&&profiles.equals(p.getString("sync_profiles",""));
            for(String key:RecorderOptions.PICKS)
                if(!RecorderOptions.pick(key,value.getString(key,"auto")).equals(p.getString(key,"")))same=false;
            for(String key:RecorderOptions.SWITCHES)
                if(!p.contains(key)||value.getBoolean(key,RecorderOptions.defaultOn(key))!=p.getBoolean(key,RecorderOptions.defaultOn(key)))same=false;
            if(same&&p.contains("backend")&&p.contains("wait_ms")&&p.contains("fatal")&&p.contains("revision")
                    &&s.backend.equals(p.getString("backend",null))&&s.waitMs==p.getInt("wait_ms",-1)
                    &&s.timeoutFatal==p.getBoolean("fatal",false)&&s.revision==p.getLong("revision",-1))return;
            SharedPreferences.Editor save=p.edit().putInt(RecorderOptions.HS,hs).putString("sync_profiles",profiles);
            save.putInt(PcmGain.KEY,gain);
            save.putInt(AudioBufferPolicy.BUFFER,capacity).putInt(AudioBufferPolicy.BLOCK,block);
            for(String key:RecorderOptions.PICKS)save.putString(key,RecorderOptions.pick(key,value.getString(key,"auto")));
            for(String key:RecorderOptions.SWITCHES)save.putBoolean(key,value.getBoolean(key,RecorderOptions.defaultOn(key)));
            if(!save.putString("backend",s.backend).putInt("wait_ms",s.waitMs).putBoolean("fatal",s.timeoutFatal).putLong("revision",s.revision).commit())
                HookRuntime.log("Recorder configuration snapshot write failed");
        }catch(RuntimeException e){HookRuntime.log("Recorder configuration snapshot unavailable: "+e);}
    }
    private static Bundle readConfirmed(Context app) {
        try {
            SharedPreferences p=recorderCache(app);
            if(p==null||!p.contains("backend")||!p.contains("wait_ms")||!p.contains("fatal")||!p.contains("revision"))return null;
            RecorderSnapshot s=RecorderSnapshot.validate(p.getString("backend",null),p.getInt("wait_ms",-1),p.getBoolean("fatal",false),p.getLong("revision",-1));
            if(s==null)return null;
            Bundle b=new Bundle();b.putString("backend",s.backend);b.putInt("timeout_ms",s.waitMs);
            for(String key:RecorderOptions.SWITCHES)b.putBoolean(key,p.getBoolean(key,RecorderOptions.defaultOn(key)));
            for(String key:RecorderOptions.PICKS)b.putString(key,RecorderOptions.pick(key,p.getString(key,"auto")));
            b.putInt(PcmGain.KEY,PcmGain.validOrZero(p.getInt(PcmGain.KEY,0)));
            b.putInt(AudioBufferPolicy.BUFFER,AudioBufferPolicy.capacity(p.getInt(AudioBufferPolicy.BUFFER,AudioBufferPolicy.AUTO)));
            b.putInt(AudioBufferPolicy.BLOCK,AudioBufferPolicy.block(p.getInt(AudioBufferPolicy.BLOCK,AudioBufferPolicy.READ)));
            b.putInt(RecorderOptions.HS,RecorderOptions.ratio(p.getInt(RecorderOptions.HS,RecorderOptions.DEFAULT_HS)));
            b.putString("sync_profiles",p.getString("sync_profiles",""));
            b.putBoolean("timeout_fatal",s.timeoutFatal);b.putLong("settings_revision",s.revision);return b;
        }catch(RuntimeException e){HookRuntime.log("Recorder configuration snapshot read failed: "+e);return null;}
    }
    static Bundle save(Context app,Bundle request) {
        Bundle confirmed=adopt(app.getContentResolver().call(URI,"recorder_configure",null,request));
        rememberConfirmed(app,confirmed);
        return confirmed;
    }
    static Bundle saveSystem(Context app,String mode) {
        Bundle request=new Bundle();request.putString("mode",mode);
        Bundle reply=app.getContentResolver().call(URI,"recorder_select",null,request);
        if(reply==null||!reply.getBoolean("queued"))throw new IllegalStateException(Lang.pick("系统后端设置未被接收","The system renderer change was not accepted"));
        return settings(app,false);
    }
    static synchronized void start(Context app,String process) {
        if(started)return;started=true;context=app.getApplicationContext();
        io.scheduleWithFixedDelay(RecorderCommunication::exchange,0,10,TimeUnit.SECONDS);
    }
    static void ping(){if(started)io.execute(RecorderCommunication::exchange);}
    static void selectSystem(String mode){if(started)io.execute(()->{
        try {saveSystem(context,mode);}catch(Throwable e){RecorderHook.notifyError(Lang.pick("系统后端未保存：","Couldn’t save renderer: ")+e.getMessage());}
        exchange();
    });}
    private static void exchange() {
        try {
            String nonce=UUID.randomUUID().toString();Bundle request=new Bundle();request.putString("nonce",nonce);
            request.putString("phase",RecorderHook.phase);request.putString("actual",RecorderHook.actual);request.putString("detail",RecorderHook.detail);
            request.putString("hdr_status",RecorderHook.hdrStatus);
            String audio=RecorderHook.audioStatus,edit=RecorderHook.editStatus;
            int sep=audio.indexOf("|");
            if(!edit.isEmpty())audio=sep<0?audio+" · "+edit:audio.substring(0,sep)+" · "+edit+audio.substring(sep);
            request.putString("audio_status",audio);
            Bundle reply=context.getContentResolver().call(URI,"recorder_ping",null,request);
            if(reply==null||!nonce.equals(reply.getString("nonce")))throw new IllegalStateException(Lang.pick("通讯响应未通过校验","Unable to verify the response"));
            Bundle confirmed=adopt(reply);
            rememberConfirmed(context,confirmed);
        }catch(Throwable e){synchronized(RecorderCommunication.class){
            state.putString("root_status",Lang.pick("主模块通讯失败：","Manager unavailable: ")+e.getMessage());state.putBoolean("root_fresh",false);
            state.putString("recorder_phase","unknown");state.putString("actual","unknown");
        }}
        main.post(RecorderPreferences::refresh);
    }
    static String recordingLabel(Bundle s) {
        return switch(s.getString("recorder_phase","unknown")) {
            case "recording"->Lang.pick("正在使用 ","Recording with ")+RecorderOptions.label(s.getString("recorder_backend","idle"))+Lang.pick(" 录屏"," ");
            case "prepared"->Lang.pick("正在准备录屏","Preparing to record");
            case "error"->Lang.pick("录屏启动失败","Couldn’t start recording");
            case "unsupported"->Lang.pick("当前小米录屏版本暂未适配","This version of Xiaomi Screen Recorder is not supported yet.");
            case "loaded","idle"->Lang.pick("录屏已就绪","Ready to record");
            default->Lang.pick("等待小米录屏连接","Waiting for Xiaomi Screen Recorder");
        };
    }
    static String timeoutSummary(Bundle s) {
        try {
            JSONObject stats=new JSONObject(s.getString("recorder_detail",""));
            long count=stats.optLong("fence_timeouts"),fps=stats.optLong("fixed_fps");
            String line=fps>0?Lang.pick("固定 ","Fixed ")+fps+Lang.pick(" FPS · 已提交 "," FPS · Submitted ")+stats.optLong("submitted")+Lang.pick(" 帧，其中重复 "," frames · Repeated ")+stats.optLong("repeated")+Lang.pick(" 帧"," frames"):"";
            if(stats.optLong("missed")>0)line+=Lang.pick(" · 编码过载，缺 "," · Encoder overloaded · Dropped ")+stats.optLong("missed")+Lang.pick(" 帧"," frames");
            return count>0?line+Lang.pick("  等待超时 "," · Timeouts: ")+count+Lang.pick(" 帧"," frames"):line;
        }catch(Exception ignored){return "";}
    }
    static String summary() {
        Bundle s=current();String timeouts=timeoutSummary(s);
        return recordingLabel(s)+"\n"+s.getString("root_status",Lang.pick("等待底层模块连接","Waiting for the system module"))+
            Lang.pick("\n当前系统合成方式为 ","\nSystem renderer: ")+RecorderOptions.label(s.getString("actual","unknown"))+
            (s.getBoolean("system_saving")?Lang.pick("\n正在保存系统合成方式…","\nSaving system renderer…"):"\n"+s.getString("message",""))+
            (s.getString("selection_error","").isEmpty()?"":"\n"+s.getString("selection_error"))+
            (timeouts.isEmpty()?"":"\n"+timeouts);
    }
}
