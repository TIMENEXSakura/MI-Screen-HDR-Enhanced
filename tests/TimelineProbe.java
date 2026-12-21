package dev.local.miuihdr;

import android.media.MediaExtractor;
import android.media.MediaFormat;
import java.io.RandomAccessFile;
import java.nio.ByteBuffer;

/** Offline test only. Pass a disposable MP4 copy, never a gallery original. */
public class TimelineProbe {
    public static void main(String[] args)throws Exception{
        if(args.length!=1&&args.length!=4&&args.length!=5&&args.length!=6)
            throw new IllegalArgumentException("file [audioUs videoUs calibrationUs [alignedPrimingFrames]]");
        boolean aligned=args.length>=5;
        if(args.length>=4){
            if(!args[0].endsWith(".timeline-test.mp4"))throw new IllegalArgumentException("test copy only");
            try(RandomAccessFile file=new RandomAccessFile(args[0],"rw")){
                Mp4Timeline.apply(new TimelineFile(file.getFD()),new Mp4Timeline.Start(
                    Long.parseLong(args[1]),Long.parseLong(args[2]),Integer.parseInt(args[3]),
                    aligned?Integer.parseInt(args[4]):2048,aligned,args.length==6?Integer.parseInt(args[5]):0));
            }
        }
        for(int i=0;i<2;i++){
            MediaExtractor reader=new MediaExtractor();
            try{
                reader.setDataSource(args[0]);reader.selectTrack(i);
                MediaFormat fmt=reader.getTrackFormat(i);
                System.out.println(fmt.getString(MediaFormat.KEY_MIME)+" start="+reader.getSampleTime()+
                    " duration="+fmt.getLong(MediaFormat.KEY_DURATION,0)+" delay="+fmt.getInteger(MediaFormat.KEY_ENCODER_DELAY,0));
                reader.seekTo(5000000,MediaExtractor.SEEK_TO_PREVIOUS_SYNC);
                System.out.println("seek="+reader.getSampleTime()+" size="+reader.readSampleData(ByteBuffer.allocateDirect(2000000),0));
            }finally{reader.release();}
        }
    }
}
