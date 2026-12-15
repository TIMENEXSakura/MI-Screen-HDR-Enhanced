package dev.local.miuihdr;

import java.io.*;
import java.util.*;
import java.util.zip.*;
import java.nio.charset.StandardCharsets;
import java.lang.reflect.Method;

/** Reads only the target package's DEX. No execution, class enumeration via
 * reflection, APK rewriting, or persistence of mappings across upgrades. */
class ScreenshotDex {
    record Hit(String owner,String name,String proto) {
        Method resolve(ClassLoader loader) throws Exception {
            Class<?> c=type(loader,owner);
            for(Method m:c.getDeclaredMethods())
                if(m.getName().equals(name)&&java.lang.invoke.MethodType.methodType(
                        m.getReturnType(),m.getParameterTypes()).toMethodDescriptorString().equals(proto))return m;
            throw new NoSuchMethodException(toString());
        }
    }
    static final String BITMAP="Landroid/graphics/Bitmap;", VIEW="Landroid/widget/ImageView;";
    static final String CAPTURE="(Landroid/content/Context;ILandroid/graphics/Rect;[Ljava/lang/String;)"+BITMAP;
    static Class<?> type(ClassLoader cl,String descriptor)throws ClassNotFoundException{
        return cl.loadClass(descriptor.substring(1,descriptor.length()-1).replace('/','.'));
    }
    final Map<String,Set<Hit>> hits=new TreeMap<>();
    void add(String key,Hit h){hits.computeIfAbsent(key,k->new LinkedHashSet<>()).add(h);}
    Hit unique(String key,String owner) throws NoSuchMethodException {
        List<Hit> candidates=new ArrayList<>();
        for(Hit h:hits.getOrDefault(key,Collections.emptySet()))
            if(owner==null||owner.equals(h.owner))candidates.add(h);
        if(candidates.size()!=1)throw new NoSuchMethodException(key+" candidates="+candidates);
        return candidates.get(0);
    }
    Hit controller() throws NoSuchMethodException {
        Set<Hit> candidates=new LinkedHashSet<>();
        for(Hit r:hits.getOrDefault("receive",Collections.emptySet()))
            for(Hit p:hits.getOrDefault("preview",Collections.emptySet()))
                if(r.owner.equals(p.owner))candidates.add(r);
        if(candidates.size()!=1)throw new NoSuchMethodException("controller candidates="+candidates);
        return candidates.iterator().next();
    }
    static ScreenshotDex scan(String apk,String... splits) throws IOException {
        ScreenshotDex result=new ScreenshotDex();result.readApk(apk);
        if(splits!=null)for(String path:splits)result.readApk(path);
        return result;
    }
    final void readApk(String apk)throws IOException{
        try(ZipFile zip=new ZipFile(apk)){
            Enumeration<? extends ZipEntry> entries=zip.entries();
            while(entries.hasMoreElements()){
                ZipEntry e=entries.nextElement();
                if(!e.getName().matches("classes[0-9]*\\.dex"))continue;
                if(e.getSize()<112||e.getSize()>67108864)throw new IOException("DEX size");
                try(InputStream in=zip.getInputStream(e)){new Reader(in.readAllBytes()).scan();}
            }
        }
    }
    final class Reader {
        final byte[] b;
        final int strings,types,protos,methods;
        Reader(byte[] data)throws IOException{
            b=data;
            if(i(0)!=0x0a786564||i(32)!=b.length||i(36)!=112)throw new IOException("Unsupported DEX header");
            strings=i(60);types=i(68);protos=i(76);methods=i(92);
        }
        int u(int p){return (b[p]&255)|((b[p+1]&255)<<8);}
        int i(int p){return u(p)|(u(p+2)<<16);}
        int cursor;
        int leb(){
            int v=0;
            for(int n=0;n<35;n+=7){int x=b[cursor++]&255;v|=(x&127)<<n;if(x<128)return v;}
            throw new IllegalArgumentException("Bad DEX integer");
        }
        String str(int id){
            int p=i(strings+4*id);
            while(b[p++]<0){}
            int end=p;while(b[end]!=0)end++;
            return new String(b,p,end-p,StandardCharsets.UTF_8);
        }
        String type(int id){return str(i(types+4*id));}
        String proto(int m){
            int p=protos+12*u(m+2),args=i(p+8);
            StringBuilder s=new StringBuilder("(");
            if(args!=0)for(int n=0;n<i(args);n++)s.append(type(u(args+4+2*n)));
            return s.append(')').append(type(i(p+4))).toString();
        }
        void scan(){
            for(int n=0;n<i(96);n++){
                int c=i(100)+32*n;
                cursor=i(c+24);
                if(cursor==0)continue;
                String owner=type(i(c));
                if(!(ScreenshotDex.this instanceof RecorderDex)&&(owner.startsWith("Landroidx/")||owner.startsWith("Lkotlin/")||owner.startsWith("Ljava/")))continue;
                int statics=leb(),instances=leb(),direct=leb(),virtual=leb();
                for(int f=0;f<statics;f++){leb();leb();}
                if(ScreenshotDex.this instanceof RecorderDex rec)rec.fields(this,owner,instances);
                else for(int f=0;f<instances;f++){leb();leb();}
                methods(owner,direct);methods(owner,virtual);
            }
        }
        void methods(String owner,int count){
            int id=0;
            for(int n=0;n<count;n++){
                id+=leb();int flags=leb(),code=leb();
                if(code==0||(flags&0x1040)!=0)continue;
                int m=methods+8*id;
                String sig=proto(m);
                if(ScreenshotDex.this instanceof RecorderDex rec){
                    rec.index(this,owner,m,sig,code);continue;
                }
                boolean instance=(flags&8)==0;
                boolean runnable=instance&&sig.equals("(Ljava/lang/Runnable;)V");
                boolean receive=instance&&sig.contains(";Ljava/util/function/Consumer;L")&&sig.endsWith(";)V");
                boolean shell=sig.startsWith("("+BITMAP+"L")&&sig.endsWith(";)"+BITMAP);
                boolean binder=instance&&sig.equals("()Landroid/os/IBinder;");
                boolean gate=sig.equals("(I)V")&&owner.startsWith("Lcom/miui/screenshot/");
                boolean copy=sig.equals("("+BITMAP+")"+BITMAP)&&owner.contains("/backscreen/");
                boolean writer=sig.startsWith("(Landroid/content/Context;"+BITMAP+"Landroid/net/Uri;Ljava/io/OutputStream;Landroid/graphics/Bitmap$CompressFormat;")&&sig.endsWith("ZZI)Z");
                boolean worker=sig.equals("(Ljava/lang/Object;)Ljava/lang/Object;")&&owner.startsWith("Lcom/miui/screenshot/");
                if(!writer&&!worker&&!copy&&!runnable&&!receive&&!binder&&!shell&&!gate&&!sig.equals(CAPTURE))continue;
                Hit h=new Hit(owner,str(i(m+4)),sig);
                Set<String> refs=new HashSet<>();
                for(int p=code+16,end=p+2*i(code+12);p<end;){
                    int op=b[p]&255;
                    if(op==0&&b[p+1]!=0)break; // trailing switch/array data
                    if((op>=0x6e&&op<=0x72)||(op>=0x74&&op<=0x78)){
                        int ref=methods+8*u(p+2);
                        String target=type(u(ref)),name=str(i(ref+4));
                        refs.add(target+"."+name);
                        if(worker&&proto(ref).contains(";ILandroid/graphics/Rect;[Ljava/lang/String;ILjava/lang/Object;)"+BITMAP))refs.add("displayCapture");
                        if(sig.equals(CAPTURE)&&!target.equals(owner)&&proto(ref).equals(sig))refs.add("strategy");
                        if(receive&&sig.startsWith("("+target)&&proto(ref).equals("()"+BITMAP))
                            add("bitmap:"+owner,new Hit(target,name,"()"+BITMAP));
                        if(shell&&target.equals(owner)&&proto(ref).matches("\\(L[^;]+;II\\)F"))
                            add("mask:"+owner,new Hit(target,name,proto(ref)));
                    }
                    if(gate&&(op==0x1a||op==0x1b))refs.add(str(op==0x1a?u(p+2):i(p+2)));
                    if(runnable&&op==0x54){
                        int f=i(84)+8*u(p+2);
                        if(type(u(f)).equals(owner)&&type(u(f+2)).equals(VIEW))refs.add("view:"+str(i(f+4)));
                    }
                    p+=2*width(op);
                }
                if(writer&&refs.contains(BITMAP+".compress"))add("writer",h);
                if(worker&&refs.contains("displayCapture")&&refs.stream().anyMatch(r->r.endsWith(".getDisplayId")))add("worker",h);
                if(copy&&refs.contains(BITMAP+".copy")&&refs.contains(BITMAP+".getConfig"))add("rearCopy",h);
                if(copy&&refs.contains("Landroid/graphics/Canvas;.drawRoundRect")&&refs.contains("Landroid/graphics/BitmapShader;.<init>"))add("rearRound",h);
                if(receive&&refs.contains(BITMAP+".prepareToDraw"))add("receive",h);
                if(runnable&&(refs.contains(VIEW+".setImageDrawable")||refs.contains(VIEW+".setImageBitmap"))){
                    add("preview",h);
                    for(String r:refs)if(r.startsWith("view:"))add("view:"+owner,new Hit(owner,r.substring(5),VIEW));
                }
                if(runnable&&refs.contains("Landroid/animation/AnimatorSet;.start")&&refs.contains("Landroid/animation/AnimatorSet;.playTogether"))add("thumbnail",h);
                if(binder&&refs.stream().anyMatch(r->r.endsWith(".asBinder")))add("binder",h);
                if(gate&&refs.contains("setMiHdrInfoFlags")&&refs.contains("HdrInterceptor"))add("gate",h);
                if(refs.contains("strategy"))add("capture",h);
                if(shell&&refs.contains("Landroid/graphics/Canvas;.drawBitmap")&&refs.contains("Landroid/graphics/Canvas;.drawRect")&&hits.containsKey("mask:"+owner))add("shell",h);
            }
        }
        int width(int o){
            if(o==0x18)return 5;
            if(o==0xfa||o==0xfb)return 4;
            if(o==3||o==6||o==9||o==0x14||o==0x17||o==0x1b||(o>=0x24&&o<=0x26)||(o>=0x2a&&o<=0x2c)||(o>=0x6e&&o<=0x72)||(o>=0x74&&o<=0x78)||o==0xfc||o==0xfd)return 3;
            if(o==2||o==5||o==8||o==0x13||o==0x15||o==0x16||o==0x19||o==0x1a||o==0x1c||o==0x1f||o==0x20||o==0x22||o==0x23||o==0x29||(o>=0x2d&&o<=0x3d)||(o>=0x44&&o<=0x6d)||(o>=0x90&&o<=0xaf)||(o>=0xd0&&o<=0xe2)||o>=0xfe)return 2;
            return 1;
        }
    }
}
