package android.os;

// Execute posted tasks immediately so the entry can run without Android.
public final class Handler {
    public Handler(Looper ignored) {}
    public boolean post(Runnable task) { task.run(); return true; }
}
