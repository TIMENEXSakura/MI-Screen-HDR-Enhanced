package dev.local.miuihdr;

import java.util.Arrays;
import java.util.Locale;

/** Residual audio delay in microseconds, measured from paired markers in one MP4. */
final class SyncFit {
    static final int LIMIT = 30000;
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
                int value=Integer.parseInt(row.substring(key.length()+1));
                if(value>=-LIMIT&&value<=LIMIT)return value;
            } catch(NumberFormatException ignored){}
        }
        return Integer.MIN_VALUE;
    }
    static String store(String table,String key,int us){
        if(!keyOk(key)||us < -LIMIT||us>LIMIT)throw new IllegalArgumentException("校准数据超出范围");
        StringBuilder result=new StringBuilder(key+"="+us);
        int rows=1;
        for(String row:table.split(",")){
            if(rows>=12)break;
            int end=row.indexOf('=');
            if(end<=0)continue;
            String k=row.substring(0,end);
            int value=find(row,k);
            if(!key.equals(k)&&value!=Integer.MIN_VALUE){
                result.append(',').append(k).append('=').append(value); rows++;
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
    record Estimate(int residual,int applied,int count,int spread){}
    static Estimate measure(long[] video,long[] audio,int previous){
        // Only accept this nonuniform cadence. Missing or spurious pulses
        // cannot slide the correspondence by one whole period.
        int best=0;
        long[] deltas=new long[MS.length];
        for(long a:audio){
            long origin=a-MS[0]*1000L;
            long[] current=new long[MS.length];
            int n=0;
            for(int ms:MS){
                long expected=origin+ms*1000L;
                long sound=closest(audio,expected,12000);
                if(sound<0)continue;
                long image=closest(video,sound,55000);
                if(image>=0)current[n++]=sound-image;
            }
            if(n>best){best=n;deltas=current;}
        }
        if(best<7)throw new IllegalArgumentException("没有找到完整的校准片段，请使用系统声音重新录制");
        long m=median(deltas,best);
        long[] deviation=new long[best];
        for(int i=0;i<best;i++)deviation[i]=Math.abs(deltas[i]-m);
        long spread=median(deviation,best);
        int n=0;
        for(int i=0;i<best;i++)if(deviation[i]<=Math.max(7000,3*spread))deltas[n++]=deltas[i];
        if(n<7||spread>6500)throw new IllegalArgumentException("偏差波动较大，请关闭其他声音后重试");
        m=median(deltas,n);
        long total=previous+m;
        if(Math.abs(total)>LIMIT)throw new IllegalArgumentException("偏差超过 30 ms，请检查录屏模式和声音来源");
        return new Estimate((int)m,(int)total,n,(int)spread);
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
