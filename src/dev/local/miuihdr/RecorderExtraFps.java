package dev.local.miuihdr;

import android.content.Context;
import android.hardware.display.DisplayManager;
import android.view.Display;
import java.lang.reflect.Method;
import java.lang.reflect.Modifier;
import java.util.ArrayList;

/** Xiaomi 4.16.3.4.1 builds the FPS dropdown immediately before validating the saved value. */
final class RecorderExtraFps {
    private static final String PACKAGE="com.miui.screenrecorder";
    private static final long VERSION=41603041L;
    record Range(int max,int min){}
    record Options(String[] labels,String[] values){}

    static void install(ClassLoader loader,RecorderDex dex)throws Exception {
        String owner=dex.unique("preferences",null).owner();
        if(!"Ll0/o;".equals(owner))return;
        Class<?> frame=Class.forName(PACKAGE+".view.FramesListPreference",false,loader);
        Method populate=RecorderDex.type(loader,owner).getDeclaredMethod("q3");
        Method context=dex.method(loader,"context",RecorderDex.PREF);
        Method entries=dex.method(loader,"entries",null),values=dex.method(loader,"values",null);
        Class<?> dropdown=values.getDeclaringClass();
        Method labels=dropdown.getDeclaredMethod("c1");
        Class<?> config=Class.forName("c0.c",false,loader);
        Method range=config.getDeclaredMethod("y",int.class,int.class);
        if(!Modifier.isStatic(range.getModifiers())||range.getReturnType()!=void.class||
                populate.getReturnType()!=void.class||!dropdown.isAssignableFrom(frame)||
                entries.getDeclaringClass()!=dropdown||!entries.getName().equals("i1")||
                !values.getName().equals("k1")||labels.getReturnType()!=CharSequence[].class)return;
        labels.setAccessible(true);
        if(!HookRuntime.deoptimize(populate))return;
        // Config.y(max,min) filters the stock list. Its upper bound may be above
        // the last stock option. Without this observation stay inside the list.
        class Limits extends HookRuntime.Callback {
            volatile Range current;
            @Override protected void after(HookRuntime.Call c){
                current=c.hasThrowable()?null:new Range((int)c.args[0],(int)c.args[1]);
            }
        }
        Limits limits=new Limits();
        HookRuntime.add(range,limits);
        HookRuntime.add(values,new HookRuntime.Callback(){
            @Override protected void before(HookRuntime.Call c)throws Exception {
                if(c.thisObject==null||c.thisObject.getClass()!=frame)return;
                Context app=(Context)context.invoke(c.thisObject);
                if(!PACKAGE.equals(app.getPackageName())||
                        app.getPackageManager().getPackageInfo(PACKAGE,0).getLongVersionCode()!=VERSION)return;
                DisplayManager manager=app.getSystemService(DisplayManager.class);
                Display display=manager==null?null:manager.getDisplay(Display.DEFAULT_DISPLAY);
                if(display==null)return;
                float peak=0;
                for(Display.Mode mode:display.getSupportedModes())peak=Math.max(peak,mode.getRefreshRate());
                CharSequence[] old=(CharSequence[])labels.invoke(c.thisObject);
                Options next=merge(old,(CharSequence[])c.args[0],peak,limits.current);
                if(next==null)return;
                try{entries.invoke(c.thisObject,(Object)next.labels());}
                catch(Exception failure){entries.invoke(c.thisObject,(Object)old);throw failure;}
                c.setObjectExtra("oldLabels",old);
                c.args[0]=next.values();
            }
            @Override protected void after(HookRuntime.Call c)throws Exception {
                Object old=c.getObjectExtra("oldLabels");
                if(c.hasThrowable()&&old!=null)entries.invoke(c.thisObject,old);
            }
        });
    }

    /** Keep Xiaomi's exact unit, digits, order and existing options. Return null for no change. */
    static Options merge(CharSequence[] labels,CharSequence[] values,float peak,Range limits){
        if(labels==null||values==null||labels.length!=values.length||values.length<2||
                !Float.isFinite(peak)||peak<71.5f)return null;
        ArrayList<Integer> rates=new ArrayList<>();
        String unit=null;
        int zero=0,direction=0;
        for(int i=0;i<values.length;i++){
            if(values[i]==null||labels[i]==null)return null;
            String code=values[i].toString(),label=labels[i].toString();
            int rate;
            try{rate=Integer.parseInt(code);}catch(NumberFormatException invalid){return null;}
            if(rate<1||!Integer.toString(rate).equals(code)||label.length()<code.length())return null;
            if(i==0){
                zero=label.charAt(0)-(code.charAt(0)-'0');
                unit=label.substring(code.length());
            }
            if(!Character.isDigit(zero)||Character.digit(zero,10)!=0||
                    !label.equals(format(code,zero,unit)))return null;
            if(i>0){
                int order=Integer.compare(rate,rates.get(i-1));
                if(order==0||i>1&&order!=direction)return null;
                direction=order;
            }
            rates.add(rate);
        }
        int first=rates.get(0),last=rates.get(rates.size()-1);
        int min=Math.min(first,last),max=Math.max(first,last);
        if(limits!=null){
            if(limits.max()<max||limits.min()>min)return null;
            min=limits.min();max=limits.max();
        }
        for(int extra:new int[]{72,144}){
            if(extra<min||extra>max||extra>Math.round(peak)||rates.contains(extra))continue;
            int pos=0;
            while(pos<rates.size()&&Integer.compare(extra,rates.get(pos))==direction)pos++;
            rates.add(pos,extra);
        }
        if(rates.size()==values.length)return null;
        String[] names=new String[rates.size()],codes=new String[rates.size()];
        for(int i=0;i<rates.size();i++){
            codes[i]=Integer.toString(rates.get(i));
            names[i]=format(codes[i],zero,unit);
        }
        return new Options(names,codes);
    }

    private static String format(String code,int zero,String unit){
        StringBuilder out=new StringBuilder();
        for(int i=0;i<code.length();i++)out.append((char)(zero+code.charAt(i)-'0'));
        return out.append(unit).toString();
    }
}
