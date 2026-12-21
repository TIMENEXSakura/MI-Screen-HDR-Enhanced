package dev.local.miuihdr;

import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.util.Arrays;
import java.io.*;

/** Run exhaustive signed sample tests in CI, or process a PCM16 file offline on Android. */
public final class PcmGainTest {
    private static void check(boolean test){
        if(!test)throw new AssertionError("PCM gain");
    }
    public static void main(String[] args)throws Exception{
        if(args.length==3){
            PcmGain gain=new PcmGain(Integer.parseInt(args[0]));
            if(!args[2].endsWith(".gain-test.pcm")||new File(args[2]).exists())throw new IllegalArgumentException();
            try(InputStream in=new FileInputStream(args[1]);OutputStream out=new FileOutputStream(args[2])){
                byte[] data=new byte[1024];
                for(;;){
                    int n=in.read(data);if(n<0)break;
                    check((n&1)==0);
                    out.write(gain.process(data,n),0,n);
                }
            }
            return;
        }
        ByteBuffer all=ByteBuffer.allocate(131072).order(ByteOrder.LITTLE_ENDIAN);
        for(int i=Short.MIN_VALUE;i<=Short.MAX_VALUE;i++)all.putShort((short)i);
        byte[] input=all.array(),saved=input.clone();
        for(int db=PcmGain.MIN;db<=PcmGain.MAX;db++){
            PcmGain gain=new PcmGain(db);
            byte[] result=gain.process(input,input.length);
            check((db==0)==(result==input));
            ByteBuffer read=ByteBuffer.wrap(result).order(ByteOrder.LITTLE_ENDIAN);
            double k=Math.pow(10,db/20.0);
            for(int i=Short.MIN_VALUE;i<=Short.MAX_VALUE;i++)
                check(read.getShort()==Math.max(-32768,Math.min(32767,Math.round(i*k))));
            check(Arrays.equals(saved,input));
            check(result==gain.process(input,512));
            check(gain.process(input,3)==input&&gain.process(input,input.length+2)==input);
        }
        check(new PcmGain(-25).process(input,8)==input&&new PcmGain(13).process(input,8)==input);
        byte[] stereo=ByteBuffer.allocate(8).order(ByteOrder.LITTLE_ENDIAN).putShort((short)12000)
            .putShort((short)-7644).putShort((short)0).putShort((short)-1).array();
        ByteBuffer pair=ByteBuffer.wrap(new PcmGain(-5).process(stereo,8)).order(ByteOrder.LITTLE_ENDIAN);
        check(pair.getShort()==6748&&pair.getShort()==-4299&&pair.getShort()==0&&pair.getShort()==-1);
        System.out.println("PASS PCM16 gain, all 37 levels x 65536 samples, original buffer, stereo, saturation and zero bypass");
    }
}
