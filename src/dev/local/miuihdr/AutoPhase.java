package dev.local.miuihdr;

/** Sample-domain recovery for a sustained audio clock discontinuity. Read
 * backlog alone cannot trigger it. All thresholds are detection limits, not
 * synchronization offsets. */
final class AutoPhase {
    private final int rate;
    private int votes;
    private long candidate,corrected,lastFrame;
    private int pending,waited;
    int events;
    AutoPhase(int sampleRate){rate=sampleRate;}
    static long pts(long frame,int rate){
        return (frame*1000000L+rate/2)/rate;
    }
    void observe(long shiftUs,long frame){
        if(frame<=lastFrame||pending!=0)return;
        lastFrame=frame;
        long delta=shiftUs-corrected;
        if(Math.abs(delta)<10000||Math.abs(delta)>300000){votes=0;return;}
        if(votes==0||Math.abs(delta-candidate)>2000){candidate=delta;votes=1;return;}
        candidate+=(delta-candidate)/++votes;
        if(votes<5)return;
        pending=(int)Math.round(candidate*rate/1000000.0);
        votes=waited=0;
    }
    // Prefer a quiet boundary. If sound continues, use a short ramp when
    // inserting or removing audio. Negative shifts need enough queued data.
    boolean align(PcmFifo queue,int channels){
        if(pending==0)return true;
        int frameBytes=2*channels;
        int fade=rate/500;
        if(queue.size()/frameBytes<Math.max(0,-pending)+2*fade)return false;
        if(pending>0&&queue.space()<pending*frameBytes)return true;
        if(waited++<6&&!queue.quiet(channels,fade))return true;
        queue.splice(pending,channels,fade);
        corrected+=Math.round(pending*1000000.0/rate);
        pending=0;events++;
        return true;
    }
}
