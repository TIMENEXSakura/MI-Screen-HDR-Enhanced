package dev.local.miuihdr;

/** Global audio preferences are measured in PCM frames per channel.
 * Convert to bytes only at the AudioRecord and codec boundaries. */
final class AudioBufferPolicy {
    static final int RATE=44100, READ=512, AAC=1024;
    static final String BUFFER="audio_buffer_frames", BLOCK="audio_read_frames";
    static final int AUTO=0, MINIMUM=-1, MIN_CUSTOM=256;
    // Fine steps for low latency, larger steps for extra headroom. Keep a
    // typed capacity as an additional stop so reopening never rounds it.
    private static final int[] STOPS={256,512,768,1024,1280,1536,1792,2048,
        2304,2560,2816,3072,3328,3584,3840,4096,6144,8192,12288,16384,22050,32768,RATE};
    static int[] sliderStops(int typed){
        int pos=java.util.Arrays.binarySearch(STOPS,typed);
        if(pos>=0||typed<MIN_CUSTOM||typed>RATE)return STOPS.clone();
        int insert=-pos-1;
        int[] stops=java.util.Arrays.copyOf(STOPS,STOPS.length+1);
        System.arraycopy(STOPS,insert,stops,insert+1,STOPS.length-insert);
        stops[insert]=typed;
        return stops;
    }
    static boolean validCapacity(int frames){
        return frames==AUTO||frames==MINIMUM||(frames>=MIN_CUSTOM&&frames<=RATE);
    }
    static int capacity(int frames){return validCapacity(frames)?frames:AUTO;}
    static int block(int frames){return frames==256||frames==1024?frames:READ;}
    static int requestedBytes(int preference,int learned,int minimumBytes,int channels){
        if(minimumBytes<=0||channels<1||channels>2)return minimumBytes;
        int selected=capacity(preference);
        int frames=selected==AUTO?Math.max(0,Math.min(RATE,learned)):Math.max(selected,0);
        return Math.max(minimumBytes,frames*channels*2);
    }
    static int readBytes(int vendorBytes,int frames,int channels){
        if(channels<1||channels>2||vendorBytes<channels*2)return vendorBytes;
        return Math.min(vendorBytes/(channels*2),block(frames))*channels*2;
    }
    static String duration(int frames){return duration(frames,RATE);}
    static String duration(int frames,int rate){
        return String.format(java.util.Locale.ROOT,"%.2f ms",frames*1000.0/rate);
    }
    static String summary(int capacity,int block){return summary(capacity,block,RATE);}
    static String summary(int capacity,int block,int rate){
        String desc=capacity==AUTO?Lang.pick("自动","Auto"):capacity==MINIMUM?Lang.pick("系统最小值","System minimum"):Lang.pick("目标 ","Target ")+capacity+Lang.pick(" 帧"," frames");
        return desc+Lang.pick(" · 每次读取 "," · Read ")+block+Lang.pick(" 帧（"," frames (")+duration(block,rate)+Lang.pick("）",")");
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
