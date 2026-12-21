package dev.local.miuihdr;

import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.util.Arrays;

/** A single non-fragmented Xiaomi MP4. Neither media data nor sample tables
 * are moved. The edit for the later track begins with an empty segment. */
final class Mp4Timeline {
    interface File {
        long size() throws Exception;
        byte[] read(long offset,int length) throws Exception;
        void write(long offset,byte[] data) throws Exception;
        void truncate(long length) throws Exception;
        void sync() throws Exception;
    }
    // Microseconds relative to the same recording epoch. Positive calibration
    // means audio earlier, so delay video instead of removing any captured PCM.
    record Start(long audio,long video,int calibration,int warmup) {
        long difference(){return video-audio+calibration;}
        long audioDelay(){return Math.max(0,-difference());}
        long videoDelay(){return Math.max(0,difference());}
    }
    private static void check(boolean valid)throws IOException{
        if(!valid)throw new IOException("Unsupported or incomplete MP4 timeline");
    }
    private static int code(String name){return ByteBuffer.wrap(name.getBytes(StandardCharsets.US_ASCII)).getInt();}
    private static byte[] tag(String name){return name.getBytes(StandardCharsets.US_ASCII);}
    private static long ticks(long us,int scale){return (us*scale+500000)/1000000;}
    private static int duration(long value)throws IOException{
        check(value>0&&value<0xffffffffL);return (int)value;
    }
    private final ByteBuffer b;
    private Mp4Timeline(byte[] moov){b=ByteBuffer.wrap(moov);}
    private int end(int pos){return pos+b.getInt(pos);}
    // Accept only bounded, unique boxes. All offsets below include the 8-byte header.
    private int child(int pos,String name,boolean required)throws IOException{
        int found=-1,limit=end(pos);
        for(int p=pos+8;p<limit;p=end(p)){
            check(limit-p>=8&&b.getInt(p)>=8&&b.getInt(p)<=limit-p);
            if(b.getInt(p+4)==code(name)){check(found<0);found=p;}
        }
        check(!required||found>=0);
        return found;
    }
    private int one(int pos,String name)throws IOException{return child(pos,name,true);}
    private void absent(int pos,String name)throws IOException{check(child(pos,name,false)<0);}
    private int scale(int pos)throws IOException{
        check(b.getInt(pos)>=32&&b.get(pos+8)==0);
        int scale=b.getInt(pos+20);check(scale>0&&scale<=1000000);return scale;
    }
    private record Edit(int track,int insert,byte[] data,long length){}
    private Edit track(int p,int movie,Start start)throws IOException{
        absent(p,"edts");
        int tk=one(p,"tkhd"),mdia=one(p,"mdia"),md=one(mdia,"mdhd"),handler=one(mdia,"hdlr");
        check(b.getInt(tk)>=32&&b.get(tk+8)==0&&b.getInt(handler)>=20);
        boolean audio=b.getInt(handler+16)==code("soun");
        check(audio||b.getInt(handler+16)==code("vide"));
        int scale=scale(md),stbl=one(one(mdia,"minf"),"stbl");
        absent(stbl,"ctts");
        if(audio){
            int desc=one(stbl,"stsd");
            check(scale==44100&&b.getInt(desc)>=24&&b.getInt(desc+12)==1&&b.getInt(desc+20)==code("mp4a"));
        }
        long media=Integer.toUnsignedLong(b.getInt(md+24));
        int skip=audio?start.warmup:0;
        check(media>skip&&media!=0xffffffffL);
        long playable=((media-skip)*movie+scale/2)/scale;
        long delay=ticks(audio?start.audioDelay():start.videoDelay(),movie);
        ByteBuffer ed=ByteBuffer.allocate(delay==0?36:48);
        ed.putInt(ed.capacity()).putInt(code("edts")).putInt(ed.capacity()-8).putInt(code("elst"))
            .putInt(0).putInt(delay==0?1:2);
        if(delay!=0)ed.putInt(duration(delay)).putInt(-1).putInt(65536);
        ed.putInt(duration(playable)).putInt(skip).putInt(65536);
        b.putInt(tk+28,duration(delay+playable));
        return new Edit(p,end(tk),ed.array(),delay+playable);
    }
    byte[] rewrite(Start start)throws IOException{
        check(start.audio>=-3000000&&start.audio<=3000000&&start.video>=-3000000&&start.video<=3000000
            &&Math.abs((long)start.calibration)<=200000&&start.warmup==2048);
        check(b.capacity()>=8&&end(0)==b.capacity()&&b.getInt(4)==code("moov"));
        absent(0,"mvex");
        int mv=one(0,"mvhd"),movie=scale(mv);
        Edit[] edits=new Edit[2];int n=0,mask=0;
        for(int p=8;p<end(0);p=end(p))if(b.getInt(p+4)==code("trak")){
            check(n<2);
            edits[n++]=track(p,movie,start);
            mask|=b.getInt(one(one(p,"mdia"),"hdlr")+16)==code("soun")?1:2;
        }
        check(n==2&&mask==3);
        b.putInt(mv+24,duration(Math.max(edits[0].length,edits[1].length)));
        // Private, versioned diagnostic data, independent of standard elst.
        // No wall clock, device identifiers or file paths.
        ByteBuffer info=ByteBuffer.allocate(52);
        info.putInt(info.capacity()).putInt(code("uuid")).putLong(0x8a33f4099a2e447eL).putLong(0xad289f22ba97bf6bL)
            .putInt(1).putLong(start.audio).putLong(start.video).putInt(start.calibration).putInt(start.warmup);
        ByteBuffer out=ByteBuffer.allocate(b.capacity()+info.capacity()+edits[0].data.length+edits[1].data.length);
        b.putInt(0,out.capacity());
        int last=0;
        for(Edit edit:edits){
            b.putInt(edit.track,b.getInt(edit.track)+edit.data.length);
            out.put(b.array(),last,edit.insert-last).put(edit.data);last=edit.insert;
        }
        out.put(b.array(),last,b.capacity()-last).put(info.array());
        return out.array();
    }
    static void apply(File f,Start start)throws Exception{
        long size=f.size(),moov=-1,length=0;
        boolean data=false;
        int boxes=0;
        for(long p=0;p<size;){
            check(++boxes<=128&&size-p>=8);
            ByteBuffer h=ByteBuffer.wrap(f.read(p,8));
            long len=Integer.toUnsignedLong(h.getInt());int type=h.getInt();
            if(len==1){check(size-p>=16);len=ByteBuffer.wrap(f.read(p+8,8)).getLong();check(len>=16);}
            check(len>=8&&len<=size-p);
            if(type==code("moov")){check(moov<0&&len<=8*1024*1024);moov=p;length=len;}
            else if(type==code("mdat"))data=true;
            else check(type==code("ftyp")||type==code("free")||type==code("skip")||type==code("wide"));
            p+=len;
        }
        check(moov>=0&&data);
        byte[] replacement=new Mp4Timeline(f.read(moov,(int)length)).rewrite(start);
        check(f.size()==size);
        // Fully persist and verify the replacement before retiring the old index.
        boolean committing=false;
        try{
            f.write(size,replacement);
            f.sync();
            check(f.size()==size+replacement.length&&Arrays.equals(replacement,f.read(size,replacement.length)));
            committing=true;
            f.write(moov+4,tag("free"));
            f.sync();
        }catch(Exception failure){
            if(committing)f.write(moov+4,tag("moov"));
            f.truncate(size);f.sync();throw failure;
        }
    }
}
