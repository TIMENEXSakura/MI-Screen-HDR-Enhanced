package dev.local.miuihdr;

/** A previously confirmed recorder configuration, with no invented defaults. */
final class RecorderSnapshot {
    final String backend;
    final int waitMs;
    final boolean timeoutFatal;
    final long revision;
    private RecorderSnapshot(String backend,int waitMs,boolean timeoutFatal,long revision) {
        this.backend=backend;this.waitMs=waitMs;this.timeoutFatal=timeoutFatal;this.revision=revision;
    }
    static RecorderSnapshot validate(String backend,int waitMs,boolean timeoutFatal,long revision) {
        if(!RecorderOptions.validBackend(backend)||!RecorderOptions.validWait(waitMs)||revision<0)return null;
        return new RecorderSnapshot(backend,waitMs,timeoutFatal,revision);
    }
}
