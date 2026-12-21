package dev.local.miuihdr;

import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.util.Arrays;

/** A single non-fragmented Xiaomi MP4. Neither media data nor sample tables
 * are moved. Aligned recordings retain any existing track start offsets. */
final class Mp4Timeline {
    interface File {
        long size() throws Exception;
        byte[] read(long offset,int length) throws Exception;
        void write(long offset,byte[] data) throws Exception;
        void truncate(long length) throws Exception;
        void sync() throws Exception;
    }
    // Microseconds relative to the same recording epoch. Positive calibration
    // moves audio earlier. Start playback at the later of the two origins.
    record Start(long audio,long video,int calibration,int warmup,boolean aligned,int residual) {
        Start(long audio,long video,int calibration,int warmup,boolean aligned){this(audio,video,calibration,warmup,aligned,0);}
        Start(long audio,long video,int calibration,int warmup){this(audio,video,calibration,warmup,false);}
        long difference(){return video-audio+calibration;}
        long skipUs(boolean audioTrack){long delta=aligned?residual:difference();return Math.max(0,audioTrack?delta:-delta);}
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
    private boolean wide(int pos,boolean aligned)throws IOException{
        check(b.getInt(pos)>=12);
        int version=b.get(pos+8)&255;
        check(version==0||(aligned&&version==1));
        return version==1;
    }
    private int durationAt(int pos,boolean track,boolean aligned)throws IOException{
        boolean wide=wide(pos,aligned);
        int offset=(track?28:24)+(wide?8:0);
        check(b.getInt(pos)>=Math.max(32,offset+(wide?8:4)));
        return pos+offset;
    }
    private int scaleBefore(int durationAt)throws IOException{
        int scale=b.getInt(durationAt-4);check(scale>0&&scale<=1000000);return scale;
    }
    private long readDuration(int at,boolean wide)throws IOException{
        long value=wide?b.getLong(at):Integer.toUnsignedLong(b.getInt(at));
        check(value>=0&&(wide||value!=0xffffffffL));return value;
    }
    private void putDuration(int at,boolean wide,long value)throws IOException{
        check(value>0);
        if(wide)b.putLong(at,value);else b.putInt(at,duration(value));
    }
    private byte[] singleEdit(long playable,long skip,boolean aligned)throws IOException{
        boolean wide=playable>=0xffffffffL;
        check(playable>0&&(!wide||aligned)&&skip<=Integer.MAX_VALUE);
        int size=wide?44:36;
        ByteBuffer ed=ByteBuffer.allocate(size);
        ed.putInt(size).putInt(code("edts")).putInt(size-8).putInt(code("elst"))
            .putInt(wide?1<<24:0).putInt(1);
        if(wide)ed.putLong(playable).putLong(skip);
        else ed.putInt(duration(playable)).putInt((int)skip);
        return ed.putInt(65536).array();
    }
    // Xiaomi may have already emitted an empty edit followed by one media
    // segment. mdhd may include the empty interval: trim only that segment.
    private long patchAudioEdit(int edts,int movie,int scale,int warmup,long skip)throws IOException{
        int elst=one(edts,"elst");
        boolean wide=wide(elst,true);
        int width=wide?8:4,stride=2*width+4;
        check(b.getInt(elst)>=16);
        int count=b.getInt(elst+12),entry=elst+16;
        check((count==1||count==2)&&b.getInt(elst)==16+count*stride);
        long gap=0;
        if(count==2){
            gap=readDuration(entry,wide);
            check((wide?b.getLong(entry+width):b.getInt(entry+width))==-1&&b.getInt(entry+2*width)==65536);
            entry+=stride;
        }
        long segment=readDuration(entry,wide);
        long previous=wide?b.getLong(entry+width):b.getInt(entry+width);
        check(b.getInt(entry+2*width)==65536&&(previous==0||previous==warmup));
        if(previous!=skip){
            segment-=(skip-previous)*movie/scale;
            putDuration(entry,wide,segment);
            putDuration(entry+width,wide,skip);
        }
        check(segment>0&&gap<=Long.MAX_VALUE-segment);
        return gap+segment;
    }
    record Result(double audioMs,double videoMs,int residual){}
    private Result result;
    private record Roll(int insert,int mdia,int minf,int stbl,byte[] data){}
    private record Edit(int track,int insert,byte[] data,long length,double skipMs,Roll roll){}
    // AAC-LC recovery requires one preceding access unit. This is decoder
    // pre-roll, independent of the measured skip expressed by the edit.
    private Roll recovery(int mdia,int minf,int stbl)throws IOException{
        absent(stbl,"sgpd");absent(stbl,"sbgp");
        int sizes=one(stbl,"stsz");
        check(b.getInt(sizes)>=20&&b.get(sizes+8)==0);
        int count=b.getInt(sizes+16);
        check(count>0&&(b.getInt(sizes+12)!=0||b.getInt(sizes)==20L+4L*count));
        ByteBuffer data=ByteBuffer.allocate(54);
        data.putInt(26).putInt(code("sgpd")).putInt(1<<24).putInt(code("roll"))
            .putInt(2).putInt(1).putShort((short)-1);
        data.putInt(28).putInt(code("sbgp")).putInt(0).putInt(code("roll"))
            .putInt(1).putInt(count).putInt(1);
        return new Roll(end(stbl),mdia,minf,stbl,data.array());
    }
    private Edit track(int p,int movie,Start start)throws IOException{
        int existing=child(p,"edts",false);
        check(start.aligned||existing<0);
        int tk=one(p,"tkhd"),mdia=one(p,"mdia"),md=one(mdia,"mdhd"),handler=one(mdia,"hdlr");
        int trackDuration=durationAt(tk,true,start.aligned),mediaDuration=durationAt(md,false,start.aligned);
        check(b.getInt(handler)>=20);
        boolean audio=b.getInt(handler+16)==code("soun");
        check(audio||b.getInt(handler+16)==code("vide"));
        int scale=scaleBefore(mediaDuration),minf=one(mdia,"minf"),stbl=one(minf,"stbl");
        check(end(tk)<=mdia);
        // Automatic mode aligns PCM to the vendor video timeline. Preserve
        // existing composition offsets and video edits byte for byte.
        int composition=child(stbl,"ctts",false);
        if(start.aligned&&!audio&&(existing>=0||composition>=0)){
            check(start.skipUs(false)==0);
            long length=readDuration(trackDuration,b.get(tk+8)==1);
            check(length>0);
            return new Edit(p,end(tk),new byte[0],length,0,null);
        }
        check(composition<0);
        if(audio){
            int desc=one(stbl,"stsd");
            check((scale==44100||scale==48000)&&b.getInt(desc)>=24&&b.getInt(desc+12)==1&&b.getInt(desc+20)==code("mp4a"));
        }
        long media=readDuration(mediaDuration,b.get(md+8)==1);
        long skip=ticks(start.skipUs(audio),scale)+(audio?start.warmup:0);
        check(media>skip);
        long playable;
        byte[] data;
        if(existing>=0){
            playable=patchAudioEdit(existing,movie,scale,start.warmup,skip);
            data=new byte[0];
        }else{
            long rounding=start.aligned?scale-1:scale/2;
            check(media-skip<=(Long.MAX_VALUE-rounding)/movie);
            playable=((media-skip)*movie+rounding)/scale;
            data=singleEdit(playable,skip,start.aligned);
        }
        putDuration(trackDuration,b.get(tk+8)==1,playable);
        return new Edit(p,end(tk),data,playable,1000.0*skip/scale,
            audio?recovery(mdia,minf,stbl):null);
    }
    byte[] rewrite(Start start)throws IOException{
        check(start.audio>=-3000000&&start.audio<=3000000&&start.video>=-3000000&&start.video<=3000000
            &&Math.abs((long)start.calibration)<=200000&&start.warmup>0&&start.warmup<=4096&&(!start.aligned||start.calibration==0)
            &&(start.residual==0||start.aligned&&Math.abs((long)start.residual)<=240000));
        check(b.capacity()>=8&&end(0)==b.capacity()&&b.getInt(4)==code("moov"));
        absent(0,"mvex");
        int mv=one(0,"mvhd"),movieDuration=durationAt(mv,false,start.aligned),movie=scaleBefore(movieDuration);
        Edit[] edits=new Edit[2];int n=0,mask=0;
        for(int p=8;p<end(0);p=end(p))if(b.getInt(p+4)==code("trak")){
            check(n<2);
            edits[n++]=track(p,movie,start);
            mask|=b.getInt(one(one(p,"mdia"),"hdlr")+16)==code("soun")?1:2;
        }
        check(n==2&&mask==3);
        putDuration(movieDuration,b.get(mv+8)==1,Math.max(edits[0].length,edits[1].length));
        // Private, versioned diagnostic data, independent of standard elst.
        // No wall clock, device identifiers or file paths.
        ByteBuffer info=ByteBuffer.allocate(52);
        info.putInt(info.capacity()).putInt(code("uuid")).putLong(0x8a33f4099a2e447eL).putLong(0xad289f22ba97bf6bL)
            .putInt(start.residual!=0?3:start.aligned?2:1).putLong(start.audio).putLong(start.video).putInt(start.calibration+start.residual).putInt(start.warmup);
        Edit audio=edits[0].roll!=null?edits[0]:edits[1];
        Edit video=audio==edits[0]?edits[1]:edits[0];
        result=new Result(audio.skipMs,video.skipMs,start.residual);
        ByteBuffer out=ByteBuffer.allocate(b.capacity()+info.capacity()+edits[0].data.length+edits[1].data.length
                +audio.roll.data.length);
        b.putInt(0,out.capacity());
        int last=0;
        for(Edit edit:edits){
            Roll roll=edit.roll;
            int extra=roll==null?0:roll.data.length;
            b.putInt(edit.track,b.getInt(edit.track)+edit.data.length+extra);
            out.put(b.array(),last,edit.insert-last).put(edit.data);last=edit.insert;
            if(roll!=null){
                for(int parent:new int[]{roll.mdia,roll.minf,roll.stbl})b.putInt(parent,b.getInt(parent)+extra);
                out.put(b.array(),last,roll.insert-last).put(roll.data);last=roll.insert;
            }
        }
        out.put(b.array(),last,b.capacity()-last).put(info.array());
        return out.array();
    }
    static Result apply(File f,Start start)throws Exception{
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
        Mp4Timeline timeline=new Mp4Timeline(f.read(moov,(int)length));
        byte[] replacement;
        try{replacement=timeline.rewrite(start);}
        catch(IOException unsupported){
            // Retry the unmodified header only before any writes. Never erase
            // a vendor composition offset to apply a negative residual.
            if(start.residual==0||!start.aligned)throw unsupported;
            timeline=new Mp4Timeline(f.read(moov,(int)length));
            replacement=timeline.rewrite(new Start(start.audio,start.video,start.calibration,start.warmup,true));
        }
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
            return timeline.result;
        }catch(Exception failure){
            if(committing)f.write(moov+4,tag("moov"));
            f.truncate(size);f.sync();throw failure;
        }
    }
}
