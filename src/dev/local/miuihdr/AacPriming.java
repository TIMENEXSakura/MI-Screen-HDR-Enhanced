package dev.local.miuihdr;

import android.media.AudioFormat;
import android.media.MediaCodec;
import android.media.MediaCodecInfo;
import android.media.MediaFormat;
import android.os.SystemClock;
import android.util.Log;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.Executors;
import java.util.concurrent.Executor;
import java.util.concurrent.atomic.AtomicIntegerArray;

/** Measures AAC-LC delay entirely in memory, with no capture or output devices.
 * Cache entries are local to this process and the two named software codecs. */
final class AacPriming {
    private static final int AAC=1024, FIRST=AAC+157, SECOND=6*AAC+461, LIMIT=4*AAC;
    private static final AtomicIntegerArray delay=new AtomicIntegerArray(4);
    private static final long[] retryAfter=new long[4];
    private static final Executor worker=Executors.newSingleThreadExecutor(task->{
        Thread t=new Thread(task,"mi-hdr-aac-probe");t.setDaemon(true);return t;
    });

    private static int key(int rate,int channels){
        if(channels!=1&&channels!=2)return -1;
        return rate==48000?channels-1:rate==44100?channels+1:-1;
    }
    static int samples(int rate,int channels){
        int index=key(rate,channels);
        int frames=index<0?0:delay.get(index);
        return frames>0?frames:-1;
    }
    static synchronized void prepare(int rate,int channels){
        int index=key(rate,channels);
        if(index<0||delay.get(index)!=0||SystemClock.elapsedRealtime()<retryAfter[index])return;
        delay.set(index,-1);
        try{
            worker.execute(()->{
                try{
                    int frames=measure(rate,channels);
                    delay.set(index,frames);
                }catch(Exception|LinkageError failure){failed(index,failure);}
            });
        }catch(RuntimeException failure){failed(index,failure);}
    }
    private static synchronized void failed(int index,Throwable failure){
        retryAfter[index]=SystemClock.elapsedRealtime()+30000;
        delay.set(index,0);
        Log.w("MiHdrAudio","AAC priming probe unavailable: "+failure);
    }

    private static int measure(int rate,int channels)throws Exception{
        long deadline=SystemClock.elapsedRealtime()+3000;
        List<byte[]> source=new ArrayList<>();
        // Distinct signs and unequal sub-frame positions detect dropped or
        // inserted packets and avoid mistaking pre-echo for the impulse.
        for(int n=0;n<12;n++){
            ByteBuffer pcm=ByteBuffer.allocate(2*channels*AAC).order(ByteOrder.nativeOrder());
            for(int i=0;i<AAC;i++){
                int frame=n*AAC+i;
                short val=(short)(frame==FIRST?24576:frame==SECOND?-24576:0);
                for(int c=0;c<channels;c++)pcm.putShort(val);
            }
            source.add(pcm.array());
        }
        MediaFormat enc=MediaFormat.createAudioFormat(MediaFormat.MIMETYPE_AUDIO_AAC,rate,channels);
        enc.setInteger(MediaFormat.KEY_AAC_PROFILE,MediaCodecInfo.CodecProfileLevel.AACObjectLC);
        enc.setInteger(MediaFormat.KEY_BIT_RATE,320000);
        // Only transfer AudioSpecificConfig. Copying KEY_ENCODER_DELAY to the
        // decoder would mask the very delay this round trip needs to measure.
        MediaFormat dec=MediaFormat.createAudioFormat(MediaFormat.MIMETYPE_AUDIO_AAC,rate,channels);
        List<byte[]> packets=run(enc,source,rate,channels,dec,deadline);
        if(!dec.containsKey("csd-0"))throw new IllegalStateException("No AAC config");
        List<byte[]> output=run(dec,packets,rate,channels,null,deadline);
        int result=-1;
        for(int c=0;c<channels;c++){
            int frame=0,positive=0,negative=0,atPositive=-1,atNegative=-1;
            for(byte[] block:output){
                if(block.length%(channels*2)!=0)throw new IllegalStateException("Unaligned PCM");
                ByteBuffer pcm=ByteBuffer.wrap(block).order(ByteOrder.nativeOrder());
                for(int pos=c*2;pos<block.length;pos+=channels*2,frame++){
                    int sample=pcm.getShort(pos);
                    if(sample>positive){positive=sample;atPositive=frame;}
                    if(sample<negative){negative=sample;atNegative=frame;}
                }
            }
            int offset=atPositive-FIRST;
            if(positive<4096||negative>-4096||offset<=0||offset>LIMIT||
                atNegative-SECOND!=offset||(c!=0&&result!=offset))
                throw new IllegalStateException("Inconsistent AAC impulse positions");
            result=offset;
        }
        return result;
    }

