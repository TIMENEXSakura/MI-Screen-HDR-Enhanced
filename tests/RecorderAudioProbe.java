package dev.local.miuihdr;

import android.media.*;
import java.nio.ByteBuffer;

/** Device diagnostic. Queries minimums without creating a recorder. Encodes
 * a deterministic stereo fixture offline, without playback or screen capture. */
public final class RecorderAudioProbe {
    private static final int RATE=44100, FRAMES=1024, PACKETS=48;
    public static void main(String[] args)throws Exception{
        int mono=AudioRecord.getMinBufferSize(RATE,AudioFormat.CHANNEL_IN_MONO,AudioFormat.ENCODING_PCM_16BIT);
        int stereo=AudioRecord.getMinBufferSize(RATE,AudioFormat.CHANNEL_IN_STEREO,AudioFormat.ENCODING_PCM_16BIT);
        System.out.println("44.1 kHz minimums mono="+mono+" bytes / "+mono/2+
            " frames, stereo="+stereo+" bytes / "+stereo/4+" frames");
        if(args.length==0)return;
        MediaFormat format=MediaFormat.createAudioFormat("audio/mp4a-latm",RATE,2);
        format.setInteger(MediaFormat.KEY_AAC_PROFILE,MediaCodecInfo.CodecProfileLevel.AACObjectLC);
        format.setInteger(MediaFormat.KEY_CHANNEL_MASK,AudioFormat.CHANNEL_IN_STEREO);
        format.setInteger(MediaFormat.KEY_BIT_RATE,320000);
        format.setInteger(MediaFormat.KEY_PCM_ENCODING,AudioFormat.ENCODING_PCM_16BIT);
        format.setInteger(MediaFormat.KEY_MAX_INPUT_SIZE,8192);
        MediaCodec encoder=MediaCodec.createEncoderByType("audio/mp4a-latm");
        MediaMuxer mux=new MediaMuxer(args[0],MediaMuxer.OutputFormat.MUXER_OUTPUT_MPEG_4);
        try{
            encoder.configure(format,null,null,MediaCodec.CONFIGURE_FLAG_ENCODE);
            encoder.start();
            MediaCodec.BufferInfo info=new MediaCodec.BufferInfo();
            int submitted=0,packets=0,track=-1;
            PcmFifo fifo=new PcmFifo(5000);
            byte[] chunk=new byte[256*4];
            for(int iteration=0;iteration<1000;iteration++){
                if(submitted<=PACKETS){
                    int index=encoder.dequeueInputBuffer(5000);
                    if(index>=0){
                        long pts=submitted*FRAMES*1000000L/RATE;
                        if(submitted==PACKETS)encoder.queueInputBuffer(index,0,0,pts,MediaCodec.BUFFER_FLAG_END_OF_STREAM);
                        else{
                            for(int k=0;k<4;k++){
                                for(int i=0;i<256;i++){
                                    double t=2*Math.PI*(submitted*FRAMES+k*256+i)/RATE;
                                    short left=(short)(9000*Math.sin(500*t)),right=(short)(7000*Math.sin(1500*t));
                                    chunk[4*i]=(byte)left;chunk[4*i+1]=(byte)(left>>8);
                                    chunk[4*i+2]=(byte)right;chunk[4*i+3]=(byte)(right>>8);
                                }
                                fifo.append(chunk,chunk.length);
                            }
                            ByteBuffer in=encoder.getInputBuffer(index);
                            in.clear();fifo.copy(in,FRAMES*4);
                            encoder.queueInputBuffer(index,0,FRAMES*4,pts,0);
                            fifo.discard(FRAMES*4);
                        }
                        submitted++;
                    }
                }
                int index=encoder.dequeueOutputBuffer(info,5000);
                if(index==MediaCodec.INFO_OUTPUT_FORMAT_CHANGED){
                    MediaFormat actual=encoder.getOutputFormat();
                    if(actual.getInteger(MediaFormat.KEY_CHANNEL_COUNT)!=2)throw new AssertionError("encoder channels");
                    track=mux.addTrack(actual);mux.start();
                }else if(index>=0){
                    if(info.size>0&&(info.flags&MediaCodec.BUFFER_FLAG_CODEC_CONFIG)==0){
                        if(packets>=2){
                            info.presentationTimeUs=(packets-2L)*FRAMES*1000000L/RATE;
                            mux.writeSampleData(track,encoder.getOutputBuffer(index),info);
                        }
                        packets++;
                    }
                    encoder.releaseOutputBuffer(index,false);
                    if((info.flags&MediaCodec.BUFFER_FLAG_END_OF_STREAM)!=0){
                        mux.stop();
                        System.out.println("PASS "+encoder.getName()+" stereo AAC, encoded="+packets+" frames="+(packets-2)*FRAMES);
                        return;
                    }
                }
            }
            throw new AssertionError("encoder timeout");
        }finally{encoder.release();mux.release();}
    }
}
