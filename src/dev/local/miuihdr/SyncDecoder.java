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
    private final SyncFlash flashes=new SyncFlash();
    private long last=-1_000_000;
    private SyncTone detector;
    static SyncFit.Estimate analyze(Context context,Uri uri,int previous)throws Exception{
        long[] video=new SyncDecoder().decode(context,uri,true);
        if(video.length<7)throw new IllegalArgumentException(Lang.pick("只找到 ","Detected only ")+video.length+Lang.pick(" 次方格亮起，请选择完整的校准录屏"," flashes. Select the full calibration clip."));
        long[] audio=new SyncDecoder().decode(context,uri,false);
        if(audio.length<7)throw new IllegalArgumentException(Lang.pick("只找到 ","Detected only ")+audio.length+Lang.pick(" 声 1000 Hz 提示音，请检查提示音是否录入。麦克风模式请使用外放"," tones at 1000 Hz. Check that the tones were recorded. Use the speaker with microphone input."));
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
            if(source==null)throw new IllegalArgumentException(video?Lang.pick("没有视频轨道","No video track"):Lang.pick("没有音频轨道","No audio track"));
            long duration=source.getLong(MediaFormat.KEY_DURATION,0);
            if(duration>60_000_000L)throw new IllegalArgumentException(Lang.pick("请选择一分钟以内的校准录屏","Choose a calibration clip up to one minute long."));
            String type=source.getString(MediaFormat.KEY_MIME);
            if(video){
                long pixels=(long)source.getInteger(MediaFormat.KEY_WIDTH)*source.getInteger(MediaFormat.KEY_HEIGHT);
                if(pixels<=0||pixels>10000000)throw new IllegalArgumentException(Lang.pick("不支持此视频尺寸","Unsupported video dimensions"));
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
                if(SystemClock.elapsedRealtime()>until)throw new IOException(Lang.pick("解码超时","Decoding timed out"));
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
            if(detector!=null)detector.finish();
            return edges.stream().mapToLong(Long::longValue).toArray();
        }finally{
            try{if(codec!=null)codec.release();}finally{ex.release();}
        }
    }
    private void edge(long t){
        if(t-last>500000&&edges.size()<100){last=t;edges.add(t);}
    }
    private void image(Image image,long time)throws IOException{
        if(image==null)throw new IOException(Lang.pick("无法读取画面","Can’t read video frames"));
        Image.Plane plane=image.getPlanes()[0];
        ByteBuffer data=plane.getBuffer();
        android.graphics.Rect crop=image.getCropRect();
        // P010 stores the ten most significant bits in a little-endian 16-bit word.
        // Its upper byte and YUV_420_888 are on the same 0..255 scale.
        int highByte=image.getFormat()==android.graphics.ImageFormat.YCBCR_P010?1:0;
        int value=0;
        for(int y=-1;y<=1;y++)for(int x=-1;x<=1;x++){
            int pos=(crop.centerY()+y*8)*plane.getRowStride()+(crop.centerX()+x*8)*plane.getPixelStride();
            value+=data.get(pos+highByte)&255;
        }
        long start=flashes.sample((value+4)/9,time);
        if(start>=0)edge(start);
    }
    private void audio(ByteBuffer data,MediaFormat format,long time)throws IOException{
        if(data==null||format.getInteger(MediaFormat.KEY_PCM_ENCODING,AudioFormat.ENCODING_PCM_16BIT)!=AudioFormat.ENCODING_PCM_16BIT)
            throw new IOException(Lang.pick("不支持此音频编码","Unsupported audio codec"));
        int channels=format.getInteger(MediaFormat.KEY_CHANNEL_COUNT),rate=format.getInteger(MediaFormat.KEY_SAMPLE_RATE);
        if(channels<1||channels>8||rate<8000||rate>192000)throw new IOException();
        ShortBuffer pcm=data.order(ByteOrder.nativeOrder()).asShortBuffer();
        int length=pcm.remaining()/channels;
        if(detector==null)detector=new SyncTone(rate,this::edge);
        for(int i=0;i<length;i++)detector.sample(pcm.get(i*channels),time+i*1000000L/rate);
    }
}
