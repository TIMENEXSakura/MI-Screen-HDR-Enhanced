package dev.local.miuihdr;

import android.os.*;
import java.io.*;
import java.nio.charset.StandardCharsets;
import java.util.*;
import java.util.concurrent.*;

/** Root communication is performed only in the HDR manager's provider process. */
final class RecorderModuleBridge {
    private static final ExecutorService io=Executors.newSingleThreadExecutor(r->{Thread t=new Thread(r,"hdr-module-channel");t.setDaemon(true);return t;});
    private static final Map<Integer,Child> children=new HashMap<>();
    private static Map<String,String> root=Map.of();
    private static String message="", rootStatus=Lang.pick("等待底层模块连接","Waiting for the system module");
    private static long lastRoot, lastAttempt=-10000;
    private static boolean reading,saving;
    private static String pendingMode="",selectionError="";
    private record Child(int pid,String phase,String backend,String detail,String audio,String hdr,long time){}
    private static Child currentChild(long now) {
        return children.values().stream().filter(c->now-c.time<30000)
            .max(Comparator.<Child>comparingInt(c->switch(c.phase){
                case "recording"->5;case "error"->4;case "unsupported"->3;case "prepared"->2;case "idle"->1;default->0;
            }).thenComparingLong(c->c.time)).orElse(null);
    }
    static synchronized boolean activeRecorder(int pid){
        Child c=children.get(pid);
        return c!=null&&"recording".equals(c.phase)&&SystemClock.elapsedRealtime()-c.time<30000;
    }
    static synchronized boolean recording() {
        return children.values().stream().anyMatch(c->RecorderOptions.recording(c.phase)&&SystemClock.elapsedRealtime()-c.time<30000);
    }
    static synchronized void refresh() {
        long now=SystemClock.elapsedRealtime();
        if(reading || saving || now-lastAttempt<10000)return;
        reading=true;lastAttempt=now;io.execute(()->update("status",""));
    }
    static synchronized Bundle snapshot() {
        long now=SystemClock.elapsedRealtime();
        Child child=currentChild(now);
        boolean fresh=lastRoot>0&&now-lastRoot<35000;
        Bundle response=new Bundle();
        response.putString("recorder_phase",child==null?"unknown":child.phase);
        response.putString("recorder_backend",child==null?"idle":child.backend);
        response.putString("recorder_detail",child==null?"":child.detail);
        response.putString("hdr_status",child==null?"":child.hdr);
        response.putString("audio_status",child==null?"":child.audio);
        response.putBoolean("recording",recording());
        response.putString("root_status",lastRoot>0&&!fresh?Lang.pick("底层状态已过期，正在重新确认","Checking module status again"):rootStatus);
        response.putBoolean("root_fresh",fresh);
        response.putString("root_stage",fresh?root.getOrDefault("stage","waiting"):"unknown");
        response.putString("selected",root.getOrDefault("selected","default"));
        response.putString("actual",fresh?root.getOrDefault("actual","unknown"):"unknown");
        response.putString("message",message);
        response.putString("pending_system",pendingMode);
        response.putString("selection_error",selectionError);
        response.putBoolean("system_saving",saving);
        return response;
    }
    static synchronized Bundle ping(int pid,Bundle request) {
        String nonce=request==null?"":request.getString("nonce","");
        if(!nonce.matches("[a-f0-9-]{36}"))throw new IllegalArgumentException("Invalid nonce");
        String phase=request.getString("phase","loaded"),backend=request.getString("actual","idle");
        if(!List.of("loaded","prepared","recording","idle","error","unsupported").contains(phase) || !List.of("gles","vulkan","idle").contains(backend))throw new IllegalArgumentException("Invalid recorder status");
        String detail=request.getString("detail","");if(detail.length()>2048)detail=detail.substring(0,2048);
        String audio=request.getString("audio_status","");
        if(audio.length()>512)audio=audio.substring(0,512);
        String hdr=request.getString("hdr_status","");
        if(hdr.length()>256)hdr=hdr.substring(0,256);
        children.put(pid,new Child(pid,phase,backend,detail,audio,hdr,SystemClock.elapsedRealtime()));
        children.values().removeIf(c->SystemClock.elapsedRealtime()-c.time>30000);
        Child child=currentChild(SystemClock.elapsedRealtime());
        if(!reading&&!saving){reading=true;lastAttempt=SystemClock.elapsedRealtime();io.execute(()->update("report",child.phase+" "+child.backend+" "+child.pid));}
        Bundle response=snapshot();response.putString("nonce",nonce);
        return response;
    }
    static synchronized Bundle select(Bundle request) {
        String mode=request==null?"":request.getString("mode","");
        if(!List.of("default","gles","vulkan").contains(mode))throw new IllegalArgumentException("Invalid backend");
        if(recording())throw new IllegalStateException(Lang.pick("请先停止录屏","Stop recording first"));
        if(saving)throw new IllegalStateException(Lang.pick("正在保存系统后端，请稍后重试","Saving renderer. Try again shortly."));
        saving=true;pendingMode=mode;selectionError="";io.execute(()->update("select",mode));
        Bundle reply=new Bundle();reply.putBoolean("queued",true);return reply;
    }
    private static void update(String action,String args) {
        try {
            Map<String,String> result=exchange(action,args);
            if(action.equals("select")&&!args.equals(result.get("selected")))throw new IOException(Lang.pick("系统后端未确认保存，请重试","Couldn’t verify the saved renderer. Try again."));
            synchronized(RecorderModuleBridge.class){
                root=result;lastRoot=SystemClock.elapsedRealtime();
                rootStatus=switch(result.get("stage")){
                    case "ready"->Lang.pick("底层模块已连接","System module connected");
                    case "prepared"->Lang.pick("底层模块已安装，正在校验启动","Checking startup");
                    case "disabled"->Lang.pick("底层模块已停用","System module disabled");
                    case "removing"->Lang.pick("底层模块等待卸载","Removal pending");
                    case "stale"->Lang.pick("底层进程已变化，请重启后重新校验","System process changed. Restart to verify.");
                    default->Lang.pick("正在连接底层模块","Connecting to system module");
                };
                message=switch(result.getOrDefault("result","")){
                    case "queued"->Lang.pick("系统合成设置已保存，重启手机后生效。","Renderer saved. Restart to apply.");
                    case "verified"->Lang.pick("系统合成方式已生效。","System renderer active.");
                    case "pending"->Lang.pick("正在检查系统合成方式。","Checking system renderer.");
                    case "not_verified","previous_boot_failed","failed","property_error"->Lang.pick("切换失败，已撤销更改。请重启手机。","Change rolled back. Restart your phone.");
                    case "unsupported"->Lang.pick("系统未检测到所需后端，保留默认。","Renderer unavailable. Kept the system default.");
                    case "conflict"->Lang.pick("其他模块已设置系统合成方式。","Another module controls the system renderer.");
                    default->Lang.pick("跟随系统设置。","Using system settings.");
                };
            }
        }catch(Exception e){synchronized(RecorderModuleBridge.class){
            if(action.equals("select"))selectionError=e.getMessage()==null?Lang.pick("系统后端保存失败","Couldn’t save renderer"):e.getMessage();
            else{rootStatus=Lang.pick("底层模块未连接","System module not connected");message=e.getMessage();lastRoot=0;}
        }}
        finally{synchronized(RecorderModuleBridge.class){if(action.equals("select")){saving=false;pendingMode="";}else reading=false;}}
    }
    private static Map<String,String> exchange(String action,String args)throws Exception {
        String nonce=UUID.randomUUID().toString();
        String script="[ \"$(id -u)\" = 0 ] || exit 10\n"+
            "for base in /data/adb/modules /data/adb/modules_update; do\nfor directory in \"$base\"/*; do\n"+
            "[ -f \"$directory/control.sh\" ] || continue\n"+
            "[ ! -e \"$directory/disable\" ] && [ ! -e \"$directory/remove\" ] || continue\n"+
            "[ \"$(cat \"$directory/communication.protocol\" 2>/dev/null)\" = mi-screen-hdr-enhanced/2 ] || continue\n"+
            "printf 'current_boot=%s\\n' \"$(cat /proc/sys/kernel/random/boot_id)\"\n"+
            "/system/bin/sh \"$directory/control.sh\" "+action+" "+nonce+" "+args+"\nexit $?\ndone\ndone\nexit 11";
        java.lang.Process process=new ProcessBuilder("su","-c",script).redirectError(new File("/dev/null")).start();
        FutureTask<String> output=new FutureTask<>(()->{
            try(InputStream in=process.getInputStream();ByteArrayOutputStream out=new ByteArrayOutputStream()){
                byte[] block=new byte[1024];int n;while((n=in.read(block))>=0){if(out.size()+n>8192)throw new IOException(Lang.pick("模块回报异常","Invalid module response"));out.write(block,0,n);}return out.toString(StandardCharsets.UTF_8);
            }
        });
        Thread reader=new Thread(output,"hdr-module-response");reader.setDaemon(true);reader.start();
        try {
            if(!process.waitFor(15,TimeUnit.SECONDS))throw new IOException(Lang.pick("检查模块超时，请确认小米截录增强已获得 Root 授权。","Module check timed out. Check root access for MI Capture Plus."));
            String response=output.get(2,TimeUnit.SECONDS);
            if(process.exitValue()==11)throw new IOException(Lang.pick("请在小米截录增强首页安装或更新「HDR 截屏」模块。","Install or update the HDR screenshot module on Home."));
            if(process.exitValue()!=0&&response.contains("error=mode_save"))throw new IOException(Lang.pick("系统合成设置未保存，请检查待更新模块","Renderer not saved. Check pending updates."));
            if(process.exitValue()!=0)throw new IOException(response.contains("error=unsupported")?Lang.pick("未检测到所需系统后端","Required renderer unavailable"):response.contains("error=conflict")?Lang.pick("其他模块正在设置系统后端","Another module controls this renderer"):response.contains("error=boot_busy")?Lang.pick("启动校验尚未完成","Startup check in progress"):response.contains("error=disabled")?Lang.pick("底层模块已停用","System module disabled"):Lang.pick("操作未完成，请检查 Root 授权与模块状态","Check root access and module status."));
            Map<String,String> values=new HashMap<>();
            for(String line:response.split("\n")){if(line.isEmpty())continue;int at=line.indexOf('=');if(at<1||values.put(line.substring(0,at),line.substring(at+1))!=null)throw new IOException(Lang.pick("通讯格式异常","Invalid response format"));}
            String uuid="[a-f0-9]{8}-[a-f0-9]{4}-[a-f0-9]{4}-[a-f0-9]{4}-[a-f0-9]{12}";
            if(!"mi-screen-hdr-enhanced/2".equals(values.get("protocol"))||!nonce.equals(values.get("challenge"))||
                !values.getOrDefault("installation","").matches(uuid)||!values.getOrDefault("boot","").matches(uuid)||!values.get("boot").equals(values.get("current_boot"))||
                !values.getOrDefault("stage","").matches("waiting|prepared|ready|stale|disabled|removing")||!values.getOrDefault("actual","").matches("unknown|gles|vulkan")||!values.getOrDefault("selected","").matches("default|gles|vulkan"))throw new IOException(Lang.pick("底层通讯校验失败","Couldn’t verify system module response"));
            return values;
        }finally{process.destroyForcibly();output.cancel(true);}
    }
}
