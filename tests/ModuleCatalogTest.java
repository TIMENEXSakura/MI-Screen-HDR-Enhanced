package dev.local.miuihdr;

import java.nio.file.*;
import java.io.IOException;
import java.util.zip.ZipFile;

public class ModuleCatalogTest {
    static void check(boolean ok){if(!ok)throw new AssertionError();}
    public static void main(String[] args)throws Exception{
        String h=ModuleCatalog.HDR,a=ModuleCatalog.AUDIO,n="test";
        ModuleCatalog.Version hdr,audio;
        try(ZipFile apk=new ZipFile(args[0])){
            hdr=ModuleCatalog.bundled(apk,h);audio=ModuleCatalog.bundled(apk,a);
        }
        String live=n+"|"+h+"|current|1.6.4|173|ready|legacy\n";
        String pending=n+"|"+a+"|pending|1.1|2|reboot|metadata\n";
        String endh=n+"|"+h+"|end\n",enda=n+"|"+a+"|end\n";
        String both=live+endh+pending+enda;
        var r=ModuleCatalog.parse(h,hdr,n,both);
        var s=ModuleCatalog.parse(a,audio,n,both);
        String audioLive=n+"|"+a+"|current|2.4|8|hal_loaded|reply\n";
        for(int flags=0;flags<4;flags++){
            String response=((flags&1)!=0?live:"")+endh+((flags&2)!=0?audioLive:"")+enda;
            check(ModuleCatalog.parse(h,hdr,n,response).active()==((flags&1)!=0));
            check(ModuleCatalog.parse(a,audio,n,response).active()==((flags&2)!=0));
        }
        check(!s.active());
        check(ModuleCatalog.parse(a,audio,n,audioLive+pending+enda).active());
        check(!ModuleCatalog.parse(a,audio,n,audioLive+n+"|"+a+"|error\n"+enda).active());
        check(!ModuleCatalog.parse(a,audio,n,audioLive.replace("hal_loaded","ready")+enda).active());
        check(!ModuleCatalog.parse(h,hdr,n,live.replace("ready","hal_loaded")+endh).active());
        for(String inactive:new String[]{"waiting","prepared","reboot","disabled","removing","stale","failed","installed"}){
            check(!ModuleCatalog.parse(h,hdr,n,live.replace("ready",inactive)+endh).active());
            check(!ModuleCatalog.parse(a,audio,n,audioLive.replace("hal_loaded",inactive)+enda).active());
        }
        System.out.println("PASS independent screenshot and recording activation; unverified states stay off");
        check(r.current.code==173&&r.pending==null&&r.canUpdate());
        check(s.current==null&&s.pending.code==2&&s.canUpdate());
        check(ModuleCatalog.parse(a,audio,n,pending.replace("1.1|2","1.2|3")+enda).canUpdate());
        check(!ModuleCatalog.parse(a,audio,n,pending.replace("1.1|2","2.4|8")+enda).canUpdate());
        check(!ModuleCatalog.parse(h,hdr,n,live.replace("173","999")+endh).canUpdate());
        check(!ModuleCatalog.parse(h,hdr,n,live.replace("ready","disabled")+endh).canUpdate());
        check(!ModuleCatalog.parse(a,audio,n,n+"|"+a+"|error\n"+enda).canUpdate());
        check(ModuleCatalog.parse(h,hdr,n,endh).canUpdate());
        for(String invalid:new String[]{live+live+endh,live,live.replace("173","-1")+endh,both.replace("test","old")}){
            try{ModuleCatalog.parse(h,hdr,n,invalid);throw new AssertionError();}catch(IOException expected){}
        }
        Path base=Files.createTempDirectory("module-test");
        Path folder=Files.createDirectories(base.resolve("modules_update").resolve(a));
        Files.writeString(folder.resolve("module.prop"),"id="+a+"\nversion=2.0\nversionCode=888\n");
        ModuleCatalog.checkInstall(base,h,hdr);
        try{ModuleCatalog.checkInstall(base,a,audio);throw new AssertionError();}catch(IOException expected){}
        System.out.println("PASS independent module versions, staged updates, malformed replies and downgrade guard");
    }
}
