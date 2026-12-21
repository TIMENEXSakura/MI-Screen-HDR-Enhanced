package dev.local.miuihdr;

public final class BufferSyncTest {
    private static void check(boolean ok,String message){
        if(!ok)throw new AssertionError(message);
    }
    private static void buffers(){
        int[] stops=AudioBufferPolicy.sliderStops(0);
        check(stops[0]==256&&stops[stops.length-1]==44100,"slider bounds");
        for(int i=0;i<stops.length;i++){
            check(i==0||stops[i]>stops[i-1],"slider order");
            if(i<16)check(stops[i]==(i+1)*256,"low-latency steps");
            check(java.util.Arrays.equals(stops,AudioBufferPolicy.sliderStops(stops[i])),"no duplicate stops");
        }
        for(int typed:new int[]{257,1600,3001,4410,44099}){
            int[] exact=AudioBufferPolicy.sliderStops(typed);
            check(exact.length==stops.length+1&&java.util.Arrays.binarySearch(exact,typed)>0,"exact manual stop");
        }
        for(int n:new int[]{-1,0,20,44101})check(java.util.Arrays.equals(stops,AudioBufferPolicy.sliderStops(n)),"fallback");
        for(int n:new int[]{256,512,1024})for(int channels:new int[]{1,2}){
            check(AudioBufferPolicy.readBytes(16384,n,channels)==2*n*channels,"read frames");
            check(AudioBufferPolicy.readBytes(511,n,channels)==(channels==1?510:508),"codec alignment");
            check(AudioBufferPolicy.requestedBytes(4096,44100,512,channels)==8192*channels,"explicit global capacity");
            check(AudioBufferPolicy.requestedBytes(0,4096,512,channels)==8192*channels,"automatic headroom");
            check(AudioBufferPolicy.requestedBytes(-1,44100,768,channels)==768,"system minimum ignores reserve");
            check(AudioBufferPolicy.requestedBytes(256,44100,3584*channels,channels)==3584*channels,"platform floor");
            check(AudioBufferPolicy.requestedBytes(4096,0,-2,channels)==-2,"invalid format fallback");
        }
        for(int n:new int[]{-2,1,255,44101,Integer.MAX_VALUE})
            check(!AudioBufferPolicy.validCapacity(n)&&AudioBufferPolicy.capacity(n)==0,"corrupt capacity");
        check(AudioBufferPolicy.block(2048)==512&&AudioBufferPolicy.block(0)==512,"invalid block");
        System.out.println("PASS global PCM capacity, explicit overrides, mono/stereo byte counts, floor and read limits");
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
        String stereoMic=SyncFit.captureKey(route,true,3584,2);
        check(SyncFit.keyOk(stereoMic)&&!stereoMic.equals(mic)&&SyncFit.setting(data,stereoMic)==Integer.MIN_VALUE,"separate stereo mic profile");
        String stereo=SyncFit.captureKey(route,false,3584,2);
        check(!play.equals(stereo)&&SyncFit.setting(data,stereo)==Integer.MIN_VALUE,"stereo isolation");
        check(SyncFit.setting(SyncFit.store(data,stereo,1800),stereo)==1800,"stereo profile");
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
    static void stereo(){
        for(int n:new int[]{256,512,1024}){
            PcmFifo queue=new PcmFifo(5116);
            java.nio.ByteBuffer samples=java.nio.ByteBuffer.allocate(4*n);
            java.nio.ByteBuffer packet=java.nio.ByteBuffer.allocate(4096);
            int first=0,read=0;
            for(int i=0;i<64;i++){
                samples.clear();
                for(int j=0;j<n;j++,first++)samples.putShort((short)first).putShort((short)~first);
                queue.append(samples.array(),samples.capacity());
                if(queue.size()<4096)continue;
                packet.clear();queue.copy(packet,4096);queue.discard(4096);packet.flip();
                for(int j=0;j<1024;j++,read++){
                    check(packet.getShort()==(short)read,"left interleaving");
                    check(packet.getShort()==(short)~read,"right interleaving");
                }
            }
            check(read==first&&read==64*n&&queue.size()==0,"stereo duration");
        }
        System.out.println("PASS stereo L/R isolation, interleaved FIFO wrap and time accounting at 256/512/1024 frames");
    }
    public static void main(String[] args){
        stereo();
        buffers();profiles();drift(1);drift(-1);markers();
        System.out.println("PASS 512-frame reads, stall recovery policy, mic and playback profiles, +/-100 ppm over 90 minutes, 10 raw VFR marker pairs");
    }
}
