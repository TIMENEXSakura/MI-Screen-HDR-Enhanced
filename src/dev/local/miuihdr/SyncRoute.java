package dev.local.miuihdr;

import android.content.Context;
import android.media.*;
import android.os.Build;
import java.util.*;

final class SyncRoute {
    static String key(Context app,String mode,int fps,int width,int height){
        try{
            if(fps<1||fps>999||width<=0||height<=0)return "";
            AudioAttributes attr=new AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_GAME)
                .setContentType(AudioAttributes.CONTENT_TYPE_MUSIC).build();
            List<AudioDeviceInfo> outputs=app.getSystemService(AudioManager.class).getAudioDevicesForAttributes(attr);
            if(outputs.isEmpty())return "";
            ArrayList<String> devices=new ArrayList<>();
            for(AudioDeviceInfo output:outputs)devices.add(output.getType()+":"+output.getAddress()+":"+output.getProductName());
            Collections.sort(devices);
            long version=app.getPackageManager().getPackageInfo("com.miui.screenrecorder",0).getLongVersionCode();
            String environment=Build.FINGERPRINT+"|"+version+"|"+Math.min(width,height)+"x"+Math.max(width,height)+"|"+devices;
            // Do not retain Bluetooth addresses or product names.
            long hash=0xcbf29ce484222325L;
            for(int i=0;i<environment.length();i++)hash=(hash^environment.charAt(i))*0x100000001b3L;
            return mode+"."+fps+"."+Long.toHexString(hash);
        }catch(Exception ignored){return "";}
    }
}
