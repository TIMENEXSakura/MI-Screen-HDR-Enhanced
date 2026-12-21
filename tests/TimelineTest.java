package dev.local.miuihdr;

import java.io.*;
import java.nio.*;
import java.nio.charset.StandardCharsets;
import java.util.*;

public class TimelineTest {
    static byte[] join(Object... parts){
        ByteArrayOutputStream result=new ByteArrayOutputStream();
        for(Object p:parts)result.writeBytes(p instanceof Integer i?ByteBuffer.allocate(4).putInt(i).array():
            p instanceof String s?s.getBytes(StandardCharsets.US_ASCII):(byte[])p);
        return result.toByteArray();
    }
    static byte[] box(String tag,Object... parts){
        byte[] content=join(parts);
        return join(8+content.length,tag,content);
    }
    static byte[] track(boolean audio){
        return box("trak",box("tkhd",7,0,0,audio?1:2,0,10000),
            box("mdia",box("mdhd",0,0,0,audio?44100:90000,audio?46148:90000,0),
            box("hdlr",0,0,audio?"soun":"vide"),box("minf",box("stbl",box("stsd",0,1,8,audio?"mp4a":"avc1"),box("stsz",0,8,46)))));
    }
    static byte[] media=box("mdat","unchanged audio and video");
    static byte[] movie=box("moov",box("mvhd",0,0,0,10000,10464,0),track(true),track(false));
    static byte[] original=join(media,movie);
    static class Memory implements Mp4Timeline.File {
        byte[] bytes=original.clone();
        int failures;
        public long size(){return bytes.length;}
        public byte[] read(long p,int n){return Arrays.copyOfRange(bytes,(int)p,(int)p+n);}
        public void write(long offset,byte[] data)throws IOException{
            if(offset+data.length>size())bytes=Arrays.copyOf(bytes,(int)offset+data.length);
            System.arraycopy(data,0,bytes,(int)offset,data.length);
            if(--failures==0)throw new IOException("injected failure");
        }
        public void truncate(long n){bytes=Arrays.copyOf(bytes,(int)n);}
        public void sync(){}
    }
    static void require(boolean b){if(!b)throw new AssertionError();}
    static void run(int audio,int video,int calibration,int skipA,int skipV,int playA,int playV)throws Exception{
        Memory f=new Memory();
        Mp4Timeline.Result result=Mp4Timeline.apply(f,new Mp4Timeline.Start(audio,video,calibration,2048));
        require(Math.abs(result.audioMs()-skipA/44.1)<1e-6&&Math.abs(result.videoMs()-skipV/90.0)<1e-6);
        require(Arrays.equals(media,f.read(0,media.length)));
        String data=new String(f.bytes,StandardCharsets.ISO_8859_1);
        int from=original.length;
        for(int i=0;i<2;i++){
            int skip=i==0?skipA:skipV,play=i==0?playA:playV;
            int e=data.indexOf("elst",from);
            require(e>from);
            ByteBuffer b=ByteBuffer.wrap(f.bytes);
            b.position(e+8);require(b.getInt()==1);
            require(b.getInt()==play&&b.getInt()==skip&&b.getInt()==65536);
            require(b.getInt(data.indexOf("tkhd",from)+24)==play);
            from=e+4;
        }
        int sg=data.indexOf("sgpd",original.length),sb=data.indexOf("sbgp",original.length);
        require(sg>0&&sb==sg+26&&data.startsWith("roll",sg+8)&&data.startsWith("roll",sb+8));
        require(ByteBuffer.wrap(f.bytes).getShort(sg+20)==-1);
        require(ByteBuffer.wrap(f.bytes).getInt(sb+16)==46);
        int id=data.indexOf("uuid",from);
        ByteBuffer b=ByteBuffer.wrap(f.bytes);b.position(id+20);
        require(b.getInt()==1&&b.getLong()==audio&&b.getLong()==video&&b.getInt()==calibration&&b.getInt()==2048);
        byte[] once=f.bytes.clone();
        try{Mp4Timeline.apply(f,new Mp4Timeline.Start(audio,video,calibration,2048));throw new AssertionError();}
        catch(IOException expected){require(Arrays.equals(once,f.bytes));}
    }
    public static void main(String[] args)throws Exception{
        run(12000,61000,5000,4429,0,9460,10000);
        run(60000,10000,-20000,2048,6300,10000,9300);
        run(-1000,3000,-4000,2048,0,10000,10000);
        run(33030,137465,125561,12191,0,7700,10000);
        run(0,13991,0,2665,0,9860,10000);
        Memory tiny=new Memory();
        try{Mp4Timeline.apply(tiny,new Mp4Timeline.Start(0,1000000,0,2048));throw new AssertionError();}
        catch(IOException expected){require(Arrays.equals(original,tiny.bytes));}
        Memory reversed=new Memory();
        reversed.bytes=join(media,box("moov",box("mvhd",0,0,0,10000,10464,0),track(false),track(true)));
        Mp4Timeline.apply(reversed,new Mp4Timeline.Start(0,0,0,2048));
        String order=new String(reversed.bytes,StandardCharsets.ISO_8859_1);
        require(order.indexOf("sgpd")>order.lastIndexOf("elst"));
        for(int failure=1;failure<=2;failure++){
            Memory f=new Memory();f.failures=failure;
            try{Mp4Timeline.apply(f,new Mp4Timeline.Start(0,0,0,2048));throw new AssertionError();}
            catch(IOException expected){require(Arrays.equals(original,f.bytes));}
        }
        System.out.println("PASS MP4 single media edits, AAC roll, signed calibration, sub-frame rounding, short tracks, retained payload, priming, duplicate rejection and write rollback");
    }
}
