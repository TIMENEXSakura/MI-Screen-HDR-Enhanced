package dev.local.miuihdr;
public class RecorderMirrorTest {
    public static void main(String[] args){
        Object input=new Object();
        for(int flags=0;flags<16;flags++){
            String name=(flags&1)!=0?RecorderMirror.STOCK:"unrelated";
            boolean match=RecorderMirror.applies(name,(flags&2)!=0?input:new Object(),input,
                    (flags&4)!=0,(flags&8)!=0);
            if(match!=(flags==7))throw new AssertionError(flags);
        }
        if(RecorderMirror.applies(RecorderMirror.STOCK,null,null,true,false))throw new AssertionError();
        System.out.println("PASS mark only the live Xiaomi 10-bit reader");
    }
}
