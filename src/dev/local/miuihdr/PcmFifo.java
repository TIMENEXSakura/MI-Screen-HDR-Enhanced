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
}
