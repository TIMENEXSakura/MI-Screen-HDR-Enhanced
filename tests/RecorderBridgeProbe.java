package dev.local.miuihdr;

import android.os.Bundle;

/** Read-only device check. Uses the same su process, parser and status map as the manager. */
public final class RecorderBridgeProbe {
    public static void main(String[] args) throws Exception {
        RecorderModuleBridge.refresh();
        for (int retry = 0; retry < 190; retry++) {
            Thread.sleep(100);
            Bundle s = RecorderModuleBridge.snapshot();
            if (s.getBoolean("root_fresh")) {
                System.out.println("PASS bridge stage=" + s.getString("root_stage") +
                    " selected=" + s.getString("selected") + " actual=" + s.getString("actual") +
                    " message=" + s.getString("message"));
                return;
            }
            if (!s.getString("message","").isEmpty()) break;
        }
        System.err.println("FAIL bridge " + RecorderModuleBridge.snapshot().getString("message"));
        System.exit(1);
    }
}
