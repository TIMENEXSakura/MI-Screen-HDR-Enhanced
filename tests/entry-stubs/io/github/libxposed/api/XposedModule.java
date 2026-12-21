package io.github.libxposed.api;

import android.content.pm.ApplicationInfo;
import java.util.concurrent.CountDownLatch;

public abstract class XposedModule {
    public record ModuleLoadedParam(String getProcessName, boolean isSystemServer) {}
    public record PackageReadyParam(String getPackageName, ClassLoader getClassLoader, ApplicationInfo getApplicationInfo) {}
    public interface HotReloadingParam {}
    public final CountDownLatch detached = new CountDownLatch(1);
    public final void detach() { detached.countDown(); }
    public int getApiVersion() { return 102; }
    public String getFrameworkName() { return "test"; }
    public abstract void onModuleLoaded(ModuleLoadedParam param);
    public abstract void onPackageReady(PackageReadyParam param);
    public abstract boolean onHotReloading(HotReloadingParam param);
}
