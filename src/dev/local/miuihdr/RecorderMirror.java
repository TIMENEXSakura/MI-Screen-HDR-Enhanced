package dev.local.miuihdr;

import java.io.File;
import java.io.FileInputStream;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.channels.FileChannel;

/** Detect the display profile installed at boot, without a model, build
 * fingerprint or file offset. Never infer availability from an APK upgrade. */
final class RecorderMirror {
    static final String NAME="HDR8888";
    private static volatile Boolean available;
    private static boolean global;
    static boolean global(){return available()&&global;}
    static boolean available(){
        Boolean known=available;
        return known!=null?known:verify();
    }
    private static synchronized boolean verify(){
        if(available!=null)return available;
        for(String dir:new String[]{"/system_ext/lib64","/system/system_ext/lib64","/system/lib64",
                "/vendor/lib64","/product/lib64","/system/product/lib64"}){
            try{
                if(matches(new File(dir,"libsurfaceflinger.so")))return available=true;
            }catch(Exception ignored){}
        }
        return available=false;
    }
    static boolean matches(File f)throws Exception{
        if(!f.isFile()||f.length()<128||f.length()>128L*1024*1024)return false;
        try(FileInputStream input=new FileInputStream(f)){
            FileChannel ch=input.getChannel();
            ByteBuffer b=ch.map(FileChannel.MapMode.READ_ONLY,0,ch.size()).order(ByteOrder.LITTLE_ENDIAN);
            if(b.getInt(0)!=0x464c457f||b.get(4)!=2||b.get(5)!=1||b.getShort(18)!=183||b.getShort(54)!=56)return false;
            long base=b.getLong(32);
            int count=Short.toUnsignedInt(b.getShort(56));
            if(base<64||base>b.limit()-56L*count)return false;
            int hits=0;boolean broad=false;
            for(int i=0;i<count;i++){
                int p=(int)base+56*i;
                if(b.getInt(p)!=1||(b.getInt(p+4)&3)!=1)continue;
                long off=b.getLong(p+8),bytes=b.getLong(p+32);
                if(off<0||bytes<0||bytes>b.limit()||off>b.limit()-bytes)return false;
                for(int j=((int)off+3)&~3;j<=off+bytes-64;j+=4){
                    int test=b.getInt(j+44);
                    if(test==0x1e282000&&profile(b,j))hits++;
                    if(test==0x1e281424&&globalProfile(b,j)){hits++;broad=true;}
                }
            }
            if(hits==1)global=broad;
            return hits==1;
        }
    }
    private static boolean globalProfile(ByteBuffer b,int p){
        int map=b.getInt(p+56)&31;
        return map>=19&&map<=28&&(b.getInt(p)&~0x3e0)==0xf9400008&&
            b.getInt(p+4)==0xf85e8108&&b.getInt(p+20)==0xd63f0120&&
            (b.getInt(p+36)&~0x1ff000)==0xb8400009&&b.getInt(p+40)==0x1e282000&&
            b.getInt(p+48)==0x7a400920&&b.getInt(p+56)==(0x9a800100|(map<<16)|map)&&
            b.getInt(p+60)==0xd503201f;
    }
    private static boolean profile(ByteBuffer b,int p){
        int map=b.getInt(p+16)&31,display=(b.getInt(p)>>>5)&31;
        return map>=19&&map<=28&&display>=19&&display<=28&&map!=display&&
                b.getInt(p)==(0xd1006000|(display<<5))&&b.getInt(p+4)==0xf9400009&&
                b.getInt(p+16)==(0xb205cbe0|map)&&b.getInt(p+20)==0xd63f0120&&
                b.getInt(p+36)==(0xf28901c0|map)&&b.getInt(p+40)==(0xf2aa4880|map)&&
                b.getInt(p+48)==0x1e281424&&b.getInt(p+52)==(0xfa400124|(map<<16))&&
                b.getInt(p+60)==(0x9a880000|(map<<5)|map);
    }
    static boolean applies(Object name,Object surface,Object input,boolean hdr,boolean closed){
        return hdr&&!closed&&input!=null&&surface==input&&name instanceof String s&&!s.isEmpty();
    }
}
