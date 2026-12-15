package dev.local.miuihdr;

import java.util.Arrays;
import java.util.Locale;

/** Residual audio delay in microseconds, measured from paired markers in one MP4. */
final class SyncFit {
    static final int LIMIT = 200000;
    static final String TABLE = "sync_profiles";
    static final int[] MS = {1200, 2330, 3710, 4950, 6460, 7790, 8910, 10370, 11650, 13110};
    static boolean keyOk(String key) {
        return key != null && key.matches("(vulkan|gles)\\.[1-9][0-9]{0,2}\\.[0-9a-f]{1,16}");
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
    static int reference(String table,String key){
        if(find(table,key)==Integer.MIN_VALUE)return -1;
        for(String row:table.split(",")){
            if(!row.startsWith(key+"=")||row.indexOf('@')<0)continue;
            try{
                int lag=Integer.parseInt(row.substring(row.indexOf('@')+1));
                return lag>=0&&lag<=LIMIT?lag:-1;
            }catch(NumberFormatException ignored){}
        }
        return -1;
    }
    static String store(String table,String key,int us){return store(table,key,us,-1);}
    static String store(String table,String key,int us,int reference){
        if(!keyOk(key)||us < -LIMIT||us>LIMIT)throw new IllegalArgumentException("校准数据超出范围");
        StringBuilder result=new StringBuilder(key+"="+us);
        if(reference>=0&&reference<=LIMIT)result.append('@').append(reference);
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
    record Estimate(int residual,int applied,int count,int spread,String details){}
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
        if(visible<7)throw new IllegalArgumentException("方格闪烁节奏不符，请选择本次校准视频");
        if(best<7)throw new IllegalArgumentException("方格亮起前后 200 ms 内只匹配到 "+best+" 组提示音，至少需要 7 组");
        long m=median(deltas,best);
        long[] deviation=new long[best];
        for(int i=0;i<best;i++)deviation[i]=Math.abs(deltas[i]-m);
        long spread=median(deviation,best);
        int n=0;
        StringBuilder lines=new StringBuilder("方格亮起 → 提示音开始（秒）\n");
        for(int i=0;i<best;i++){
            boolean accepted=deviation[i]<=Math.max(7000,3*spread);
            lines.append(String.format(Locale.ROOT,"%.4f → %.4f   %+.2f ms%s%n",
                starts[i]/1e6,(starts[i]+deltas[i])/1e6,deltas[i]/1000.0,accepted?"":"（排除）"));
            if(accepted)deltas[n++]=deltas[i];
        }
        if(n<7||spread>6500)throw new IllegalArgumentException("偏差波动较大，请关闭其他声音后重试");
        m=median(deltas,n);
        long total=previous+m;
        if(Math.abs(total)>LIMIT)throw new IllegalArgumentException("偏差超过 200 ms，请检查录屏模式和声音来源");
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
