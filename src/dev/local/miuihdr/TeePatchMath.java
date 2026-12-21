package dev.local.miuihdr;

import java.util.Collection;

/** The readiness threshold in AudioFlinger::createTeePatches_l, not a
 * measurement of the physical output latency or of AudioRecord capacity. */
final class TeePatchMath {
    record Output(int io,int rate,long frames,int latencyMs) {
        boolean usable(){
            return io>0&&rate>=8000&&rate<=384000&&frames>0&&frames<=rate/5;
        }
        boolean samePeriod(Output other){return frames*other.rate==other.frames*rate;}
    }
    // Several mixers may be routed to the same device. Match the current
    // stream latency as a hint only; never add it to the timing correction.
    static Output source(Collection<Output> outputs,int streamLatencyMs){
        Output first=null,matched=null;
        boolean different=false,ambiguous=false;
        for(Output o:outputs){
            if(!o.usable())continue;
            if(first==null)first=o;
            else if(!o.samePeriod(first))different=true;
            if(streamLatencyMs<=0||streamLatencyMs!=o.latencyMs)continue;
            if(matched==null)matched=o;
            else if(!o.samePeriod(matched))ambiguous=true;
        }
        return !different?first:ambiguous?null:matched;
    }
    static long estimateUs(Output source,Output sink,int rate){
        if(source==null||sink==null||!source.usable()||!sink.usable()||
                source.io==sink.io||rate<8000||rate>384000)return -1;
        long in=source.frames*rate/source.rate,out=sink.frames*rate/sink.rate;
        if(in==0||out==0)return -1;
        return (in+2*out)*1_000_000L/rate;
    }
}
