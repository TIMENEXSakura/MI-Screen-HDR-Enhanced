package dev.local.miuihdr;

import java.time.*;
import java.time.format.DateTimeFormatter;
import java.util.*;

public class MixAlignmentTest {
    static final long BASE=Instant.parse("2026-12-21T23:59:56.025Z").toEpochMilli();
    static final ZoneId UTC=ZoneId.of("UTC");
    static final DateTimeFormatter FORMAT=DateTimeFormatter.ofPattern("MM-dd HH:mm:ss.SSS",Locale.ROOT).withZone(UTC);
    static String output(long[] data,int first,int second){
        StringBuilder out=new StringBuilder("@\n");
        for(int t=0;t<data.length;t+=50){
            if(t%500==0)out.append(FORMAT.format(Instant.ofEpochMilli(BASE+t))).append(": ");
            long sum=0;
            for(int i=0;i<50;i++)sum+=data[Math.floorMod(t+i+(t<data.length/2?first:second),data.length)];
            out.append(String.format(Locale.ROOT," %5.1f",10*Math.log10(1+sum)-125));
            if(t%500==450)out.append('\n');
        }
        return out.toString();
    }
    static void check(long[] samples,String output,int expected){
        int lag=MixAlignment.match(samples,BASE,output,UTC);
        if(lag!=expected)throw new AssertionError("expected "+expected+" got "+lag);
    }
    public static void main(String[] args){
        MixAlignment mix=new MixAlignment();
        Random random=new Random(253);
        byte[] buf=new byte[192];
        for(int i=0;i<9123;i++){
            if(i%37==0)Arrays.fill(buf,(byte)random.nextInt(128));
            mix.add(buf,buf.length,2);
        }
        if(mix.size()!=9123)throw new AssertionError();
        long[] samples=mix.snapshot();
        for(int shift:new int[]{0,78,106,120,-77,-15,211})check(samples,output(samples,shift,shift),shift);
        long[] shortData=Arrays.copyOf(samples,MixAlignment.SHORT);
        check(shortData,output(shortData,111,111),111);
        int reject=MixAlignment.UNKNOWN;
        check(samples,output(samples,42,90),reject);
        check(samples,output(samples,90,90)+output(samples,30,30),reject);
        check(samples,"@\ninvalid\n",reject);
        Arrays.fill(samples,900000);
        check(samples,output(samples,0,0),reject);
        for(int i=0;i<samples.length;i++)samples[i]=(i%200<75?5000000:500000);
        check(samples,output(samples,80,80),reject);
        System.out.println("PASS residual lag, midnight, conflicting mixers, shifts, silence and periodic ambiguity");
    }
}
