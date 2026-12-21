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
            Object group=categoryConstructor.newInstance(context,null);key.set(group,"mi_hdr_recorder_group");title.invoke(group,"录屏增强");add.invoke(root,group);
            Object renderer=newList(context,"backend","录屏模式",new String[]{"OpenGL ES","Vulkan（实验）"},new String[]{"gles","vulkan"});
            bind(loader,context,renderer,"backend");add.invoke(group,renderer);
            String[] labels={"开启","关闭"},keys={"on","off"};
            Object sync=newList(context,"audio_sync","音画同步",new String[]{"普通","自定义修改","全自动同步","关闭"},new String[]{"on","advanced","automatic","off"});
            bind(loader,context,sync,"audio_sync");add.invoke(group,sync);
            Object stereoMic=null;
            if(MicStereo.available(context)){
                stereoMic=newList(context,"stereo_mic","麦克风录制（立体声）",labels,keys);
                bind(loader,context,stereoMic,"stereo_mic");add.invoke(group,stereoMic);
            }
            String[] levels=new String[PcmGain.MAX-PcmGain.MIN+1],codes=new String[levels.length];
            for(int i=0;i<levels.length;i++){
                int db=PcmGain.MIN+i;levels[i]=PcmGain.label(db);codes[i]=Integer.toString(db);
            }
            Object gain=newList(context,PcmGain.KEY,"录屏增益",levels,codes);
            bind(loader,context,gain,PcmGain.KEY);add.invoke(group,gain);
            Object fixed=newList(context,"fixed_fps","固定帧率",labels,keys);
            bind(loader,context,fixed,"fixed_fps");add.invoke(group,fixed);
            Object efficient=newList(context,"efficient_video","降低 CPU 占用",labels,keys);
            bind(loader,context,efficient,"efficient_video");add.invoke(group,efficient);
            Object system=newList(context,"system","系统合成方式",new String[]{"系统默认","OpenGL ES","Vulkan"},new String[]{"default","gles","vulkan"});
            bind(loader,context,system,"system");add.invoke(group,system);
            Object status=statusConstructor.newInstance(context,null);key.set(status,"mi_hdr_recorder_status");title.invoke(status,"运行状态");add.invoke(group,status);
            Object special=categoryConstructor.newInstance(context,null);key.set(special,"mi_hdr_recorder_special");title.invoke(special,"Vulkan 设置");add.invoke(root,special);
            Object wait=newList(context,"timeout_ms","最长等待时间",new String[]{"0.5 秒","1 秒","2 秒（默认）","5 秒","10 秒"},new String[]{"500","1000","2000","5000","10000"});
            bind(loader,context,wait,"timeout_ms");add.invoke(special,wait);
            Object policy=newList(context,"timeout_fatal","画面等待超时",new String[]{"跳过超时帧，继续录屏（默认）","停止录屏"},new String[]{"continue","stop"});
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
                if(RecorderOptions.recording(RecorderHook.phase)||state.getBoolean("recording"))throw new IllegalStateException("请先结束录屏，再修改设置");
                String mode=String.valueOf(args[1]);
                if(option.equals("system")) {
                    if(state.getBoolean("system_saving")||!state.getBoolean("root_fresh")||!"ready".equals(state.getString("root_stage")))throw new IllegalStateException("请等待底层模块完成连接");
                    RecorderCommunication.selectSystem(mode);return false;
                }
                if(!RecorderHook.compatible)throw new IllegalStateException("当前小米录屏版本暂未适配");
                Bundle request=new Bundle();
                switch(option){
                    case "audio_sync"->{request.putBoolean("audio_sync",!mode.equals("off"));request.putBoolean("auto_sync",mode.equals("automatic"));request.putBoolean("advanced_sync",mode.equals("advanced"));}
                    case "efficient_video","fixed_fps","stereo_mic"->request.putBoolean(option,mode.equals("on"));
                    case PcmGain.KEY,"timeout_ms"->request.putInt(option,Integer.parseInt(mode));
                    case "timeout_fatal"->request.putBoolean(option,mode.equals("stop"));
                    default->request.putString(option,mode);
                }
                RecorderCommunication.save(context,request);refresh();return true;
            }catch(Throwable e){RecorderHook.notifyError("设置未保存："+e.getMessage());return false;}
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
            summary.invoke(r.renderer,RecorderOptions.label(s.getString("backend","gles"))+"，下次录屏时生效");
            boolean advanced=s.getBoolean("advanced_sync"),automatic=s.getBoolean("auto_sync");
            value.invoke(r.sync,s.getBoolean("audio_sync",true)?(advanced?"advanced":automatic?"automatic":"on"):"off");
            summary.invoke(r.sync,s.getBoolean("audio_sync",true)?(advanced?"自定义修改，使用已保存的校准值":automatic?"全自动同步，内录或单独麦克风自动对齐":"普通模式，支持系统声音或单独麦克风"):"关闭");
            if(r.stereoMic!=null){
                boolean on=s.getBoolean("stereo_mic");
                value.invoke(r.stereoMic,on?"on":"off");
                summary.invoke(r.stereoMic,on?"仅单独录制麦克风时尝试左右双声道，不支持时回退":"关闭，沿用系统麦克风设置");
            }
            int gain=s.getInt(PcmGain.KEY,0);
            value.invoke(r.gain,Integer.toString(gain));
            summary.invoke(r.gain,PcmGain.label(gain)+(gain>0?"，增益过高可能失真":"，仅影响录制文件"));
            value.invoke(r.fixed,s.getBoolean("fixed_fps",true)?"on":"off");
            summary.invoke(r.fixed,s.getBoolean("fixed_fps",true)?"持续按设定帧率编码，静止或缺帧时重复上一帧":"跟随画面更新");
            value.invoke(r.efficient,s.getBoolean("efficient_video",true)?"on":"off");
            summary.invoke(r.efficient,s.getBoolean("efficient_video",true)?"已开启，等待下一帧时减少 CPU 唤醒次数":"关闭");
            value.invoke(r.system,s.getString("selected","default"));
            summary.invoke(r.system,s.getBoolean("system_saving")?"正在保存…":RecorderOptions.label(s.getString("selected","default"))+"，重启手机后生效");
            value.invoke(r.inputWait,Integer.toString(s.getInt("timeout_ms",2000)));
            summary.invoke(r.inputWait,RecorderOptions.waitLabel(s.getInt("timeout_ms",2000))+"，下次录屏时生效");
            value.invoke(r.policy,s.getBoolean("timeout_fatal")?"stop":"continue");
            summary.invoke(r.policy,s.getBoolean("timeout_fatal")?"超时后结束录屏":"跳过超时帧，继续录屏");
            summary.invoke(r.status,RecorderCommunication.summary());
        }catch(Throwable e){HookRuntime.log("Recorder preference status: "+e);}}
    }
    private static Object objectMethod(Object proxy,Method method,Object[] args) {
        return switch(method.getName()){case "hashCode"->System.identityHashCode(proxy);case "equals"->proxy==args[0];default->"MiHdrRecorderPreferenceListener";};
    }
}
