package dev.local.miuihdr;

import android.media.*;

/** Device-side offline probe. No recording, projection or audio playback. */
public final class RecorderRateProbe {
    public static void main(String[] args)throws Exception{
        if(RecorderRate.available(0)||RecorderRate.available(3))throw new AssertionError("channel count");
        for(int channels:new int[]{2,1}){
            boolean available=RecorderRate.available(channels);
            for(int rate:new int[]{44100,RecorderRate.RATE}){
                int mask=channels==1?AudioFormat.CHANNEL_IN_MONO:AudioFormat.CHANNEL_IN_STEREO;
                int min=AudioRecord.getMinBufferSize(rate,mask,AudioFormat.ENCODING_PCM_16BIT);
                MediaCodec codec=MediaCodec.createEncoderByType(RecorderRate.MIME);
                try{
                    System.out.println("rate="+rate+" channels="+channels+" minBytes="+min+
                            " default="+codec.getName()+" auto48="+available);
                    if(rate==RecorderRate.RATE&&!available)continue;
                    if(min<=0)throw new AssertionError("unsupported input");
                    if(rate==RecorderRate.RATE&&!RecorderRate.ENCODER.equals(codec.getName()))
                        throw new AssertionError("unexpected default codec");
                    codec.configure(RecorderRate.format(rate,channels),null,null,MediaCodec.CONFIGURE_FLAG_ENCODE);
                    codec.start();
                    MediaFormat actual=codec.getInputFormat();
                    if(actual.getInteger(MediaFormat.KEY_SAMPLE_RATE)!=rate||
                            actual.getInteger(MediaFormat.KEY_CHANNEL_COUNT)!=channels)
                        throw new AssertionError("mismatched actual codec format "+actual);
                    System.out.println("PASS configured AAC-LC, input="+actual);
                    codec.stop();
                }finally{codec.release();}
            }
        }
    }
}
