package dev.local.miuihdr;
public class SyncFitTest {
    static void check(boolean condition){if(!condition)throw new AssertionError();}
    static CaptureClock clock(int us){
        CaptureClock c=new CaptureClock(44100,3584);c.fixed(us);
        for(int n=1;n<7;n++){
            long count=n*1024L,p=count+2048,t=1000000+c.micros(p);
            c.observe(count,t+30,p,t);
            check(c.anchor(1110000,false)==(n>=4));
        }
        return c;
    }
    static void flashes(int fps,int dark,int light){
        SyncFlash detector=new SyncFlash();
        int found=0;
        for(int n=0;n<fps*15;n++){
            long us=(n*1000000L)/fps;
            int level=us<600000?230:dark;
            for(int ms:SyncFit.MS)if(us>=ms*1000L&&us<ms*1000L+150000)level=light;
            long edge=detector.sample(level+n%3,us);
            if(edge>=0){
                long expected=SyncFit.MS[found++]*1000L;
                check(edge>=expected&&edge-expected<=(1000000+fps-1)/fps);
            }
        }
        check(found==SyncFit.MS.length);
    }
    public static void main(String[] args){
        for(int fps:new int[]{24,30,60,100,120}){
            flashes(fps,48,185);flashes(fps,78,132);flashes(fps,90,176);flashes(fps,61,96);
        }
        SyncFlash noise=new SyncFlash();
        for(int i=0;i<300;i++)check(noise.sample(i==60||i>119?210:80+i%8,i*10000L)<0);
        System.out.println("PASS SDR and HDR relative flashes: 24 to 120 fps, first-frame timing, no single-frame noise or scene changes");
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
        String table="vulkan.120.abc=64900@0,gles.120.abc=-4700";
        check(SyncFit.find(table,vk)==64900);
        check(SyncFit.find(table,gl)==-4700);
        check(SyncFit.delayMs(table,vk)==0&&SyncFit.baseUs(table,vk)==64900);
        String trimmed=SyncFit.store(table,vk,92145,10);
        check(SyncFit.find(trimmed,vk)==82145&&SyncFit.delayMs(trimmed,vk)==10);
        check(SyncFit.baseUs(trimmed,vk)==92145&&SyncFit.find(trimmed,gl)==-4700);
        check(trimmed.equals(SyncFit.store(trimmed,vk,SyncFit.baseUs(trimmed,vk),10)));
        check(SyncFit.find(SyncFit.store(trimmed,vk,SyncFit.baseUs(trimmed,vk),0),vk)==92145);
        check(SyncFit.effectiveUs(-4700,-10)==5300&&SyncFit.effectiveUs(0,200)==-200000);
        check(SyncFit.effectiveUs(200000,200)==0);
        for(int bad:new int[]{201,Integer.MAX_VALUE,Integer.MIN_VALUE,-1}){
            try{SyncFit.effectiveUs(200000,bad);throw new AssertionError();}
            catch(IllegalArgumentException expected){}
        }
        check(SyncFit.delayMs(vk+"=192000@delay:10",vk)==0);
        CaptureClock late=clock(-200000);
        check(late.calibrated&&late.start==0&&late.leadingSilence==late.frames(200000-110000-late.transport));
        check(clock(10000).leadingSilence==0);
        System.out.println("PASS manual delay profiles, reset, bounds and pre-roll");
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
        CaptureClock depth=new CaptureClock(44100,3584);depth.fixed(80272);
        for(int n=1;n<=6;n++){
            long count=n*1024L,p=count+2048,t=1000000+depth.micros(p);
            depth.observe(count,t+30,p,t);
        }
        check(depth.anchor(1110000,false)&&depth.calibrated&&depth.applied==80272);
        check(depth.transport==46439&&depth.start==depth.frames(110000+46439+80272));
        check(fit.withBase(12000).applied()==12000+fit.residual());
        check(fit.withBase(12000).withBase(12000).applied()==12000+fit.residual());
        CaptureClock automatic=new CaptureClock(44100,44100);
        automatic.fixed(80272);automatic.automatic(-1);
        for(int n=1;n<=6;n++){
            long r=n*1024L,p=r+2048,t=1000000+automatic.micros(p);
            automatic.observe(r,t+30,p,t);
            check(automatic.anchor(1110000,false)==(n==6));
        }
        check(automatic.start==a.start&&!automatic.calibrated&&automatic.applied==0);
        CaptureClock stalled=clock(80272);
        for(int n=7;n<180;n++){
            long r=n*1024L,p=r+2048,t=1000000+stalled.micros(p);
            long backlog=Math.max(0L,715000L-(n-7)*23000L);
            stalled.observe(r,t+backlog,p,t);
            stalled.nextPacket((n-7L)*1024);
        }
        check(stalled.losses==0&&Math.abs(stalled.correction)<300);
        System.out.println("PASS draining a 715 ms temporary backlog causes no permanent clock jump");
        b=a;
        System.out.println("PASS baseline + 80272 us independently of queue depth, no repeated addition, automatic mode independent");
        long prev=-1;
        for(int n=7;n<9000;n++){
            long r=n*1024L,p=r+2048,t=1000000+b.micros(p)+n*2;
            b.observe(r,t+10,p,t);
            long stamp=b.nextPacket((n-7)*1024L);
            check(stamp>prev);
            prev=stamp;
        }
        check(Math.abs(b.correction-18000)<100&&b.losses==0);
        System.out.println("PASS custom sync profiles, signed PCM anchor, marker outliers, cold fallback and long drift");
    }
}
