package dev.local.miuihdr;

import java.io.File;
import java.io.FileInputStream;
import java.security.MessageDigest;

/** A positive match is valid only for this recorder process lifetime.
 * The module is activated at boot. Checking the mounted library also
 * prevents sending a different display name to unmodified OEM builds. */
final class RecorderMirror {
    static final String NAME="HDR8888";
    static final String STOCK="StableScreenRecorderCore-display";
    private static final byte[] DIGEST=decode(
            "d3a8ae2361c17acffe4bb415b940572258a2bdd7e958b574419719e776ffc4bc");
    private static byte[] decode(String text){
        byte[] result=new byte[32];
        for(int i=0;i<32;i++)result[i]=(byte)Integer.parseInt(text.substring(2*i,2*i+2),16);
        return result;
    }
    private static volatile Boolean available;
    static boolean available(){
        Boolean known=available;
        return known!=null?known:verify();
    }
    private static synchronized boolean verify(){
        if(available!=null)return available;
        try{
            available=matches(new File("/system_ext/lib64/libsurfaceflinger.so"));
        }catch(Exception unsupported){available=false;}
        return available;
    }
    static boolean matches(File f)throws Exception{
        if(f.length()!=14410952L)return false;
        MessageDigest hash=MessageDigest.getInstance("SHA-256");
        try(FileInputStream input=new FileInputStream(f)){
            byte[] buf=new byte[65536];
            for(int n;(n=input.read(buf))>0;)hash.update(buf,0,n);
        }
        return MessageDigest.isEqual(DIGEST,hash.digest());
    }
    static boolean applies(Object name,Object surface,Object input,boolean hdr,boolean closed){
        return hdr&&!closed&&input!=null&&surface==input&&STOCK.equals(name);
    }
}
