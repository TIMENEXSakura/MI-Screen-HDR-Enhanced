package dev.local.miuihdr;

import android.media.*;
import java.util.*;
import static android.media.MediaCodecInfo.CodecProfileLevel.*;

/** Decoder support and software fallbacks must not be mistaken for a hardware encoder. */
final class RecorderCodecs {
    static String label(String id) {
        return switch(id) {
            case "hevc" -> "HEVC (H.265)";
            case "av1" -> "AV1";
            case "avc" -> "H.264";
            case "vvc" -> Lang.pick("H.266（VVC，实验）","H.266 (VVC, experimental)");
            default -> Lang.pick("自动","Auto");
        };
    }
    record Candidate(String id,String name,String mime,int profile,boolean hardware,MediaCodecInfo.CodecCapabilities caps){
        String key(){return (hardware?"hw:":"sw:")+id+":"+name;}
        String title(){return label(id)+" · "+RecorderOptions.vendor(name)+(hardware?Lang.pick(" · 硬件编码"," · Hardware encoder"):Lang.pick(" · 软件编码"," · Software encoder"));}
    }
    static String transferLabel(String value){
        return switch(value){case "pq"->"BT.2020 PQ";case "hlg"->"BT.2020 HLG";default->Lang.pick("自动（优先 PQ）","Auto (prefer PQ)");};
    }
    private static int[] accepted(String id){
        return switch(id){
            case "hevc" -> new int[]{HEVCProfileMain10HDR10,HEVCProfileMain10};
            case "av1" -> new int[]{AV1ProfileMain10HDR10,AV1ProfileMain10};
            case "avc" -> new int[]{AVCProfileHigh10};
            default -> new int[]{1}; // VVC Main 10. Require an accepted PQ input and 10-bit output profile as well.
        };
    }
    static boolean tenBit(String id,int actual){
        for(int p:accepted(id))if(actual==p)return true;
        return false;
    }
    private static int profile(String id,MediaCodecInfo.CodecCapabilities caps){
        for(int p:accepted(id))for(var level:caps.profileLevels)if(p==level.profile)return p;
        return 0;
    }
    private static final class Registry {
        static final List<String> details=new ArrayList<>();
        static final List<Candidate> all=scan();
        static List<Candidate> scan(){
            List<Candidate> list=new ArrayList<>();
            try {
                for(var info:new MediaCodecList(MediaCodecList.ALL_CODECS).getCodecInfos()){
                    if(info.isAlias())continue;
                    boolean hard=info.isHardwareAccelerated()&&!info.isSoftwareOnly();
                    for(String mime:info.getSupportedTypes()){
                        if(!mime.startsWith("video/"))continue;
                        String kind=(hard?Lang.pick("硬件","Hardware"):Lang.pick("软件","Software"))+(info.isEncoder()?Lang.pick("编码"," encoder"):Lang.pick("解码"," decoder"));
                        details.add(kind+" · "+RecorderOptions.vendor(info.getCanonicalName())+" · "+mime.substring(6)+"\n"+info.getName());
                        if(!info.isEncoder())continue;
                        String id=switch(mime){
                            case "video/hevc" -> "hevc";
                            case "video/av01" -> "av1";
                            case "video/avc" -> "avc";
                            case "video/vvc","video/h266" -> "vvc";
                            default -> "";
                        };
                        if(id.isEmpty())continue;
                        try{
                            var caps=info.getCapabilitiesForType(mime);
                            if(Arrays.stream(caps.colorFormats).noneMatch(x->x==MediaCodecInfo.CodecCapabilities.COLOR_FormatSurface))continue;
                            list.add(new Candidate(id,info.getName(),mime,profile(id,caps),hard,caps));
                        }catch(RuntimeException ignored){}
                    }
                }
            }catch(RuntimeException ignored){}
            return List.copyOf(list);
        }
    }
    static List<String> inventory(){
        List<String> copy=new ArrayList<>(Registry.details);Collections.sort(copy);return copy;
    }
    private static int order(Candidate c){
        if(!c.hardware)return 20;
        if(c.name.equals("c2.qti.hevc.encoder.hdr"))return 0;
        if(c.id.equals("hevc")&&c.name.endsWith(".hdr"))return 1;
        return 2+RecorderOptions.CODECS.indexOf(c.id);
    }
    static List<Candidate> candidates(String selected,boolean hdr){
        List<Candidate> result=new ArrayList<>();
        for(Candidate c:Registry.all){
            if(hdr&&c.profile==0)continue;
            if(selected.equals("auto")?c.hardware&&!c.id.equals("vvc"):c.key().equals(selected))result.add(c);
        }
        result.sort(Comparator.comparingInt(RecorderCodecs::order));return result;
    }
    static Map<String,String> options(boolean hdr){
        Map<String,String> rows=new LinkedHashMap<>();
        rows.put("auto",hdr?Lang.pick("自动（优先使用 HEVC 硬件编码）","Auto (prefer HEVC hardware)"):Lang.pick("跟随系统","System default"));
        List<Candidate> list=new ArrayList<>(Registry.all);
        list.sort(Comparator.comparingInt(RecorderCodecs::order));
        for(Candidate c:list)if(!hdr||c.profile!=0)rows.put(c.key(),c.title()+"\n"+c.name);
        for(String id:RecorderOptions.CODECS){
            if(id.equals("auto"))continue;
            boolean present=list.stream().anyMatch(c->c.id.equals(id));
            if(!present||hdr&&list.stream().noneMatch(c->c.id.equals(id)&&c.profile!=0))
                rows.put("none:"+id,label(id)+(present?Lang.pick(" · 不支持 10 位编码"," · No 10-bit encoding"):Lang.pick(" · 本机不支持编码"," · Encoding unavailable")));
        }
        return rows;
    }
    static String description(String key,boolean hdr){
        if(key.equals("auto"))return hdr?Lang.pick("自动（优先使用 HEVC 硬件编码）","Auto (prefer HEVC hardware)"):Lang.pick("跟随系统","System default");
        for(Candidate c:Registry.all)if(key.equals(c.key()))return c.title()+"\n"+c.name;
        return Lang.pick("所选编码器已不可用，请重新选择","Encoder unavailable. Select another.");
    }
}
