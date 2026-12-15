package dev.local.miuihdr;

/** Detect the screen-centre pulse in code values, without assuming SDR white.
 * Confirm the return to the local dark level, but timestamp the first bright frame. */
final class SyncFlash {
    private int previous=-1, base, peak;
    private long rise=-1;
    long sample(int level,long timeUs){
        long edge=-1;
        if(rise>=0){
            peak=Math.max(peak,level);
            long duration=timeUs-rise;
            if(level<=base+Math.max(6,(peak-base)/3)){
                // A 150 ms pulse can be shorter/longer after dropped frames.
                if(duration>=40000&&duration<=400000)edge=rise;
                rise=-1;
            }else if(duration>400000)rise=-1;
        }else if(previous>=0&&level-previous>=16){
            base=previous;peak=level;rise=timeUs;
        }
        previous=level;
        return edge;
    }
}
