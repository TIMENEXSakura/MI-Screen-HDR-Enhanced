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
    static void automatic(int audio,int video,int warmup,int playable)throws Exception{
        // Stereo PCM converted to 50 complete AAC-LC access units at 48 kHz.
        // Alignment has already taken place before encoding, in either direction.
        byte[] mp4a=box("mp4a",0,1,0,0,(2<<16)|16,0,48000<<16);
        byte[] table=box("stbl",box("stsd",0,1,mp4a),box("stts",0,1,50,1024),box("stsz",0,8,50));
        byte[] track48=box("trak",box("tkhd",7,0,0,1,0,10667),
            box("mdia",box("mdhd",0,0,0,48000,51200,0),box("hdlr",0,0,"soun"),box("minf",table)));
        Memory f=new Memory();
        f.bytes=join(media,box("moov",box("mvhd",0,0,0,10000,10667,0),track48,track(false)));
        int from=f.bytes.length;
        Mp4Timeline.Result result=Mp4Timeline.apply(f,new Mp4Timeline.Start(audio,video,0,warmup,true));
        require(Math.abs(result.audioMs()-warmup/48.0)<1e-6&&result.videoMs()==0);
        require(Arrays.equals(media,f.read(0,media.length)));
        String data=new String(f.bytes,StandardCharsets.ISO_8859_1);
        ByteBuffer b=ByteBuffer.wrap(f.bytes);
        int a=data.indexOf("elst",from),v=data.indexOf("elst",a+4);
        require(a>from&&v>a&&data.indexOf("elst",v+4)<0);
        require(b.getInt(a+8)==1&&b.getInt(a+12)==playable&&b.getInt(a+16)==warmup&&b.getInt(a+20)==65536);
        require(b.getInt(v+8)==1&&b.getInt(v+12)==10000&&b.getInt(v+16)==0);
        require(b.getInt(data.indexOf("tkhd",from)+24)==playable&&b.getInt(data.indexOf("mvhd",from)+20)==playable);
        int sg=data.indexOf("sgpd",from),sb=data.indexOf("sbgp",from);
        require(sg>a&&sb==sg+26&&sb<v&&data.startsWith("roll",sg+8)&&data.startsWith("roll",sb+8));
        require(b.getInt(sg+4)==1<<24&&b.getInt(sg+12)==2&&b.getInt(sg+16)==1&&b.getShort(sg+20)==-1);
        require(b.getInt(sb+4)==0&&b.getInt(sb+12)==1&&b.getInt(sb+16)==50&&b.getInt(sb+20)==1);
        b.position(data.indexOf("uuid",from)+20);
        require(b.getInt()==2&&b.getLong()==audio&&b.getLong()==video&&b.getInt()==0&&b.getInt()==warmup);
    }
    static byte[] value(long n,boolean wide){
        return wide?ByteBuffer.allocate(8).putLong(n).array():join((int)n);
    }
    static byte[] header(String type,int scaleOrId,long duration,boolean wide){
        return box(type,wide?1<<24:0,new byte[wide?16:8],scaleOrId,
            type.equals("tkhd")?join(0):new byte[0],value(duration,wide),0);
    }
    static byte[] edits(boolean wide,long gap,long segment,int start){
        return box("edts",box("elst",wide?1<<24:0,gap<0?1:2,
            gap<0?new byte[0]:join(value(gap,wide),value(-1,wide),65536),
            value(segment,wide),value(start,wide),65536));
    }
    static void vendorEdits(boolean wide,boolean two,boolean alreadyTrimmed)throws Exception{
        long gap=two?800:-1,total=19574+Math.max(0,gap);
        byte[] vendor=edits(wide,gap,alreadyTrimmed?19574:20000,alreadyTrimmed?2048:0);
        byte[] audio=box("trak",header("tkhd",1,20800,wide),vendor,
            box("mdia",header("mdhd",48000,96000+Math.max(0,gap)*48/10,wide),box("hdlr",0,0,"soun"),
            box("minf",box("stbl",box("stsd",0,1,8,"mp4a"),box("stsz",0,8,94)))));
        byte[] video=box("trak",header("tkhd",2,10000,wide),edits(wide,-1,10000,4562),
            box("mdia",header("mdhd",90000,90000,wide),box("hdlr",0,0,"vide"),
            box("minf",box("stbl",box("ctts",0,1,60,4562)))));
        Memory f=new Memory();
        f.bytes=join(media,box("moov",header("mvhd",10000,20800,wide),audio,video));
        int from=f.bytes.length;
        Mp4Timeline.Start aligned=new Mp4Timeline.Start(120000,5000,0,2048,true);
        try{Mp4Timeline.apply(f,new Mp4Timeline.Start(120000,5000,0,2048));throw new AssertionError();}
        catch(IOException expected){require(f.bytes.length==from);}
        Mp4Timeline.apply(f,aligned);
        String active=new String(f.bytes,from,f.bytes.length-from,StandardCharsets.ISO_8859_1);
        for(byte[] expected:new byte[][]{header("mvhd",10000,total,wide),header("tkhd",1,total,wide),
                edits(wide,gap,19574,2048),video}){
            require(active.contains(new String(expected,StandardCharsets.ISO_8859_1)));
        }
        require(active.indexOf("sgpd")>0&&active.indexOf("sbgp")>0);
        byte[] patched=f.bytes.clone();
        try{Mp4Timeline.apply(f,aligned);throw new AssertionError();}
        catch(IOException expected){require(Arrays.equals(patched,f.bytes));}
    }
    static void longV1()throws Exception{
        long mediaFrames=0x500000000L;
        long playable=((mediaFrames-2048)*10000+47999)/48000;
        require(playable>0xffffffffL);
        byte[] audio=box("trak",header("tkhd",1,playable+427,true),
            box("mdia",header("mdhd",48000,mediaFrames,true),box("hdlr",0,0,"soun"),
            box("minf",box("stbl",box("stsd",0,1,8,"mp4a"),box("stsz",0,8,(int)(mediaFrames/1024))))));
        Memory f=new Memory();
        f.bytes=join(media,box("moov",header("mvhd",10000,playable+427,true),audio,track(false)));
        int from=f.bytes.length;
        Mp4Timeline.apply(f,new Mp4Timeline.Start(0,0,0,2048,true));
        String active=new String(f.bytes,from,f.bytes.length-from,StandardCharsets.ISO_8859_1);
        require(active.contains(new String(edits(true,-1,playable,2048),StandardCharsets.ISO_8859_1)));
        require(active.contains(new String(header("mvhd",10000,playable,true),StandardCharsets.ISO_8859_1)));
    }
    public static void main(String[] args)throws Exception{
        for(boolean wide:new boolean[]{false,true})for(boolean two:new boolean[]{false,true}){
            vendorEdits(wide,two,false);
            vendorEdits(wide,two,true);
        }
        for(int lag:new int[]{106000,-78000,0}){
            Memory copy=new Memory();
            Mp4Timeline.Result r=Mp4Timeline.apply(copy,new Mp4Timeline.Start(10000,151000,0,2048,true,lag));
            require(r.residual()==lag&&Math.abs(r.audioMs()-(2048/44.1+Math.max(0,lag)/1000.0))<.02);
            require(Math.abs(r.videoMs()-Math.max(0,-lag)/1000.0)<.01);
            require(Arrays.equals(media,copy.read(0,media.length)));
        }
        longV1();
        System.out.println("PASS automatic v0/v1 MP4 headers, existing edits, empty gap, untouched CTTS video, long duration and no double trim");
        automatic(33030,137465,2048,10240);
        automatic(137465,33030,2048,10240);
        automatic(33030,137465,1280,10400);
        System.out.println("PASS aligned stereo AAC 48 kHz, priming only, both start orders, roll and diagnostics");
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
