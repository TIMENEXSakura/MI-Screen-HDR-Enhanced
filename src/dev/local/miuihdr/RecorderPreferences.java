package dev.local.miuihdr;

import android.content.Context;
import android.os.Bundle;
import android.util.AttributeSet;
import java.lang.reflect.*;
import java.util.*;

/** Native Xiaomi rows and dropdowns, sharing confirmed settings with the manager. */
final class RecorderPreferences {
    private record Rows(Object status,Object renderer,Object system,Object inputWait,Object policy,Object sync,Object efficient,Object fixed,Object gain,Object stereoMic){}
    private static final Map<Object,Rows> rows=Collections.synchronizedMap(new WeakHashMap<>());
    private static Class<?> preference,list,change;
    private static Method title,summary,entries,values,value,listen,add,screen;
    private static Field key;
    static void install(ClassLoader loader,RecorderDex d)throws Exception {
        String owner=d.unique("preferences",null).owner();
        Class<?> fragment=RecorderDex.type(loader,owner);
        preference=RecorderDex.type(loader,RecorderDex.PREF);
        list=d.field(loader,"list:"+owner,owner).getType();
        title=d.method(loader,"title",RecorderDex.PREF);summary=d.method(loader,"summary",RecorderDex.PREF);
        entries=d.method(loader,"entries",null);values=d.method(loader,"values",null);value=d.method(loader,"value",null);
        for(Method m:new Method[]{entries,values,value})if(!m.getDeclaringClass().isAssignableFrom(list))throw new NoSuchMethodException("Dropdown type");
        listen=d.method(loader,"listen:"+owner,RecorderDex.PREF);change=listen.getParameterTypes()[0];
        key=d.field(loader,"key",RecorderDex.PREF);
        add=d.method(loader,"add",RecorderDex.GROUP);
        Method getContext=d.method(loader,"context",RecorderDex.PREF);
        for(Method m:fragment.getMethods())if(m.getParameterCount()==0&&m.getReturnType().getName().equals("androidx.preference.PreferenceScreen")&&!m.isBridge()&&!Modifier.isStatic(m.getModifiers())){
            if(screen!=null)throw new NoSuchMethodException("Ambiguous preference screen");
            screen=m;
        }
        if(screen==null)throw new NoSuchMethodException("Preference screen");
        Method create=d.method(loader,"create",owner),destroy=d.method(loader,"destroy",owner),resume=d.method(loader,"resume",owner);
        Constructor<?> statusConstructor=Class.forName("miuix.preference.TextPreference",false,loader).getConstructor(Context.class,AttributeSet.class);
        Constructor<?> categoryConstructor=Class.forName("miuix.preference.PreferenceCategory",false,loader).getConstructor(Context.class,AttributeSet.class);
        HookRuntime.add(create,new HookRuntime.Callback(){@Override protected void after(HookRuntime.Call call)throws Throwable {
            if(call.hasThrowable()||rows.containsKey(call.thisObject))return;
            Object root=screen.invoke(call.thisObject);
            Context context=(Context)getContext.invoke(root);
            RecorderCommunication.ping();
            Object group=categoryConstructor.newInstance(context,null);key.set(group,"mi_hdr_recorder_group");title.invoke(group,Lang.pick("录屏增强","Recording enhancements"));add.invoke(root,group);
            Object renderer=newList(context,"backend",Lang.pick("录屏模式","Recording mode"),new String[]{"OpenGL ES",Lang.pick("Vulkan（实验）","Vulkan (experimental)")},new String[]{"gles","vulkan"});
            bind(loader,context,renderer,"backend");add.invoke(group,renderer);
            String[] labels={Lang.pick("开启","On"),Lang.pick("关闭","Off")},keys={"on","off"};
            Object sync=newList(context,"audio_sync",Lang.pick("音画同步","Audio sync"),new String[]{Lang.pick("普通","Standard"),Lang.pick("自定义模式","Custom sync"),Lang.pick("全自动同步","Automatic"),Lang.pick("关闭","Off")},new String[]{"on","advanced","automatic","off"});
            bind(loader,context,sync,"audio_sync");add.invoke(group,sync);
            Object stereoMic=null;
            if(MicStereo.available(context)){
                stereoMic=newList(context,"stereo_mic",Lang.pick("麦克风录制（立体声）","Stereo microphone"),labels,keys);
                bind(loader,context,stereoMic,"stereo_mic");add.invoke(group,stereoMic);
            }
            String[] levels=new String[PcmGain.MAX-PcmGain.MIN+1],codes=new String[levels.length];
            for(int i=0;i<levels.length;i++){
                int db=PcmGain.MIN+i;levels[i]=PcmGain.label(db);codes[i]=Integer.toString(db);
            }
            Object gain=newList(context,PcmGain.KEY,Lang.pick("录屏增益","Recording gain"),levels,codes);
            bind(loader,context,gain,PcmGain.KEY);add.invoke(group,gain);
            Object fixed=newList(context,"fixed_fps",Lang.pick("固定帧率","Fixed frame rate"),labels,keys);
            bind(loader,context,fixed,"fixed_fps");add.invoke(group,fixed);
            Object efficient=newList(context,"efficient_video",Lang.pick("降低 CPU 占用","Reduce CPU usage"),labels,keys);
            bind(loader,context,efficient,"efficient_video");add.invoke(group,efficient);
            Object system=newList(context,"system",Lang.pick("系统合成方式","System renderer"),new String[]{Lang.pick("系统默认","System default"),"OpenGL ES","Vulkan"},new String[]{"default","gles","vulkan"});
            bind(loader,context,system,"system");add.invoke(group,system);
            Object status=statusConstructor.newInstance(context,null);key.set(status,"mi_hdr_recorder_status");title.invoke(status,Lang.pick("运行状态","Status"));add.invoke(group,status);
            Object special=categoryConstructor.newInstance(context,null);key.set(special,"mi_hdr_recorder_special");title.invoke(special,Lang.pick("Vulkan 设置","Vulkan settings"));add.invoke(root,special);
            Object wait=newList(context,"timeout_ms",Lang.pick("最长等待时间","Frame timeout"),new String[]{Lang.pick("0.5 秒","0.5 seconds"),Lang.pick("1 秒","1 second"),Lang.pick("2 秒（默认）","2 seconds (default)"),Lang.pick("5 秒","5 seconds"),Lang.pick("10 秒","10 seconds")},new String[]{"500","1000","2000","5000","10000"});
            bind(loader,context,wait,"timeout_ms");add.invoke(special,wait);
            Object policy=newList(context,"timeout_fatal",Lang.pick("画面等待超时","Frame timeout action"),new String[]{Lang.pick("跳过超时帧，继续录屏（默认）","Skip late frames (default)"),Lang.pick("停止录屏","Stop recording")},new String[]{"continue","stop"});
            bind(loader,context,policy,"timeout_fatal");add.invoke(special,policy);
            rows.put(call.thisObject,new Rows(status,renderer,system,wait,policy,sync,efficient,fixed,gain,stereoMic));refresh();
        }});
        HookRuntime.add(destroy,new HookRuntime.Callback(){@Override protected void after(HookRuntime.Call call){rows.remove(call.thisObject);}});
        HookRuntime.add(resume,new HookRuntime.Callback(){@Override protected void after(HookRuntime.Call call){refresh();RecorderCommunication.ping();}});
    }
    private static void bind(ClassLoader loader,Context context,Object row,String option)throws Exception {
        listen.invoke(row,Proxy.newProxyInstance(loader,new Class[]{change},(proxy,method,args)->{
            if(method.getDeclaringClass()==Object.class)return objectMethod(proxy,method,args);
            try {
                Bundle state=RecorderCommunication.current();
                if(RecorderOptions.recording(RecorderHook.phase)||state.getBoolean("recording"))throw new IllegalStateException(Lang.pick("请先结束录屏，再修改设置","Stop recording before changing settings."));
                String mode=String.valueOf(args[1]);
                if(option.equals("system")) {
                    if(state.getBoolean("system_saving")||!state.getBoolean("root_fresh")||!"ready".equals(state.getString("root_stage")))throw new IllegalStateException(Lang.pick("请等待底层模块完成连接","Wait for the system module to connect."));
                    RecorderCommunication.selectSystem(mode);return false;
                }
                if(!RecorderHook.compatible)throw new IllegalStateException(Lang.pick("当前小米录屏版本暂未适配","This version of Xiaomi Screen Recorder is not supported yet."));
                Bundle request=new Bundle();
                switch(option){
                    case "audio_sync"->{request.putBoolean("audio_sync",!mode.equals("off"));request.putBoolean("auto_sync",mode.equals("automatic"));request.putBoolean("advanced_sync",mode.equals("advanced"));}
                    case "efficient_video","fixed_fps","stereo_mic"->request.putBoolean(option,mode.equals("on"));
                    case PcmGain.KEY,"timeout_ms"->request.putInt(option,Integer.parseInt(mode));
                    case "timeout_fatal"->request.putBoolean(option,mode.equals("stop"));
                    default->request.putString(option,mode);
                }
                RecorderCommunication.save(context,request);refresh();return true;
            }catch(Throwable e){RecorderHook.notifyError(Lang.pick("设置未保存：","Settings not saved: ")+e.getMessage());return false;}
        }));
    }
    private static Object newList(Context context,String id,String text,String[] labels,String[] codes)throws Exception {
        Object row=list.getConstructor(Context.class,AttributeSet.class).newInstance(context,null);
        key.set(row,"mi_hdr_recorder_"+id);title.invoke(row,text);entries.invoke(row,(Object)labels);values.invoke(row,(Object)codes);return row;
    }
    static void refresh() {
        Bundle s=RecorderCommunication.current();
        synchronized(rows){for(Rows r:rows.values())try {
            value.invoke(r.renderer,s.getString("backend","gles"));
            summary.invoke(r.renderer,RecorderOptions.label(s.getString("backend","gles"))+Lang.pick("，下次录屏时生效",". Applies to the next recording."));
            boolean advanced=s.getBoolean("advanced_sync"),automatic=s.getBoolean("auto_sync");
            value.invoke(r.sync,s.getBoolean("audio_sync",true)?(advanced?"advanced":automatic?"automatic":"on"):"off");
            summary.invoke(r.sync,s.getBoolean("audio_sync",true)?(advanced?Lang.pick("自定义模式，使用已保存的校准值","Custom · Uses saved calibration"):automatic?Lang.pick("全自动同步，内录或单独麦克风自动对齐","Automatic · Device audio or microphone"):Lang.pick("普通模式，支持系统声音或单独麦克风","Standard · Device audio or microphone")):Lang.pick("关闭","Off"));
            if(r.stereoMic!=null){
                boolean on=s.getBoolean("stereo_mic");
                value.invoke(r.stereoMic,on?"on":"off");
                summary.invoke(r.stereoMic,on?Lang.pick("仅单独录制麦克风时尝试左右双声道，不支持时回退","Try stereo for microphone-only recordings"):Lang.pick("关闭，沿用系统麦克风设置","Off · Use system microphone settings"));
            }
            int gain=s.getInt(PcmGain.KEY,0);
            value.invoke(r.gain,Integer.toString(gain));
            summary.invoke(r.gain,PcmGain.label(gain)+(gain>0?Lang.pick("，增益过高可能失真",". High gain may distort sound"):Lang.pick("，仅影响录制文件",". Affects recordings only")));
            value.invoke(r.fixed,s.getBoolean("fixed_fps",true)?"on":"off");
            summary.invoke(r.fixed,s.getBoolean("fixed_fps",true)?Lang.pick("持续按设定帧率编码，静止或缺帧时重复上一帧","Repeat frames to maintain the selected rate"):Lang.pick("跟随画面更新","Follow display updates"));
            value.invoke(r.efficient,s.getBoolean("efficient_video",true)?"on":"off");
            summary.invoke(r.efficient,s.getBoolean("efficient_video",true)?Lang.pick("已开启，等待下一帧时减少 CPU 唤醒次数","On · Wake the CPU less often"):Lang.pick("关闭","Off"));
            value.invoke(r.system,s.getString("selected","default"));
            summary.invoke(r.system,s.getBoolean("system_saving")?Lang.pick("正在保存…","Saving…"):RecorderOptions.label(s.getString("selected","default"))+Lang.pick("，重启手机后生效",". Restart to apply"));
            value.invoke(r.inputWait,Integer.toString(s.getInt("timeout_ms",2000)));
            summary.invoke(r.inputWait,RecorderOptions.waitLabel(s.getInt("timeout_ms",2000))+Lang.pick("，下次录屏时生效",". Applies to the next recording."));
            value.invoke(r.policy,s.getBoolean("timeout_fatal")?"stop":"continue");
            summary.invoke(r.policy,s.getBoolean("timeout_fatal")?Lang.pick("超时后结束录屏","Stop on timeout"):Lang.pick("跳过超时帧，继续录屏","Skip late frames and continue"));
            summary.invoke(r.status,RecorderCommunication.summary());
        }catch(Throwable e){HookRuntime.log("Recorder preference status: "+e);}}
    }
    private static Object objectMethod(Object proxy,Method method,Object[] args) {
        return switch(method.getName()){case "hashCode"->System.identityHashCode(proxy);case "equals"->proxy==args[0];default->"MiHdrRecorderPreferenceListener";};
    }
}
