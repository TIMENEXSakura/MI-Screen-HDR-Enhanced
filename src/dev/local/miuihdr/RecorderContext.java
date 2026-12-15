package dev.local.miuihdr;
import android.content.Context;
import java.lang.reflect.*;

/** Xiaomi has renamed the static getter across releases. Only accept
 * an unambiguous zero-argument getter or a single instance context. */
final class RecorderContext {
    static Context current(Class<?> app) throws ReflectiveOperationException {
        Method found=null;
        for(Method m:app.getDeclaredMethods()){
            if(!Modifier.isStatic(m.getModifiers())||m.isSynthetic()||m.getParameterCount()!=0||m.getReturnType()!=Context.class)continue;
            if(found!=null)return null;
            found=m;
        }
        if(found==null)return null;
        found.setAccessible(true);
        return validate((Context)found.invoke(null));
    }
    static Context owner(Object recorder) throws ReflectiveOperationException {
        Field found=null;
        for(Field f:recorder.getClass().getDeclaredFields()){
            if(Modifier.isStatic(f.getModifiers())||f.getType()!=Context.class)continue;
            if(found!=null)return null;
            found=f;
        }
        if(found==null)return null;
        found.setAccessible(true);
        return validate((Context)found.get(recorder));
    }
    static Context validate(Context context) {
        Context app=context==null?null:context.getApplicationContext();
        return app!=null&&"com.miui.screenrecorder".equals(app.getPackageName())?app:null;
    }
}
