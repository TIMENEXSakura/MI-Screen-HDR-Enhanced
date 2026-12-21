package dev.local.miuihdr;

import android.os.Bundle;
import android.os.SystemClock;
import java.io.File;
import java.time.ZoneId;
import java.util.concurrent.*;

/** Manager only. Never export the system history, paths, track names or PCM.
 * Keep only 50 ms output power bins for the duration of the comparison. */
final class RecorderPower {
    private static final String COMMAND="""
        /system/bin/dumpsys -t 2 media.audio_flinger | /system/bin/awk '
        /^Output thread / {out=1; physical=power=0; next}
        /^[^ ]/ {out=physical=power=0}
        !out {next}
        /Output devices:/ {physical=($0 ~ /AUDIO_DEVICE_OUT_(SPEAKER|WIRED|USB|BLUETOOTH|BLE)/ && $0 !~ /SUBMIX/)}
        /Signal power history/ {power=physical && /resolution: 50[.]0 ms/; if(power) print "@"; next}
        power && $1 ~ /^[0-9][0-9]-[0-9][0-9]$/ && $2 ~ /^[0-9:]+[.][0-9]+:$/ {print}'
        """;
    private static final ExecutorService io=Executors.newSingleThreadExecutor(r->{
        Thread t=new Thread(r,"mi-hdr-power");t.setDaemon(true);return t;
    });
    private static long last=-5000;
    private static synchronized boolean acquire(){
        long now=SystemClock.elapsedRealtime();
        if(now-last<5000)return false;
        last=now;return true;
    }
    private static String history()throws Exception{
        Process p=new ProcessBuilder("su","-c",COMMAND).redirectError(new File("/dev/null")).start();
        try(var in=p.getInputStream()){
            byte[] bytes=in.readNBytes(64001);
            if(bytes.length>64000||!p.waitFor(500,TimeUnit.MILLISECONDS)||p.exitValue()!=0)return null;
            return new String(bytes,java.nio.charset.StandardCharsets.US_ASCII);
        }finally{p.destroyForcibly();}
    }
    static Bundle compare(Bundle request){
        Bundle reply=new Bundle();
        if(request==null||!acquire())return reply;
        long epoch=request.getLong("epoch"),age=System.currentTimeMillis()-epoch;
        long[] energy=request.getLongArray("power");
        if(energy==null||(energy.length!=MixAlignment.WINDOW&&energy.length!=MixAlignment.SHORT)||
                age<energy.length-1500||age>energy.length+3000)return reply;
        Future<String> work=io.submit(RecorderPower::history);
        try{
            String history=work.get(2700,TimeUnit.MILLISECONDS);
            if(history!=null&&!history.isBlank())
                reply.putInt("lag",MixAlignment.match(energy,epoch,history,ZoneId.systemDefault()));
        }catch(Exception e){work.cancel(true);}
        return reply;
    }
}
