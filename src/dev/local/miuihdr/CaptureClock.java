package dev.local.miuihdr;

import java.util.Arrays;

/** A single audio recording, in elapsed-realtime microseconds and PCM frames.
 * The playback tap and the read cursor are different positions. Measure both
 * before choosing frame zero, then follow sample counts, not encoder latency. */
final class CaptureClock {
    static final int AAC=1024;
    private final int rate,buffer;
    private final boolean microphone;
    private final long[] origins=new long[7],heads=new long[7],arrivals=new long[7],work=new long[7];
    private int count,write,persistent;
    private long lastStamp,firstRead=Long.MAX_VALUE,base,arrival,origin,progress,step;
    long audioOriginUs;
    private long teeUs=-1;
    AutoPhase phase;
    void automatic(long teeDelayUs){
        if(start>=0)return;
        calibration=Integer.MIN_VALUE;
        teeUs=!microphone&&teeDelayUs>=0&&teeDelayUs<=500000?teeDelayUs:-1;
        if(phase==null)phase=new AutoPhase(rate);
    }
    boolean stableStart(){
        if(count<5)return false;
        long median=median(origins);
        int good=0;
        for(int i=0;i<count;i++)if(Math.abs(origins[i]-median)<=2000)good++;
        return good>=5;
    }
    long start=-1,correction,transport,leadingSilence;
    int rejected,losses;
    boolean timestamped;
    private int calibration=Integer.MIN_VALUE;
    int applied;
    boolean calibrated;
    void fixed(int us){
        if(start>=0||phase!=null)return;
        calibration=us>=-SyncFit.LIMIT&&us<=SyncFit.LIMIT?us:Integer.MIN_VALUE;
    }
    boolean observeRead(int reads){
        return reads<16||reads%(phase!=null?2:4)==0;
    }
    CaptureClock(int rate,int buffer) {this(rate,buffer,false);}
    CaptureClock(int rate,int buffer,boolean microphone) {
        this.microphone=microphone;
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
        origins[write]=estimate;heads[write]=Math.max(0,Math.min(Math.min(buffer,2*AAC),position-read));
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
        if(phase!=null){
            phase.observe(delta,read);
            return;
        }
        // Limit discontinuities relative to the last tracked clock. Total
        // oscillator error can exceed 80 ms in an otherwise healthy recording.
        if(Math.abs(delta-origin)<80000)origin=delta;
        long missing=wallDelta-origin-step;
        // A delayed encoder can leave a large backlog in the capture ring.
        // Do not turn it into a permanent timestamp jump while the reader
        // can still catch up. Require the recent read times to settle.
        long oldest=Long.MAX_VALUE,newest=Long.MIN_VALUE;
        for(int i=0;i<count;i++){oldest=Math.min(oldest,arrivals[i]);newest=Math.max(newest,arrivals[i]);}
        boolean stable=newest-oldest<micros(AAC);
        if(missing>Math.max(35000,micros(AAC)*3/2)&&stable){
            if(++persistent>=5){
                step+=Math.min(missing,2_000_000L);losses++;persistent=0;
            }
        }else persistent=0;
    }
    boolean anchor(long videoUs,boolean force) {
        if(start>=0)return true;
        if(videoUs<=0||firstRead==Long.MAX_VALUE||(!force&&count<3))return false;
        if(phase!=null&&!force&&!stableStart())return false;
        timestamped=count>=3;
        base=timestamped?median(origins):firstRead;
        arrival=timestamped?median(arrivals):firstRead;
        // The remote mix is a queued playback tap. Its head leads the PCM
        // returned to the app. Limit the estimate to the actual ring size.
        // A microphone timestamp already identifies the captured PCM frame.
        // Playback tap queue lead must never be added to the microphone.
        transport=timestamped&&!microphone?micros(median(heads)):0;
        // A successful track route replaces the older queue lead estimate.
        // The capture timestamp already identifies the frame independent of
        // the current read cursor. Never sum both estimates or a saved offset.
        if(timestamped&&phase!=null&&teeUs>=0)transport=teeUs;
        // Calibrate the PCM read boundary, never the PTS of a finished file.
        // Apply a measured residual only with a stable hardware clock.
        audioOriginUs=base-transport;
        long raw=videoUs-base+transport;
        // The calibrated residual is additional to the complete normal
        // anchor. Queue depth has already been included in raw, exactly once.
        long boundary=microphone||phase!=null?raw:Math.max(0,raw);
        if(phase==null&&timestamped&&calibration!=Integer.MIN_VALUE){
            applied=calibration;
            calibrated=true;
            boundary+=applied;
        }
        // Late capture or a requested delay may need a partial AAC unit of silence.
        if(boundary<0)leadingSilence=frames(-boundary);
        start=frames(Math.max(0,boundary));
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
        if(frame==0)return 0;
        long change=origin+step-correction;
        correction+=change>35000?change:Math.max(-150L,Math.min(150L,change));
        return micros(frame)+correction;
    }
}