    private static List<byte[]> run(MediaFormat format,List<byte[]> input,int rate,int channels,
                                   MediaFormat decoderConfig,long deadline)throws Exception{
        boolean encode=decoderConfig!=null;
        MediaCodec codec=MediaCodec.createByCodecName(encode?"c2.android.aac.encoder":"c2.android.aac.decoder");
        try{
            codec.configure(format,null,null,encode?MediaCodec.CONFIGURE_FLAG_ENCODE:0);
            codec.start();
            MediaCodec.BufferInfo info=new MediaCodec.BufferInfo();
            List<byte[]> output=new ArrayList<>();
            int sent=0,total=0;
            while(SystemClock.elapsedRealtime()<deadline&&!Thread.currentThread().isInterrupted()){
                int in=sent>input.size()?-1:codec.dequeueInputBuffer(1000);
                if(in>=0){
                    boolean end=sent==input.size();
                    int bytes=end?0:input.get(sent).length;
                    if(!end){
                        ByteBuffer slot=codec.getInputBuffer(in);
                        slot.clear();
                        slot.put(input.get(sent));
                    }
                    codec.queueInputBuffer(in,0,bytes,sent*1024_000_000L/rate,end?MediaCodec.BUFFER_FLAG_END_OF_STREAM:0);
                    sent++;
                }
                int out=codec.dequeueOutputBuffer(info,2000);
                if(out==MediaCodec.INFO_OUTPUT_FORMAT_CHANGED){
                    MediaFormat actual=codec.getOutputFormat();
                    if(actual.getInteger(MediaFormat.KEY_CHANNEL_COUNT)!=channels||
                        actual.getInteger(MediaFormat.KEY_SAMPLE_RATE)!=rate||
                        (!encode&&actual.getInteger(MediaFormat.KEY_PCM_ENCODING,AudioFormat.ENCODING_PCM_16BIT)!=AudioFormat.ENCODING_PCM_16BIT))
                        throw new IllegalStateException("Unexpected AAC format");
                    if(encode&&actual.containsKey("csd-0")){
                        ByteBuffer buffer=actual.getByteBuffer("csd-0").duplicate();
                        if(buffer.remaining()>256)throw new IllegalStateException("Unexpected AAC config");
                        byte[] data=new byte[buffer.remaining()];buffer.get(data);
                        decoderConfig.setByteBuffer("csd-0",ByteBuffer.wrap(data));
                    }
                }
                if(out<0)continue;
                try{
                    if(info.size>0){
                        if(info.size>131072-total)throw new IllegalStateException("Unexpected AAC output size");
                        total+=info.size;
                        byte[] data=new byte[info.size];
                        codec.getOutputBuffer(out).get(data);
                        if((info.flags&MediaCodec.BUFFER_FLAG_CODEC_CONFIG)==0)output.add(data);
                        else if(encode)decoderConfig.setByteBuffer("csd-0",ByteBuffer.wrap(data));
                    }
                }finally{codec.releaseOutputBuffer(out,false);}
                if((info.flags&MediaCodec.BUFFER_FLAG_END_OF_STREAM)!=0)return output;
            }
            throw new IllegalStateException("AAC probe timed out");
        }finally{codec.release();}
    }
}
