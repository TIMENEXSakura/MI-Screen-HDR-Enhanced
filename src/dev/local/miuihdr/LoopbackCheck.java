package dev.local.miuihdr;

import android.net.Uri;
import android.os.Bundle;
import android.os.SystemClock;
import java.util.concurrent.Executors;

/** One recording, no extra AudioRecord. Never block the codec for IPC. */
final class LoopbackCheck {
    private static final java.util.concurrent.ExecutorService worker=Executors.newSingleThreadExecutor(r->{
        Thread thread=new Thread(r,"mi-hdr-loopback");thread.setDaemon(true);return thread;
    });
    private final MixAlignment mix=new MixAlignment();
    private static long wallBase(){
        return System.currentTimeMillis()-SystemClock.elapsedRealtime();
    }
    private final long base=wallBase();
    private int next=MixAlignment.WINDOW,tries;
    private volatile boolean busy,done,invalid;
    private volatile int offset;
    private volatile String status="等待环回复核";
    String status(){return invalid?"时钟变化，保留原估算":status;}
    int correction(){return invalid?0:offset;}
    void read(byte[] input,int bytes,int channels,CaptureClock clock,boolean armed){
        if(clock.phase.events!=0)invalid=true;
        if(done||invalid)return;
        mix.add(input,bytes,channels);
        if(!armed||busy||mix.size()<next)return;
        if(!clock.timestamped||Math.abs(base-wallBase())>5){invalid=true;return;}
        int elapsed=mix.size();
        long epoch=base+(clock.audioOriginUs+500)/1000+elapsed-MixAlignment.WINDOW;
        next=elapsed+MixAlignment.WINDOW;
        long[] power=mix.snapshot();
        busy=true;
        int attempt=++tries;
        worker.execute(()->{
            try{
                if(invalid||!"recording".equals(RecorderHook.phase)||RecorderHook.context==null)return;
                Bundle request=new Bundle();request.putLong("epoch",epoch);request.putLongArray("power",power);
                Bundle reply=RecorderHook.context.getContentResolver().call(
                    Uri.parse("content://dev.local.miuihdr.options"),"recorder_loopback",null,request);
                if(reply==null||!reply.containsKey("lag"))return;
                int lag=reply.getInt("lag");
                if(lag==MixAlignment.UNKNOWN){status="环回信号不足，保留原估算";return;}
                if(Math.abs(base-wallBase())>5){invalid=true;return;}
                if(lag < -240||lag>240)return;
                offset=Math.abs(lag)<10?0:lag*1000;
                status="环回复核 "+(lag>0?"+":"")+lag+" ms";
                done=true;
            }catch(RuntimeException ignored){
                // The recording remains usable if the manager is offline.
            }finally{
                if(!done&&attempt>=3){
                    if(status.startsWith("等待"))status="环回复核不可用，保留原估算";
                    done=true;
                }
                busy=false;
            }
        });
    }
}
