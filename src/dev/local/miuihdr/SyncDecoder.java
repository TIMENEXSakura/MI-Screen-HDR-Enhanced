package dev.local.miuihdr;

import android.content.Context;
import android.net.Uri;
import android.media.*;
import android.os.SystemClock;
import java.io.*;
import java.nio.*;
import java.util.*;

/** Analyze only the clip explicitly picked by the user. No gallery scan or saved PCM. */
final class SyncDecoder {
    private final ArrayList<Long> edges=new ArrayList<>();
    private boolean high;
    private long last=-1_000_000,first=-1;
    private int count;
    static SyncFit.Estimate analyze(Context context,Uri uri,int previous)throws Exception{
        long[] audio=new SyncDecoder().decode(context,uri,false);
        if(audio.length<7)throw new IllegalArgumentException("没找到提示音，请选择带系统声音的校准录屏");
        long[] video=new SyncDecoder().decode(context,uri,true);
        return SyncFit.measure(video,audio,previous);
    }
    private long[] decode(Context context,Uri uri,boolean video)throws Exception{
        MediaExtractor ex=new MediaExtractor();
        MediaCodec codec=null;
        try{
            ex.setDataSource(context,uri,null);
            MediaFormat source=null;
            for(int i=0;i<ex.getTrackCount();i++){
                MediaFormat f=ex.getTrackFormat(i);
                if(f.getString(MediaFormat.KEY_MIME,"").startsWith(video?"video/":"audio/")){
                    source=f;ex.selectTrack(i);break;
                }
            }
            if(source==null)throw new IllegalArgumentException(video?"没有视频轨道":"没有系统声音");
            long duration=source.getLong(MediaFormat.KEY_DURATION,0);
            if(duration>60_000_000L)throw new IllegalArgumentException("请选择一分钟以内的校准录屏");
            String type=source.getString(MediaFormat.KEY_MIME);
            if(video){
                long pixels=(long)source.getInteger(MediaFormat.KEY_WIDTH)*source.getInteger(MediaFormat.KEY_HEIGHT);
                if(pixels<=0||pixels>10000000)throw new IllegalArgumentException("不支持此视频尺寸");
                source.setInteger(MediaFormat.KEY_COLOR_FORMAT,MediaCodecInfo.CodecCapabilities.COLOR_FormatYUV420Flexible);
            }
            codec=MediaCodec.createDecoderByType(type);
            codec.configure(source,null,null,0);
            codec.start();
            MediaCodec.BufferInfo info=new MediaCodec.BufferInfo();
            boolean eos=false;
            long until=SystemClock.elapsedRealtime()+65000;
            MediaFormat format=source;
            for(;;){
                if(Thread.interrupted())throw new InterruptedException();
                if(SystemClock.elapsedRealtime()>until)throw new IOException("解码超时");
                if(!eos){
                    int input=codec.dequeueInputBuffer(1500);
                    if(input>=0){
                        int bytes=ex.readSampleData(codec.getInputBuffer(input),0);
                        if(bytes<0){
                            eos=true;codec.queueInputBuffer(input,0,0,0,MediaCodec.BUFFER_FLAG_END_OF_STREAM);
                        }else{
                            codec.queueInputBuffer(input,0,bytes,ex.getSampleTime(),0);
                            ex.advance();
                        }
                    }
                }
                int out=codec.dequeueOutputBuffer(info,eos?10000:1000);
                if(out==MediaCodec.INFO_OUTPUT_FORMAT_CHANGED){format=codec.getOutputFormat();continue;}
                if(out<0)continue;
                try{
                    if(info.size>0&&(info.flags&MediaCodec.BUFFER_FLAG_CODEC_CONFIG)==0){
                        if(info.presentationTimeUs>61_000_000L)throw new IOException();
                        if(video){
                            try(Image image=codec.getOutputImage(out)){image(image,info.presentationTimeUs);}
                        }else audio(codec.getOutputBuffer(out),format,info.presentationTimeUs);
                    }
                }finally{codec.releaseOutputBuffer(out,false);}
                if((info.flags&MediaCodec.BUFFER_FLAG_END_OF_STREAM)!=0)break;
            }
            return edges.stream().mapToLong(Long::longValue).toArray();
        }finally{
            try{if(codec!=null)codec.release();}finally{ex.release();}
        }
    }
    private void edge(long t){
        if(t-last>500000&&edges.size()<100){last=t;edges.add(t);}
    }
    private void image(Image image,long time)throws IOException{
        if(image==null)throw new IOException("无法读取画面");
        Image.Plane plane=image.getPlanes()[0];
        ByteBuffer data=plane.getBuffer();
        android.graphics.Rect crop=image.getCropRect();
        int value=0;
        for(int y=-1;y<=1;y++)for(int x=-1;x<=1;x++){
            int pos=(crop.centerY()+y*8)*plane.getRowStride()+(crop.centerX()+x*8)*plane.getPixelStride();
            value+=data.get(pos)&255;
        }
        if(value<75*9)high=false;
        if(!high&&value>145*9){edge(time);high=true;}
    }
    private void audio(ByteBuffer data,MediaFormat format,long time)throws IOException{
        if(data==null||format.getInteger(MediaFormat.KEY_PCM_ENCODING,AudioFormat.ENCODING_PCM_16BIT)!=AudioFormat.ENCODING_PCM_16BIT)
            throw new IOException("不支持此音频编码");
        int channels=format.getInteger(MediaFormat.KEY_CHANNEL_COUNT),rate=format.getInteger(MediaFormat.KEY_SAMPLE_RATE);
        if(channels<1||channels>8||rate<8000||rate>192000)throw new IOException();
        ShortBuffer pcm=data.order(ByteOrder.nativeOrder()).asShortBuffer();
        int length=pcm.remaining()/channels;
        for(int i=0;i<length;i++){
            int sample=Math.abs((int)pcm.get(i*channels));
            long t=time+i*1000000L/rate;
            // Require a sustained pulse rather than a single AAC pre-echo.
            if(sample>=520){
                if(first<0||t-first>2000){first=t;count=0;}
                if(++count>=rate/1600){edge(first);first=-1;}
            }
        }
    }
}
