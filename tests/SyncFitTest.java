package dev.local.miuihdr;
public class SyncFitTest {
    static void check(boolean condition){if(!condition)throw new AssertionError();}
    static CaptureClock clock(int us){
        CaptureClock c=new CaptureClock(44100,3584);c.precise(us);
        for(int n=1;n<7;n++){
            long count=n*1024L,p=count+2048,t=1000000+c.micros(p);
            c.observe(count,t+30,p,t);
            check(c.anchor(1110000,false)==(n==6));
        }
        return c;
    }
    public static void main(String[] args){
        String vk="vulkan.120.abc",gl="gles.120.abc";
        String data=SyncFit.store(SyncFit.store("",vk,15000),gl,-4700);
        check(SyncFit.find(data,vk)==15000&&SyncFit.find(data,gl)==-4700);
        check(SyncFit.find(data,"vulkan.60.abc")==Integer.MIN_VALUE);
        check(SyncFit.find(data,"vulkan.120.abc0")==Integer.MIN_VALUE);
        check(SyncFit.find(SyncFit.store(data,vk,0),vk)==0);
        long[] sound=new long[10],video=new long[10];
        for(int n=0;n<10;n++){
            sound[n]=SyncFit.MS[n]*1000L+2980000L;
            video[n]=sound[n]-10000+(n-5)*300;
        }
        video[3]+=160000;video[7]-=28000;
        SyncFit.Estimate fit=SyncFit.measure(video,sound,-2000);
        check(fit.count()==8&&Math.abs(fit.applied()-8000)<700);
        try{SyncFit.measure(new long[0],sound,0);throw new AssertionError();}catch(IllegalArgumentException expected){}
        try{SyncFit.measure(video,sound,25000);throw new AssertionError();}catch(IllegalArgumentException expected){}
        CaptureClock a=clock(0),b=clock(10000),c=clock(-10000);
        check(b.start-a.start==441&&a.start-c.start==441);
        check(clock(Integer.MIN_VALUE).start==a.start);
        long prev=-1;
        for(int n=7;n<9000;n++){
            long r=n*1024L,p=r+2048,t=1000000+b.micros(p)+n*2;
            b.observe(r,t+10,p,t);
            long stamp=b.nextPacket((n-7)*1024L);
            check(stamp>prev);
            prev=stamp;
        }
        check(Math.abs(b.correction-18000)<100&&b.losses==0);
        System.out.println("PASS extreme sync profiles, signed PCM anchor, marker outliers, cold fallback and long drift");
    }
}
