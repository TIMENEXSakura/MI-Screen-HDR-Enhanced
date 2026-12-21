package dev.local.miuihdr;
import android.content.Context;
import android.net.Uri;
import android.os.*;
import io.github.libxposed.api.XposedModule;

/** Modern libxposed API 102 entry. This module never calls the legacy bridge. */
public final class ModuleEntry extends XposedModule {
 private String process;
 private boolean installed,eligible;
 @Override public void onModuleLoaded(ModuleLoadedParam param){
  process=param.getProcessName();
  eligible=!param.isSystemServer()&&(process.equals("com.miui.screenshot")||process.startsWith("com.miui.screenshot:")||process.equals("com.miui.screenrecorder")||process.startsWith("com.miui.screenrecorder:"));
  if(!eligible){detach();return;}
  HookRuntime.initialize(this);
  HookRuntime.log("Module API="+getApiVersion()+" target=102 framework="+getFrameworkName()+" process="+process);
 }
 @Override public void onPackageReady(PackageReadyParam param){
  if(!eligible||installed)return;
  String pkg=param.getPackageName();
  boolean audio="com.miui.screenrecorder".equals(pkg);
  if(!audio&&!"com.miui.screenshot".equals(pkg))return;
  if(!process.equals(pkg)&&!process.startsWith(pkg+":"))return;
  installed=true;
  ClassLoader loader=param.getClassLoader();
  android.content.pm.ApplicationInfo apk=param.getApplicationInfo();
  // Package-ready may precede Application creation. Wait for the main loop
  // without registering a single host hook, then query off the UI thread.
  Handler main=new Handler(Looper.getMainLooper());
  main.post(()->{
   Context app;
   try{app=HookObjects.currentApplication();}
   catch(RuntimeException unavailable){detach();return;}
   if(app==null){detach();return;}
   new Thread(()->{
    boolean active=false;
    try{
     Bundle result=app.getContentResolver().call(Uri.parse("content://dev.local.miuihdr.options"),
         "module_active",audio?ModuleCatalog.AUDIO:ModuleCatalog.HDR,null);
     active=result!=null&&result.getBoolean("active");
    }catch(Exception e){HookRuntime.log("Module check unavailable: "+e);}
    if(!active){
     HookRuntime.log("Skipping enhancements for "+pkg+": module inactive or unverified");
     main.post(this::detach);
     return;
    }
    main.post(()->{
     try{
      if(audio)RecorderHook.install(loader,process,apk);
      else MiuiHook.install(loader,process,apk);
      HookRuntime.log("Enhancements active for "+pkg+" hooks="+HookRuntime.count());
     }catch(Throwable t){HookRuntime.log("Enhancement setup failed: "+t);}
    });
   },"mi-capture-check").start();
  });
 }
 @Override public boolean onHotReloading(HotReloadingParam param){
  // Native callbacks and in-flight preview animations belong to this generation.
  // API 102 support does not imply it is safe to unload those while drawing.
  return false;
 }
}
