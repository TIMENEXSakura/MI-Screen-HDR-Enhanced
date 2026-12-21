package dev.local.miuihdr;

/** Device-only read probe. No AudioTrack, AudioRecord or playback request. */
public final class TeePatchProbe {
    public static void main(String[] args)throws Exception{
        TeePatch.Snapshot snapshot=TeePatch.snapshot(null,null);
        for(TeePatchMath.Output out:snapshot.outputs())System.out.println("mixer "+out);
        for(TeePatchMath.Output sink:snapshot.sinks())System.out.println("loopback "+sink);
        System.out.println("streamLatencyMs="+snapshot.streamLatencyMs()+" sourceHint="+snapshot.source());
        if(snapshot.outputs().stream().noneMatch(TeePatchMath.Output::usable))
            throw new IllegalStateException("No active mixer exposed");
        System.out.println("PASS audio output route inspection; loopbackCount="+snapshot.sinks().size());
    }
}
