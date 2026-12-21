package dev.local.miuihdr;

import java.nio.ByteBuffer;
import java.nio.ByteOrder;

public final class AutoSyncTest {
    static final int RATE=48000, FADE=96;
    static final long ORIGIN=631991480409L, VIDEO=631991620673L, TEE=60666L;
    static void check(boolean yes,String what){if(!yes)throw new AssertionError(what);}
    static void observe(CaptureClock c,int i,long skew,long backlog){
        long read=2048L+i*1024L,position=read+960;
        long stamp=ORIGIN+position*1000000/RATE+skew;
        c.observe(read,stamp+1000+backlog,position,stamp);
    }
    static CaptureClock ready(long tee){
        CaptureClock c=new CaptureClock(RATE,3072);
        c.fixed(125561); // A stored residual must not leak into automatic mode.
        c.automatic(tee);
        for(int i=0;i<5;i++)observe(c,i,0,0);
        return c;
    }
    static void anchors(){
        CaptureClock c=ready(TEE);
        check(c.stableStart()&&c.anchor(VIDEO,false),"stable anchor");
        check(c.transport==TEE&&c.audioOriginUs==ORIGIN-TEE,"tee replaces 960-frame read lead");
        check(c.start==9645&&c.leadingSilence==0,"round 200930 us to 9645 frames");
        check(c.applied==0&&!c.calibrated,"no duplicate calibration");
        c.automatic(1000);c.fixed(10000);
        check(c.anchor(VIDEO+50000,true)&&c.start==9645&&c.transport==TEE,"lock once");
        c=ready(TEE);
        check(c.anchor(ORIGIN-TEE-10000,false)&&c.start==0&&c.leadingSilence==480,"late audio");
        c=ready(0);
        check(c.anchor(ORIGIN,false)&&c.transport==0&&c.start==0,"measured zero");
        for(long bad:new long[]{-1,500001}){
            c=ready(bad);
            check(c.anchor(ORIGIN,false)&&c.transport==20000&&c.start==960,"unavailable route fallback");
        }
        c=new CaptureClock(RATE,3072,true);c.automatic(TEE);
        for(int i=0;i<5;i++)observe(c,i,0,0);
        check(c.phase!=null&&c.anchor(ORIGIN,false)&&c.transport==0&&c.start==0,"no mic loopback");
        c=new CaptureClock(RATE,3072);c.automatic(TEE);
        check(!c.anchor(VIDEO,true),"no reads");
        c.observe(480,ORIGIN+10000,0,0);
        check(!c.anchor(VIDEO,false)&&c.anchor(VIDEO,true)&&!c.timestamped&&c.transport==0,
                "no timestamp means no invented transport");
        c=new CaptureClock(RATE,3072);c.automatic(TEE);
        for(int i=0;i<6;i++)observe(c,i,i<2?10000:0,0);
        check(!c.stableStart()&&!c.anchor(VIDEO,false),"four inliers insufficient");
        observe(c,6,0,0);
        check(c.stableStart()&&c.anchor(VIDEO,false)&&c.start==9645,"ignore two unstable startup timestamps");
    }
    static PcmFifo samples(int frames,int channels,int room,boolean silent){
        int stride=channels*2;
        PcmFifo q=new PcmFifo((frames+room)*stride);
        // Place the front just before the circular boundary.
        int advance=(frames+room-7)*stride;
        q.append(new byte[advance],advance);q.discard(advance);
        ByteBuffer data=ByteBuffer.allocate(frames*stride).order(ByteOrder.LITTLE_ENDIAN);
        for(int i=0;i<frames;i++)for(int j=0;j<channels;j++)
            data.putShort((short)(silent?0:(j==0?1:-1)*(1000+i)));
        q.append(data.array(),data.capacity());return q;
    }
    static void splice(int channels,int delta){
        int count=1500, stride=channels*2;
        PcmFifo q=samples(count,channels,512,false);
        check(!q.quiet(channels,FADE),"loud prefix");
        q.splice(delta,channels,FADE);
        check(q.size()==(count+delta)*stride,"frame accounting");
        ByteBuffer out=ByteBuffer.allocate(q.size()).order(ByteOrder.LITTLE_ENDIAN);
        q.copy(out,q.size());out.flip();
        int after=FADE+Math.max(0,delta);
        for(int i=0;i<count+delta;i++)for(int j=0;j<channels;j++){
            int value=1000+i-delta;
            if(i<FADE)value=(1000+i)*(FADE-1-i)/FADE;
            else if(i<after)value=0;
            else if(i<after+FADE)value=value*(i-after)/FADE;
            check(out.getShort()==(j==0?value:-value),"interleaved splice and ramp");
        }
    }
    static void recovery(){
        CaptureClock c=ready(TEE);check(c.anchor(VIDEO,false),"start");
        PcmFifo q=samples(2400,2,2048,true);
        for(int i=5;i<120;i++){
            observe(c,i,i%2==0?200:-200,i%3==0?60000:0);
            check(c.phase.align(q,2),"scheduler jitter");
        }
        check(c.phase.events==0&&q.size()==9600,"no splice on a late read");
        for(int i=120;i<150;i++){observe(c,i,20000,0);c.phase.align(q,2);}
        check(c.phase.events==1&&q.size()==4*(2400+960),"sustained positive step filled once");
        for(int i=150;i<180;i++){observe(c,i,0,0);c.phase.align(q,2);}
        check(c.phase.events==2&&q.size()==9600,"return to origin removes 960 frames once");
        AutoPhase p=new AutoPhase(RATE);
        for(int i=1;i<=20;i++){p.observe(300001,i);p.align(q,2);}
        for(int i=21;i<=24;i++)p.observe(10000,i);
        for(int i=0;i<10;i++)p.observe(10000,24);
        check(p.align(q,2)&&p.events==0,"out of range and duplicate reads");
        p.observe(10000,25);
        PcmFifo loud=samples(1300,2,500,false);
        for(int i=0;i<6;i++)check(p.align(loud,2)&&p.events==0,"prefer a quiet boundary");
        check(p.align(loud,2)&&p.events==1&&loud.size()==4*1780,"eventual ramp");
        p=new AutoPhase(RATE);
        for(int i=1;i<=5;i++)p.observe(-20000,i);
        PcmFifo small=samples(960,1,1024,true);
        check(!p.align(small,1)&&small.size()==1920,"wait for full negative splice");
        small.append(new byte[384],384);
        check(p.align(small,1)&&small.size()==384&&p.events==1,"negative splice with fades");
    }
    public static void main(String[] args){
        anchors();recovery();
        PcmFifo mono=new PcmFifo(16);
        mono.append(new byte[12],12);mono.discard(12);
        mono.appendMonoAsStereo(new byte[]{1,2,-3,4,5,6},6);
        ByteBuffer stereo=ByteBuffer.allocate(12);mono.copy(stereo,12);
        check(java.util.Arrays.equals(stereo.array(),new byte[]{1,2,1,2,-3,4,-3,4,5,6,5,6}),"mono duplication on wrap");
        for(int channels=1;channels<=2;channels++)for(int change:new int[]{-480,-1,1,480})splice(channels,change);
        for(int rate:new int[]{44100,48000})for(long i:new long[]{0,1,2,3,938,10000000}){
            long pts=AutoPhase.pts(i*1024,rate);
            check(Math.abs(pts*rate-i*1024*1000000)<=rate/2,"AAC timestamps never accumulate rounding");
        }
        System.out.println("PASS automatic timing, signed 48 kHz anchors, startup, fallback, drift, PCM recovery and packet rounding");
    }
}
