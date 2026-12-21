package dev.local.miuihdr;

import android.content.Context;
import java.io.*;
import java.time.ZoneId;
import java.nio.file.*;

/** No capture or playback. Reads a saved stereo fixture or input capabilities. */
public class LoopbackProbe {
    public static void main(String[] args)throws Exception{
        if(args.length==0){
            android.os.Looper.prepareMainLooper();
            Class<?> at=Class.forName("android.app.ActivityThread");
            Object thread=at.getMethod("systemMain").invoke(null);
            Context context=(Context)at.getMethod("getSystemContext").invoke(thread);
            System.out.println("Built-in mic stereo 48k="+MicStereo.supports(context,48000)+" 44k="+MicStereo.supports(context,44100));
            return;
        }
        MixAlignment mix=new MixAlignment();
        try(InputStream in=Files.newInputStream(Paths.get(args[0]))){
            byte[] buf=new byte[1024];
            for(int n;(n=in.read(buf))>0;)mix.add(buf,n,2);
        }
        String history=Files.readString(Paths.get(args[1]));
        int lag=MixAlignment.match(mix.snapshot(),Long.parseLong(args[2]),history,ZoneId.systemDefault());
        System.out.println("offline lag="+lag+" ms");
    }
}
