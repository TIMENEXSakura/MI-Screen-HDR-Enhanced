package dev.local.miuihdr;

/** Sizes are mono PCM frames, not bytes. A reserve absorbs scheduling stalls,
 * it is never an offset to add to an already measured A/V residual. */
final class AudioBufferPolicy {
    static final int RATE=44100, READ=512, AAC=1024;
    static int readBytes(int vendorBytes){
        return vendorBytes>=2*READ?2*READ:vendorBytes;
    }
    // Keep timestamp observations on the old 1024-frame grid. Splitting one
    // mixer delivery into two reads must not double-count its queued samples.
    static boolean observe(long before,long after,CaptureClock clock){
        return after/AAC>before/AAC && clock.observeRead((int)(after/AAC));
    }
    // The default (0) leaves Android to choose its device minimum. Learn
    // from sustained pressure only for later recordings in the same process.
    static int reserve(int current,int actual,long worstUs,int gaps){
        if(actual<=0||worstUs<=0)return current;
        long need=(Math.min(worstUs,1000000)*RATE+999999)/1000000;
        if(need+READ<actual && gaps==0)return current;
        long target=Math.max(need+2*READ, gaps>0?2L*actual:actual+READ);
        return Math.max(current,(int)Math.min(RATE,((target+AAC-1)/AAC)*AAC));
    }
}
