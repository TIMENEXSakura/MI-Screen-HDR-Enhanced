package dev.local.miuihdr;

public final class BufferSyncTest {
    private static void check(boolean ok,String message){
        if(!ok)throw new AssertionError(message);
    }
    private static void buffers(){
        check(AudioBufferPolicy.readBytes(2048)==1024&&AudioBufferPolicy.readBytes(768)==768,"read cap");
        check(AudioBufferPolicy.reserve(0,3584,23000,0)==0,"unnecessary reserve");
        int next=AudioBufferPolicy.reserve(0,3584,715000,0);
        check(next>=31532&&next<44100,"stall margin");
        check(AudioBufferPolicy.reserve(next,next,23000,0)==next,"unstable reserve");
        check(AudioBufferPolicy.reserve(0,3584,23000,1)>=7168,"sample gap");
        check(AudioBufferPolicy.reserve(0,3584,2500000,1)==44100,"reserve limit");
        CaptureClock full=new CaptureClock(44100,3584),half=new CaptureClock(44100,3584);
        for(int i=1;i<=20;i++){
            long end=i*1024L,hw=end+2048,time=1_000_000+full.micros(hw);
            check(!AudioBufferPolicy.observe(end-1024,end-512,half),"duplicate observation");
            if(AudioBufferPolicy.observe(end-512,end,half))half.observe(end,time+20,hw,time);
            if(full.observeRead(i))full.observe(end,time+20,hw,time);
        }
        check(full.anchor(1_100_000,false)&&half.anchor(1_100_000,false)&&full.start==half.start&&
            full.transport==half.transport&&half.transport==half.micros(2048),"split burst shifted clock");
    }
    private static void profiles(){
        String route="gles.120.cafe";
        String play=SyncFit.captureKey(route,false,3584),mic=SyncFit.captureKey(route,true,3584);
        String data=SyncFit.store("",route,35000,12);
        check(SyncFit.setting(data,play)==23000&&SyncFit.setting(data,mic)==Integer.MIN_VALUE,"legacy");
        data=SyncFit.store(SyncFit.store(data,play,19000,7),mic,-4000);
        check(SyncFit.setting(data,play)==12000&&SyncFit.setting(data,mic)==-4000,"wrong source");
        check(SyncFit.setting(data,SyncFit.captureKey(route,true,4096))==Integer.MIN_VALUE,"wrong capacity");
        check(!SyncFit.keyOk(route+".m0")&&!SyncFit.keyOk(play+".m123"),"invalid key");
        CaptureClock c=new CaptureClock(44100,3584,true);
        for(int n=1;n<=6;n++){
            long r=n*1024L,pos=r+2048,t=1_000_000+c.micros(pos);
            c.observe(r,t+100,pos,t);
        }
        check(c.anchor(980000,false)&&c.start==0&&c.transport==0&&c.leadingSilence==882,"late mic");
        check(c.nextPacket(0)==0,"first packet");
    }
    private static void drift(int sign){
        CaptureClock c=new CaptureClock(44100,3584);
        c.dynamic();
        long t=1_000_000_000L,prev=-1;
        for(long n=1;n<=233000;n++){
            long r=n*1024L,p=r+1024,hw=t+c.micros(p)+sign*c.micros(r)/10000;
            if(AudioBufferPolicy.observe(r-512,r,c))c.observe(r,hw+230,p,hw);
            if(n<7)continue;
            check(c.anchor(t+90000,false),"no anchor");
            long out=c.nextPacket((n-7)*1024);
            check(out>prev,"non-monotonic timestamp");
            prev=out;
        }
        check(c.losses==0&&Math.abs(c.correction-sign*c.micros(233000L*1024)/10000)<1000,"90 minute drift");
    }
    private static void markers(){
        long[] video=new long[10],audio=new long[10];
        int[] residual={10170,7192,4681,3726,2370,4019,3206,5240,219,7449};
        for(int i=0;i<10;i++){
            audio[i]=SyncFit.MS[i]*1000L+400000;
            video[i]=audio[i]-residual[i];
        }
        SyncFit.Estimate e=SyncFit.measure(video,audio,0);
        check(e.count()==10&&e.residual()==4350,"ten pairs, no buffer subtraction");
    }
    public static void main(String[] args){
        buffers();profiles();drift(1);drift(-1);markers();
        System.out.println("PASS 512-frame reads, stall recovery policy, mic and playback profiles, +/-100 ppm over 90 minutes, 10 raw VFR marker pairs");
    }
}
