package dev.local.miuihdr;

import android.content.Context;
import android.media.*;
import java.util.Arrays;

/** Require a single explicit PCM16 stereo profile on a built-in input.
 * Two mono devices, an external input or an encoder alone do not qualify. */
final class MicStereo {
    static boolean supports(Context context,int rate){
        try{
            if(context==null)return false;
            AudioManager manager=context.getSystemService(AudioManager.class);
            for(AudioDeviceInfo device:manager.getDevices(AudioManager.GET_DEVICES_INPUTS)){
                if(!device.isSource()||device.getType()!=AudioDeviceInfo.TYPE_BUILTIN_MIC)continue;
                for(AudioProfile profile:device.getAudioProfiles()){
                    if(profile.getFormat()==AudioFormat.ENCODING_PCM_16BIT&&
                            Arrays.stream(profile.getChannelMasks()).anyMatch(m->m==AudioFormat.CHANNEL_IN_STEREO)&&
                            Arrays.stream(profile.getSampleRates()).anyMatch(r->r==rate))return true;
                }
            }
        }catch(RuntimeException unavailable){return false;}
        return false;
    }
    static boolean available(Context context){return supports(context,48000)||supports(context,44100);}
}
