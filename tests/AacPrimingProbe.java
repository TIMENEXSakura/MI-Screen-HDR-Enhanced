package dev.local.miuihdr;

import android.os.SystemClock;

/** Run on-device from the cloud-built dexprobe.jar, with no live audio I/O. */
public final class AacPrimingProbe {
    public static void main(String[] args)throws Exception{
        if(args.length==0){
            for(int rate:new int[]{48000,44100})for(int channels:new int[]{2,1})check(rate,channels);
        }else check(Integer.parseInt(args[0]),Integer.parseInt(args[1]));
    }
    private static void check(int rate,int channels)throws Exception{
        if(AacPriming.samples(rate,channels)!=-1)throw new AssertionError("Unmeasured entry");
        long started=SystemClock.elapsedRealtime();
        AacPriming.prepare(rate,channels);
        AacPriming.prepare(rate,channels);
        int measured;
        while((measured=AacPriming.samples(rate,channels))<0&&SystemClock.elapsedRealtime()-started<4500)
            Thread.sleep(10);
        if(measured<=0)throw new AssertionError("AAC probe failed: "+rate+"/"+channels);
        AacPriming.prepare(rate,channels);
        if(measured!=AacPriming.samples(rate,channels))throw new AssertionError("Cache miss");
        System.out.println("PASS AAC-LC "+rate+" Hz "+channels+"ch: "+measured+
            " frames, "+measured*1000000L/rate+" us, probe runtime "+(SystemClock.elapsedRealtime()-started)+" ms");
    }
}
