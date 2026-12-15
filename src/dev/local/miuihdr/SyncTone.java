package dev.local.miuihdr;

import java.util.function.LongConsumer;

/** Locate the leading edge of the 1000 Hz calibration burst. Input time is
 * the PTS of each decoded sample, independent of how long decoding took. */
final class SyncTone {
    private final int rate,hop,window,size;
    private final double[] sin,cos;
    private final int[] pcm;
    private final long[] pts;
    private final LongConsumer output;
    private int cursor,until,streak,miss;
    private long candidate=-1;
    private double x,y,power;
    SyncTone(int rate,LongConsumer output){
        this.rate=rate;this.output=output;
        hop=Math.round(rate/1000f);
        window=hop*8;
        size=hop*24;
        pcm=new int[size];pts=new long[size];
        sin=new double[window];cos=new double[window];
        for(int i=0;i<window;i++){
            double phase=2*Math.PI*1000*i/rate;
            sin[i]=Math.sin(phase);cos[i]=Math.cos(phase);
        }
        until=hop;
    }
    void sample(int value,long us){
        pcm[cursor%size]=value;pts[cursor%size]=us;
        cursor++;
        if(--until>0)return;
        until=hop;
        if(cursor<window)return;
        int begin=cursor-window;
        x=0;y=0;power=0;
        for(int i=0;i<window;i++){
            int v=pcm[(begin+i)%size];
            x+=sin[i]*v;y+=cos[i]*v;power+=(double)v*v;
        }
        // Require most of the window energy at 1 kHz. A click, speech or
        // a loud unrelated frequency is insufficient even at full volume.
        boolean tone=power>window*1600.0 && 2*(x*x+y*y)>0.68*window*power;
        if(tone){
            miss=0;
            if(++streak==7)candidate=onset(begin);
        }else if(streak>0&&++miss>=4){
            emit();
        }
    }
    void finish(){emit();}
    private void emit(){
        if(candidate>=0&&streak>=55&&streak<=140)output.accept(candidate);
        candidate=-1;streak=0;miss=0;
    }
    private long onset(int begin){
        // Fit a sinusoid using the stable part of the burst, then find
        // the lowest squared error transition from silence to that wave.
        // Walk back through actual sample timestamps, not analysis windows.
        double a=2*x/window,b=2*y/window,cost=0,best=0;
        int edge=begin;
        for(int j=cursor-1;j>=Math.max(0,cursor-size);j--){
            int i=j-begin;
            double s=i>=0?sin[i]:Math.sin(2*Math.PI*1000*i/rate);
            double c=i>=0?cos[i]:Math.cos(2*Math.PI*1000*i/rate);
            double model=a*s+b*c;
            cost+=model*(model-2*pcm[j%size]);
            if(cost<best){best=cost;edge=j;}
        }
        return pts[edge%size];
    }
}
