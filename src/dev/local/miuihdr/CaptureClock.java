package dev.local.miuihdr;

import java.util.Arrays;

/** A single audio recording, in elapsed-realtime microseconds and PCM frames.
 * The playback tap and the read cursor are different positions. Measure both
 * before choosing frame zero, then follow sample counts, not encoder latency. */
final class CaptureClock {
    static final int AAC=1024;
    private final int rate,buffer;
    private final long[] origins=new long[7],heads=new long[7],arrivals=new long[7],work=new long[7];
    private int count,write,persistent;
    private long lastStamp,firstRead=Long.MAX_VALUE,base,arrival,origin,progress,step;
    long start=-1,correction,transport;
    int rejected,losses;
    boolean timestamped;

    CaptureClock(int rate,int buffer) {
        if(rate<8000||rate>192000||buffer<=0)throw new IllegalArgumentException();
        this.rate=rate;this.buffer=buffer;
    }
    long micros(long frames){return frames*1_000_000L/rate;}
    long frames(long us){return (us*rate+500_000L)/1_000_000L;}
    long progress(){return progress;}
    int samples(){return count;}
    private long median(long[] values) {
        System.arraycopy(values,0,work,0,count);Arrays.sort(work,0,count);
        return work[count/2];
    }
    void observe(long read,long now,long position,long time) {
        long wall=now-micros(read);
        if(start<0)firstRead=Math.min(firstRead,wall);
        boolean valid=position>0&&time>lastStamp&&time<=now+3000&&now-time<250000&&
                position>=read-buffer&&position<read+rate*3L;
        if(!valid){rejected++;return;}
        lastStamp=time;progress=time;
        // Exclude the startup extrapolation (one partially filled mix period).
        if(read<AAC*2)return;
        long estimate=time-micros(position);
        origins[write]=estimate;heads[write]=Math.max(0,Math.min(buffer,position-read));
        arrivals[write]=wall;
        write=(write+1)%origins.length;
        count=Math.min(count+1,origins.length);
        if(start<0||count<5)return;
        // The timestamp origin follows clock drift. A late callback or an AAC
        // stall alone must not add a gap to later packets. Require a sustained
        // change after the record buffer has had time to drain.
        long actual=median(origins),delta=actual-base;
        long wallDelta=median(arrivals)-arrival;
        if(!timestamped){
            base=actual;arrival=median(arrivals);timestamped=true;return;
        }
        if(Math.abs(delta)<80000)origin=delta;
        long missing=wallDelta-origin-step;
        if(missing>Math.max(35000,micros(AAC)*3/2)){
            if(++persistent>=5){
                step+=Math.min(missing,2_000_000L);losses++;persistent=0;
            }
        }else persistent=0;
    }
    boolean anchor(long videoUs,boolean force) {
        if(start>=0)return true;
        if(videoUs<=0||firstRead==Long.MAX_VALUE||(!force&&count<3))return false;
        timestamped=count>=3;
        base=timestamped?median(origins):firstRead;
        arrival=timestamped?median(arrivals):firstRead;
        // The remote mix is a queued playback tap. Its head leads the PCM
        // returned to the app. Limit the estimate to the actual ring size.
        transport=timestamped?micros(median(heads)):0;
        start=frames(Math.max(0,videoUs-base+transport));
        return true;
    }
    long limit(long videoEndUs,long adjustment,long delivered){
        // Round once, directly to access units. Rounding to a PCM frame
        // first can put the final packet on the wrong side of the midpoint.
        long durationUs=Math.max(0,videoEndUs-adjustment);
        long units=(durationUs*rate+AAC*500_000L)/(AAC*1_000_000L);
        return Math.max(delivered,units*AAC);
    }
    long nextPacket(long frame) {
        // At most 0.15 ms per packet for oscillator drift. The only discrete
        // correction allowed is a confirmed discontinuity of the capture clock.
        long change=origin+step-correction;
        correction+=change>35000?change:Math.max(-150L,Math.min(150L,change));
        return micros(frame)+correction;
    }
}
