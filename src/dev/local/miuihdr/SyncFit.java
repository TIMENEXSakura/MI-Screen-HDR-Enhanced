package dev.local.miuihdr;

import java.util.Arrays;
import java.util.Locale;

/** Residual audio delay in microseconds, measured from paired markers in one MP4. */
final class SyncFit {
    static final int LIMIT = 200000;
    static final String TABLE = "sync_profiles";
    static final int[] MS = {1200, 2330, 3710, 4950, 6460, 7790, 8910, 10370, 11650, 13110};
    static boolean keyOk(String key) {
        return key != null && key.matches("(vulkan|gles)\\.[1-9][0-9]{0,2}\\.[0-9a-f]{1,16}(?:\\.[pmst][1-9][0-9]{0,6})?");
    }
    static String captureKey(String route,boolean mic,int capacity){
        return captureKey(route,mic,capacity,1);
    }
    static String captureKey(String route,boolean mic,int capacity,int channels){
        String key=route+(mic?(channels==2?".t":".m"):channels==2?".s":".p")+capacity;
        return keyOk(key)?key:"";
    }
    static int setting(String table,String key){
        int exact=find(table,key);
        if(exact!=Integer.MIN_VALUE||!keyOk(key))return exact;
        // Legacy profiles were playback only. Never borrow another capacity's new profile.
        int suffix=key.lastIndexOf(".p");
        return suffix<0?Integer.MIN_VALUE:find(table,key.substring(0,suffix));
    }
    static String sourceLabel(String key){
        String[] parts=key.split("[.]");
        if(parts.length!=4)return Lang.pick("系统声音 · 旧版","Device audio · Legacy");
        return (parts[3].startsWith("t")?Lang.pick("麦克风立体声","Stereo microphone"):parts[3].startsWith("m")?Lang.pick("麦克风","Microphone"):parts[3].startsWith("s")?Lang.pick("内录双声道","Stereo device audio"):Lang.pick("内录单声道","Mono device audio"))+Lang.pick(" · 缓冲 "," · Buffer ")+parts[3].substring(1)+Lang.pick(" 帧"," frames");
    }
    static int find(String table,String key) {
        if(!keyOk(key)||table==null||table.length()>1024)return Integer.MIN_VALUE;
        for(String row:table.split(",")){
            if(!row.startsWith(key+"="))continue;
            try {
                int value=Integer.parseInt(row.substring(key.length()+1).split("@",2)[0]);
                if(value>=-LIMIT&&value<=LIMIT)return value;
            } catch(NumberFormatException ignored){}
        }
        return Integer.MIN_VALUE;
    }
    // Recorder versions before 174 read the effective advance preceding '@'.
    // Only our named suffix carries a manual delay. Older numeric metadata is unrelated.
    static int delayMs(String table,String key){
        int effective=find(table,key);
        if(effective==Integer.MIN_VALUE)return 0;
        String prefix=key+"="+effective+"@delay:";
        for(String row:table.split(",")){
            if(!row.startsWith(prefix))continue;
            try{
                int ms=Integer.parseInt(row.substring(prefix.length()));
                long base=effective+1000L*ms;
                if(Math.abs(base)<=LIMIT&&Math.abs((long)ms)<=LIMIT/1000)return ms;
            }catch(NumberFormatException ignored){}
        }
        return 0;
    }
    static int baseUs(String table,String key){
        return find(table,key)+delayMs(table,key)*1000;
    }
    static int effectiveUs(int base,int delayMs){
        long total=base-1000L*delayMs;
        if(Math.abs((long)base)>LIMIT||Math.abs((long)delayMs)>LIMIT/1000||Math.abs(total)>LIMIT)
            throw new IllegalArgumentException(Lang.pick("调整后超出 200 ms 范围","Adjustment exceeds 200 ms"));
        return (int)total;
    }
    static String store(String table,String key,int us){
        return store(table,key,us,0);
    }
    static String store(String table,String key,int us,int delayMs){
        if(!keyOk(key))throw new IllegalArgumentException(Lang.pick("校准数据超出范围","Calibration out of range"));
        StringBuilder result=new StringBuilder(key+"="+effectiveUs(us,delayMs));
        if(delayMs!=0)result.append("@delay:").append(delayMs);
        int rows=1;
        for(String row:table.split(",")){
            if(rows>=12)break;
            int end=row.indexOf('=');
            if(end<=0)continue;
            String k=row.substring(0,end);
            int value=find(row,k);
            if(!key.equals(k)&&value!=Integer.MIN_VALUE){
                result.append(',').append(row); rows++;
            }
        }
        return result.toString();
    }
    static String label(int us){
        return String.format(Locale.ROOT,"%.1f ms",Math.abs(us)/1000.0);
    }
    static long median(long[] a,int n){
        long[] sorted=Arrays.copyOf(a,n);
        Arrays.sort(sorted);
        return (sorted[n/2]+sorted[(n-1)/2])/2;
    }
    record Estimate(int residual,int applied,int count,int spread,String details){
        Estimate withBase(int recordedBase){
            long total=(long)recordedBase+residual;
            if(Math.abs(total)>LIMIT)throw new IllegalArgumentException(Lang.pick("叠加后超过 200 ms，请重新核对录屏","Total exceeds 200 ms. Check the clip again."));
            return new Estimate(residual,(int)total,count,spread,details);
        }
    }
    static Estimate measure(long[] video,long[] audio,int previous){
        // The first bright video frame of EACH flash is time zero for
        // that pair. Check the visual cadence independently of audio.
        // No clock or delay from the start of the recording is involved.
        int best=0,visible=0;
        long[] deltas=new long[MS.length],starts=new long[MS.length];
        for(long v:video)for(int anchor:MS){
            long origin=v-anchor*1000L;
            long[] current=new long[MS.length],times=new long[MS.length];
            int n=0,images=0;
            for(int ms:MS){
                long image=closest(video,origin+ms*1000L,45000);
                if(image<0)continue;
                images++;
                long sound=closest(audio,image,LIMIT);
                if(sound>=0){times[n]=image;current[n++]=sound-image;}
            }
            visible=Math.max(visible,images);
            if(n>best){best=n;deltas=current;starts=times;}
        }
        if(visible<7)throw new IllegalArgumentException(Lang.pick("方格闪烁节奏不符，请选择本次校准视频","Flash sequence mismatch. Select the current calibration clip."));
        if(best<7)throw new IllegalArgumentException(Lang.pick("方格亮起前后 200 ms 内只匹配到 ","Matched tones within 200 ms of a flash: ")+best+Lang.pick(" 组提示音，至少需要 7 组",". At least seven are required."));
        long m=median(deltas,best);
        long[] deviation=new long[best];
        for(int i=0;i<best;i++)deviation[i]=Math.abs(deltas[i]-m);
        long spread=median(deviation,best);
        int n=0;
        StringBuilder lines=new StringBuilder(Lang.pick("方格亮起 → 提示音开始（秒）\n","Flash → tone (seconds)\n"));
        for(int i=0;i<best;i++){
            boolean accepted=deviation[i]<=Math.max(7000,3*spread);
            lines.append(String.format(Locale.ROOT,"%.4f → %.4f   %+.2f ms%s%n",
                starts[i]/1e6,(starts[i]+deltas[i])/1e6,deltas[i]/1000.0,accepted?"":Lang.pick("（排除）"," (excluded)")));
            if(accepted)deltas[n++]=deltas[i];
        }
        if(n<7||spread>6500)throw new IllegalArgumentException(Lang.pick("偏差波动较大，请关闭其他声音后重试","Offset varies too much. Mute other sounds and try again."));
        m=median(deltas,n);
        long total=previous+m;
        if(Math.abs(total)>LIMIT)throw new IllegalArgumentException(Lang.pick("偏差超过 200 ms，请检查录屏模式和声音来源","Offset exceeds 200 ms. Check recording mode and audio source."));
        return new Estimate((int)m,(int)total,n,(int)spread,lines.toString());
    }
    private static long closest(long[] values,long t,long limit){
        long chosen=-1;
        for(long v:values){
            long d=Math.abs(v-t);
            if(d<=limit){limit=d;chosen=v;}
        }
        return chosen;
    }
}
