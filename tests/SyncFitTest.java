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
        try{SyncFit.measure(video,sound,195000);throw new AssertionError();}catch(IllegalArgumentException expected){}
        for(int delay:new int[]{-200000,-67000,60000,65000,101000,163000,199999,200000}){
            for(int i=0;i<10;i++)video[i]=sound[i]-delay;
            check(SyncFit.measure(video,sound,0).residual()==delay);
        }
        for(int i=0;i<10;i++)video[i]=sound[i]-230000;
        try{SyncFit.measure(video,sound,0);throw new AssertionError();}catch(IllegalArgumentException expected){}
        String table=SyncFit.store(data,vk,64900,0);
        check(SyncFit.reference(table,vk)==0&&SyncFit.find(table,vk)==64900);
        check(SyncFit.reference(table,gl)==-1);
        java.util.ArrayList<Long> bursts=new java.util.ArrayList<>();
        for(int rate:new int[]{44100,48000}){
            bursts.clear();
            SyncTone t=new SyncTone(rate,bursts::add);
            for(int i=0;i<rate*2;i++){
                double seconds=i/(double)rate;
                boolean mark=i>=rate&&i<rate+rate/10;
                int v=(int)(mark?4000*Math.sin(2*Math.PI*1000*seconds):
                    (i<rate/2?8000*Math.sin(2*Math.PI*1500*seconds):0));
                t.sample(i==rate*3/4?30000:v,8765432+i*1000000L/rate);
            }
            t.finish();
            check(bursts.size()==1&&Math.abs(bursts.get(0)-9765432)<100);
        }
        System.out.println("PASS center flash to 1000 Hz onset, unrelated noise rejected, signed 200 ms bounds");
        CaptureClock a=clock(0),b=clock(10000),c=clock(-10000);
        check(b.start-a.start==441&&a.start-c.start==441);
        check(clock(Integer.MIN_VALUE).start==a.start);
        check(clock(200000).start-a.start==8820);
        check(clock(65000).calibrated&&clock(65000).applied==65000);
        check(!clock(200001).calibrated);
        CaptureClock depth=new CaptureClock(44100,3584);depth.precise(65000,0);
        for(int n=1;n<=6;n++){
            long count=n*1024L,p=count+2048,t=1000000+depth.micros(p);
            depth.observe(count,t+30,p,t);
        }
        check(depth.anchor(1110000,false)&&depth.calibrated&&depth.applied==18561);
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
