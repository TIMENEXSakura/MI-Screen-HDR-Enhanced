package dev.local.miuihdr;

import android.media.AudioFormat;
import android.media.MediaCodecInfo;
import android.media.MediaCodecList;
import android.media.MediaFormat;

/** Format check for the factory Xiaomi uses (createEncoderByType). A matching
 * secondary codec alone is insufficient: sync clocks require the default C2
 * encoder, with the same AAC-LC profile that was measured for this route. */
final class RecorderRate {
    static final int RATE=48000, BIT_RATE=320000;
    static final String MIME="audio/mp4a-latm", ENCODER="c2.android.aac.encoder";
    private RecorderRate(){}

    static MediaFormat format(int rate,int channels){
        MediaFormat fmt=MediaFormat.createAudioFormat(MIME,rate,channels);
        fmt.setInteger(MediaFormat.KEY_AAC_PROFILE,MediaCodecInfo.CodecProfileLevel.AACObjectLC);
        fmt.setInteger(MediaFormat.KEY_BIT_RATE,BIT_RATE);
        fmt.setInteger(MediaFormat.KEY_PCM_ENCODING,AudioFormat.ENCODING_PCM_16BIT);
        fmt.setInteger(MediaFormat.KEY_CHANNEL_MASK,channels==1?AudioFormat.CHANNEL_IN_MONO:AudioFormat.CHANNEL_IN_STEREO);
        fmt.setInteger(MediaFormat.KEY_MAX_INPUT_SIZE,4096*channels);
        fmt.setInteger(MediaFormat.KEY_PRIORITY,0);
        return fmt;
    }

    static boolean available(int channels){
        if(channels!=1&&channels!=2)return false;
        try{
            MediaCodecList codecs=new MediaCodecList(MediaCodecList.REGULAR_CODECS);
            MediaFormat byType=new MediaFormat();
            byType.setString(MediaFormat.KEY_MIME,MIME);
            return ENCODER.equals(codecs.findEncoderForFormat(byType))&&
                ENCODER.equals(codecs.findEncoderForFormat(format(RATE,channels)));
        }catch(RuntimeException unsupported){return false;}
    }
}
