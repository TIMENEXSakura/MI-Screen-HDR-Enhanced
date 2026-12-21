package dev.local.miuihdr;

import java.io.*;
import java.nio.file.*;
import java.util.*;
import java.util.zip.*;

/** Version codes are local to a module. Never compare them to the APK code. */
final class ModuleCatalog {
    static final String HDR="mi_screen_hdr_enhanced", AUDIO="mi_recorder_submix";
    static String asset(String id){
        if(HDR.equals(id))return "assets/mount-template.zip";
        if(AUDIO.equals(id))return "assets/submix-template.zip";
        throw new IllegalArgumentException("未知模块");
    }
    static final class Version {
        final String name;
        final int code;
        Version(String name,String code)throws IOException {
            if(!name.matches("[A-Za-z0-9][A-Za-z0-9._+-]{0,63}")||!code.matches("[1-9][0-9]{0,8}"))
                throw new IOException("模块版本信息异常");
            this.name=name; this.code=Integer.parseInt(code);
        }
        String label(){return name+" · "+code;}
    }
    static Version read(String id,InputStream input)throws IOException{
        Properties p=new Properties();p.load(input);
        if(!id.equals(p.getProperty("id")))throw new IOException("模块标识不匹配");
        return new Version(p.getProperty("version",""),p.getProperty("versionCode",""));
    }
    static Version bundled(ZipFile apk,String id)throws IOException{
        ZipEntry entry=apk.getEntry(asset(id));
        if(entry==null)throw new IOException("缺少内置模块");
        try(ZipInputStream zip=new ZipInputStream(apk.getInputStream(entry))){
            ZipEntry file;
            while((file=zip.getNextEntry())!=null)
                if(file.getName().equals("module.prop"))return read(id,zip);
        }
        throw new IOException("内置模块缺少版本信息");
    }
    static final class Report {
        final String id;
        final Version bundled;
        Version current,pending;
        String state="absent", via="",pendingVia="";
        boolean error;
        Report(String id,Version bundled){this.id=id;this.bundled=bundled;}
        int newest(){return Math.max(current==null?0:current.code,pending==null?0:pending.code);}
        boolean blocked(){return "removing".equals(state)||"disabled".equals(state)||error;}
        boolean canUpdate(){return !blocked()&&newest()<bundled.code;}
    }
    static Report parse(String id,Version bundled,String nonce,String lines)throws IOException{
        Report r=new Report(id,bundled);
        boolean end=false;
        for(String line:lines.split("\\r?\\n")){
            if(!line.startsWith(nonce+"|"+id+"|"))continue;
            String[] f=line.split("\\|",-1);
            if(end)throw new IOException("重复的模块回复");
            if(f.length==3&&f[2].equals("end")){end=true;continue;}
            if(f.length==3&&f[2].equals("error")){r.error=true;continue;}
            if(f.length!=7||!f[6].matches("metadata|legacy|reply"))throw new IOException("无法校验模块回复");
            Version v=new Version(f[3],f[4]);
            if(f[2].equals("current")&&r.current==null&&f[5].matches("ready|hal_loaded|installed|waiting|prepared|stale|failed|reboot|disabled|removing")){
                r.current=v;r.state=f[5];r.via=f[6];
            }else if(f[2].equals("pending")&&r.pending==null&&f[5].equals("reboot")){
                r.pending=v;r.pendingVia=f[6];
            }else throw new IOException("模块回复状态异常");
        }
        if(!end)throw new IOException("模块查询未完成，请检查 Root 授权");
        return r;
    }
    static void checkInstall(Path base,String id,Version target)throws IOException{
        asset(id);
        for(String tree:List.of("modules","modules_update")){
            Path folder=base.resolve(tree).resolve(id);
            if(Files.exists(folder.resolve("remove"))||Files.exists(folder.resolve("disable")))
                throw new IOException("请先在 Root 管理器中恢复模块或完成移除");
            Path prop=folder.resolve("module.prop");
            if(!Files.exists(prop))continue;
            try(InputStream input=Files.newInputStream(prop)){
                Version found=read(id,input);
                if(found.code>target.code)throw new IOException("已有更高版本，已停止降级");
            }
        }
    }
}
