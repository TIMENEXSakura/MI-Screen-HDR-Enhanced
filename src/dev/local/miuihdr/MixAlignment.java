package dev.local.miuihdr;

import java.time.Instant;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.util.Locale;

/** Compare an existing 48 kHz tap with the mixer's 50 ms power history.
 * Positive lag means the recorded samples occur later than their reference.
 * The tap epoch already includes TeePatch, so only the residual is returned. */
final class MixAlignment {
    static final int SHORT=4500,WINDOW=8000,UNKNOWN=Integer.MIN_VALUE;
    private static final int LIMIT=240,BIN=50;
    private final long[] ring=new long[WINDOW+1];
    private int count,partial;
    private long energy;
    // Single writer. Copy only once per attempt on the recorder thread.
    void add(byte[] pcm,int bytes,int channels){
        for(int i=0;i<bytes;i+=2){
            int sample=(pcm[i]&255)|(pcm[i+1]<<8);
            energy+=(long)sample*sample;
            if(++partial==48*channels){
                ring[count++%ring.length]=energy;
                partial=0;energy=0;
            }
        }
    }
    int size(){return count;}
    long[] snapshot(){
        int length=count<WINDOW?SHORT:WINDOW;
        long[] data=new long[length];
        int offset=(count-length)%ring.length,n=Math.min(length,ring.length-offset);
        System.arraycopy(ring,offset,data,0,n);
        System.arraycopy(ring,0,data,n,length-n);
        return data;
    }
    private static final class Reference {
        final int length;
        Reference(int length){this.length=length;}
        final int[] time=new int[WINDOW/BIN];
        final double[] power=new double[time.length];
        int n;
        void row(String line,long epoch,DateTimeFormatter clock){
            if(line.length()<21||line.charAt(18)!=':')return;
            // Match full month/day and time, including midnight rollover.
            long stamp=java.time.LocalTime.parse(line.substring(6,18)).toNanoOfDay()/1000000;
            long local=Instant.ofEpochMilli(epoch).atZone(clock.getZone()).toLocalTime().toNanoOfDay()/1000000;
            int t=(int)(stamp-local);
            if(t < -43200000)t+=86400000;
            if(t>length||t< -500||!clock.format(Instant.ofEpochMilli(epoch+t)).equals(line.substring(0,18)))return;
            for(String field:line.substring(19).trim().split("\\s+")){
                if(field.equals("["))continue;
                if(field.startsWith("]")||field.startsWith("sum"))break;
                if(t>=LIMIT&&t+BIN+LIMIT<=length&&n<time.length&&(n==0||t>=time[n-1]+BIN-2)){
                    double db=Double.parseDouble(field);
                    if(Double.isFinite(db)&&db<=6&&db>=-120){
                        time[n]=t;power[n++]=Math.max(-65,db);
                    }
                }
                t+=BIN;
            }
        }
        int peak(long[] sum,int first,int end){
            int len=end-first;
            if(len<32)return UNKNOWN;
            double[] scores=new double[2*LIMIT+1];
            double top=0;
            int best=0;
            // Compare changes between adjacent bins. A fade or one large edge
            // alone must not outweigh all the musical transients.
            for(int lag=-LIMIT;lag<=LIMIT;lag++){
                double xx=0,yy=0,xy=0,prevX=0,prevY=0;
                int edges=0;
                for(int j=first;j<end;j++){
                    int s=time[j]+lag;
                    double x=power[j],y=10*Math.log10(Math.max(1,sum[s+BIN]-sum[s]));
                    if(j>first&&time[j]-time[j-1]<=BIN+2){
                        double dx=Math.max(-12,Math.min(12,x-prevX)),dy=Math.max(-12,Math.min(12,y-prevY));
                        if(Math.abs(dx)>1)edges++;
                        xx+=dx*dx;yy+=dy*dy;xy+=dx*dy;
                    }
                    prevX=x;prevY=y;
                }
                if(edges<8||xx<len||yy<len)continue;
                double r=xy/Math.sqrt(xx*yy);
                scores[lag+LIMIT]=r;
                if(r>top){top=r;best=lag;}
            }
            if(top<(length<WINDOW?0.93:0.82)||Math.abs(best)>=LIMIT-3)return UNKNOWN;
            for(int lag=-LIMIT;lag<=LIMIT;lag++)
                if(Math.abs(lag-best)>=25&&scores[lag+LIMIT]>top-0.12)return UNKNOWN;
            return best;
        }
        int match(long[] sum){
            int a=peak(sum,0,n/2);
            if(a==UNKNOWN)return UNKNOWN;
            int b=peak(sum,n/2,n);
            return b==UNKNOWN||Math.abs(a-b)>8?UNKNOWN:Math.round((a+b)/2f);
        }
    }
    static int match(long[] energy,long epoch,String history,ZoneId zone){
        if(energy==null||(energy.length!=WINDOW&&energy.length!=SHORT)||history==null||history.length()>64000)return UNKNOWN;
        long[] sum=new long[energy.length+1];
        for(int i=0;i<energy.length;i++){
            if(energy[i]<0||energy[i]>(96L<<30))return UNKNOWN;
            sum[i+1]=sum[i]+energy[i];
        }
        DateTimeFormatter clock=DateTimeFormatter.ofPattern("MM-dd HH:mm:ss.SSS",Locale.ROOT).withZone(zone);
        Reference ref=null;
        int result=UNKNOWN;
        for(String line:(history+"\n@\n").split("\n")){
            line=line.trim();
            if(line.startsWith("@")){
                if(ref!=null){
                    int lag=ref.match(sum);
                    if(lag!=UNKNOWN){
                        if(result!=UNKNOWN&&Math.abs(result-lag)>8)return UNKNOWN;
                        result=lag;
                    }
                }
                ref=new Reference(energy.length);
            }else if(ref!=null){
                try{ref.row(line,epoch,clock);}catch(RuntimeException ignored){ref=null;}
            }
        }
        return result;
    }
}
