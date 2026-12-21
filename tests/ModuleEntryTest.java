package dev.local.miuihdr;

import android.content.*;
import android.content.pm.ApplicationInfo;
import android.net.Uri;
import android.os.Bundle;
import io.github.libxposed.api.XposedModule.*;
import java.util.concurrent.*;

class HookRuntime {
    static void initialize(ModuleEntry entry) {}
    static void log(String message) {}
    static int count() { return 0; }
}
class HookObjects {
    static Context app;
    static Context currentApplication() { return app; }
}
class MiuiHook {
    static void install(ClassLoader cl, String process, ApplicationInfo info) {
        ModuleEntryTest.installs.add(ModuleCatalog.HDR);
    }
}
class RecorderHook {
    static void install(ClassLoader cl, String process, ApplicationInfo info) {
        ModuleEntryTest.installs.add(ModuleCatalog.AUDIO);
    }
}

/** Run the real package entry against fake manager replies. No device hooks. */
public class ModuleEntryTest {
    static final BlockingQueue<String> installs = new LinkedBlockingQueue<>();
    private static final String SCREENSHOT = "com.miui.screenshot", RECORDER = "com.miui.screenrecorder";

    static void run(String pkg, String response) throws Exception {
        String expected = pkg.equals(RECORDER) ? ModuleCatalog.AUDIO : ModuleCatalog.HDR;
        HookObjects.app = new Context() {
            public String getPackageName() { return pkg; }
            public SharedPreferences getSharedPreferences(String name, int mode) { throw new AssertionError(); }
            public ContentResolver getContentResolver() {
                return new ContentResolver() {
                    public Bundle call(Uri uri, String method, String id, Bundle args) {
                        if (!"module_active".equals(method) || !expected.equals(id)) throw new AssertionError(id);
                        if (response.equals("error")) throw new SecurityException();
                        if (response.equals("missing")) return null;
                        Bundle reply = new Bundle();
                        if (!response.equals("empty")) reply.putBoolean("active", response.equals("active"));
                        return reply;
                    }
                };
            }
        };
        ModuleEntry entry = new ModuleEntry();
        entry.onModuleLoaded(new ModuleLoadedParam(pkg + ":test", false));
        entry.onPackageReady(new PackageReadyParam(pkg, null, null));
        if (response.equals("active")) {
            if (!expected.equals(installs.poll(3, TimeUnit.SECONDS))) throw new AssertionError(pkg);
        } else if (!entry.detached.await(3, TimeUnit.SECONDS) || !installs.isEmpty()) {
            throw new AssertionError(pkg + " " + response);
        }
    }

    public static void main(String[] args) throws Exception {
        for (String pkg : new String[]{SCREENSHOT, RECORDER}) {
            for (String state : new String[]{"inactive","error","empty","missing","active"}) run(pkg, state);
        }
        System.out.println("PASS both package entries skip inactive, missing and failed replies; only verified hosts run");
    }
}
