package dev.local.miuihdr;

import java.nio.ByteBuffer;
import java.util.ArrayDeque;
import java.util.Random;

public final class CaptureClockTest {
    static void check(boolean yes,String message){if(!yes)throw new AssertionError(message);}
    static void queue(){
        PcmFifo q=new PcmFifo(211);
        ArrayDeque<Byte> mirror=new ArrayDeque<>();
        Random r=new Random(392874);
        byte[] in=new byte[90];ByteBuffer out=ByteBuffer.allocate(95);
        for(int i=0;i<40000;i++){
            int n=r.nextInt(90);
            if(r.nextBoolean()&&q.space()>=n){
                r.nextBytes(in);q.append(in,n);
                for(int j=0;j<n;j++)mirror.addLast(in[j]);
            }else if(q.size()>=n){
                out.clear();out.position(4);q.copy(out,n);
                check(out.position()==n+4,"partial copy");
                if(r.nextBoolean())continue; // codec still busy, retry without consuming
                for(int j=0;j<n;j++)check(out.get(4+j)==mirror.removeFirst(),"dropped or reordered sample");
                q.discard(n);
            }
            check(mirror.size()==q.size()&&q.size()+q.space()==211,"PCM accounting");
        }
        try{q.discard(q.size()+1);throw new AssertionError("negative occupancy");}catch(IllegalArgumentException expected){}
        try{q.append(new byte[212],212);throw new AssertionError("overflow");}catch(IllegalArgumentException expected){}
        System.out.println("PASS PCM wraparound, 40000 partial transfers, backpressure and bounded occupancy");
    }
    static void trace(){
        // Times are actual BOOTTIME offsets from the lab player. Each case
        // has a different initial video position and AudioRecord epoch.
        long[][] cases={
            { -520,64500,113700 }, { -20170,63770,138460 },
            { -26110,211730,292010 }, { -1840,262210,318460 }
        };
        for(long[] row:cases){
            CaptureClock c=new CaptureClock(44100,3584);
            long t=3_000_000_000L;
            for(int i=1;i<=7;i++){
                long r=i*2048L,p=r+((i==1||i==5)?1024:2048);
                long time=t+row[0]+c.micros(p)+(i==1?23219:0);
                c.observe(r,Math.max(time,t+row[0]+c.micros(r+2048))+500,p,time);
            }
            check(c.anchor(t+row[1],false),"failed to align");
            check(Math.abs(c.micros(c.start)-row[2])<10000,"capture alignment exceeded 10 ms");
            check(c.anchor(t+5000000,false),"repeated anchor");
            check(Math.abs(c.micros(c.start)-row[2])<10000,"clock re-anchored");
        }
        CaptureClock fallback=new CaptureClock(44100,3584);
        fallback.observe(2048,1050000,0,0);
        check(!fallback.anchor(1100000,false),"missing timestamp should wait");
        check(fallback.anchor(1100000,true)&&!fallback.timestamped,"fallback not available");
        check(Math.abs(fallback.micros(fallback.start)-96440)<40,"fallback read clock");
        System.out.println("PASS four measured startup geometries, invalid timestamp fallback and frozen origin");
    }
    static void drift(){
        CaptureClock c=new CaptureClock(44100,3584);
        long t=35_000_000_000L,prev=-1;
        for(int n=1;n<=30000;n++){
            long r=n*1024L,pos=r+2048,delta=c.micros(r)/20000; // 50 ppm
            long hw=t+c.micros(pos)+delta;
            long arrival=hw+250+(n%9)*60+(n%491==0?65000:0);
            c.observe(r,arrival,pos,hw);
            if(n<7)continue;
            check(c.anchor(t+130000,false),"stable anchor");
            long out=c.nextPacket((n-7L)*1024);
            check(out>prev&&(prev<0||Math.abs(out-prev-23220)<160),"nonuniform AAC time");
            prev=out;
        }
        check(Math.abs(c.correction-34830)<300&&c.losses==0,"oscillator drift or false discontinuity");
        for(int n=30001;n<=30040;n++){
            long r=n*1024L,pos=r+2048;
            long hw=t+c.micros(pos)+34830;
            c.observe(r,hw+90750,pos,hw);
            c.nextPacket((n-7L)*1024);
        }
        check(c.losses==1&&Math.abs(c.correction-124830)<2000,"real sample hole");
        System.out.println("PASS 30000 timestamps, 50 ppm drift, isolated 65 ms jitter and one sustained 90 ms loss");
    }
    static void tail(){
        CaptureClock c=new CaptureClock(44100,3584);
        for(int i=0;i<90000;i++){
            long end=1_000_000L+1377L*i,adjust=(i%41000)-20000L;
            long target=c.limit(end,adjust,0);
            check(target%1024==0&&Math.abs(c.micros(target)+adjust-end)<=11612,"AAC end rounding");
            check(c.limit(end,adjust,target+1024)==target+1024,"never rewind a written packet");
        }
        System.out.println("PASS 90000 end boundaries, no overrun beyond half an AAC unit");
    }
    public static void main(String[] args){queue();trace();drift();tail();}
}
