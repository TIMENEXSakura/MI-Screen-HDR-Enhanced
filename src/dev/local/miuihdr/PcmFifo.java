package dev.local.miuihdr;

import java.nio.ByteBuffer;

/** Single-owner queue between AudioRecord reads and input slots of MediaCodec.
 * Data leave only after queueInputBuffer succeeds. No allocation per packet. */
final class PcmFifo {
    private final byte[] bytes;
    private int front,used;
    PcmFifo(int capacity){bytes=new byte[capacity];}
    int size(){return used;}
    int space(){return bytes.length-used;}
    void append(byte[] input,int count){
        if(count<0||count>space()||count>input.length)throw new IllegalArgumentException("PCM capacity");
        int pos=(front+used)%bytes.length,n=Math.min(count,bytes.length-pos);
        System.arraycopy(input,0,bytes,pos,n);
        if(n<count)System.arraycopy(input,n,bytes,0,count-n);
        used+=count;
    }
    void appendMonoAsStereo(byte[] input,int count){
        if(count<0||(count&1)!=0||count>space()/2||count>input.length||bytes.length%4!=0)
            throw new IllegalArgumentException("Mono PCM capacity");
        int at=(front+used)%bytes.length;
        for(int i=0;i<count;i+=2){
            bytes[at]=bytes[at+2]=input[i];
            bytes[at+1]=bytes[at+3]=input[i+1];
            if((at+=4)==bytes.length)at=0;
        }
        used+=count*2;
    }
    void copy(ByteBuffer dst,int count){
        if(count<0||count>used||count>dst.remaining())throw new IllegalArgumentException("PCM copy");
        int n=Math.min(count,bytes.length-front);
        dst.put(bytes,front,n);
        if(n<count)dst.put(bytes,0,count-n);
    }
    void discard(int count){
        if(count<0||count>used)throw new IllegalArgumentException("PCM consume");
        front=(front+count)%bytes.length;used-=count;
    }
    private int sample(int offset){
        return (bytes[(front+offset)%bytes.length]&255)|(bytes[(front+offset+1)%bytes.length]<<8);
    }
    boolean quiet(int channels,int frames){
        for(int i=0;i<frames*channels*2;i+=2)if(Math.abs(sample(i))>256)return false;
        return true;
    }
    private void scale(int offset,int factor,int total){
        int scaled=sample(offset)*factor/total;
        bytes[(front+offset)%bytes.length]=(byte)scaled;
        bytes[(front+offset+1)%bytes.length]=(byte)(scaled>>8);
    }
    // Rare only. Keep the first fade and the remaining audio around the cut;
    // never touch a partial interleaved sample or an already submitted buffer.
    void splice(int change,int channels,int fade){
        int stride=2*channels;
        if(fade<=0||change*stride>space()||size()<(Math.max(0,-change)+2*fade)*stride)
            throw new IllegalArgumentException("PCM splice bounds");
        int first=fade*stride;
        byte[] prefix=new byte[first];
        for(int i=0;i<first;i++)prefix[i]=bytes[(front+i)%bytes.length];
        front=(front-change*stride+bytes.length)%bytes.length;
        used+=change*stride;
        for(int i=0;i<first;i++)bytes[(front+i)%bytes.length]=prefix[i];
        for(int i=0;i<change*stride;i++)bytes[(front+first+i)%bytes.length]=0;
        int after=first+Math.max(0,change)*stride;
        for(int i=0;i<first;i+=2){
            int frame=i/stride;
            scale(i,fade-1-frame,fade);
            scale(after+i,frame,fade);
        }
    }
}
