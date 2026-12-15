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
            case "vvc" -> "H.266 / VVC（实验）";
            default -> "自动";
        };
    }
    record Candidate(String id,String name,String mime,int profile,boolean hardware,MediaCodecInfo.CodecCapabilities caps){}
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
        static final List<Candidate> all=scan();
        static List<Candidate> scan(){
            List<Candidate> list=new ArrayList<>();
            try {
                for(var info:new MediaCodecList(MediaCodecList.ALL_CODECS).getCodecInfos()){
                    if(!info.isEncoder()||info.isAlias())continue;
                    for(String mime:info.getSupportedTypes()){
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
                            list.add(new Candidate(id,info.getName(),mime,profile(id,caps),info.isHardwareAccelerated(),caps));
                        }catch(RuntimeException ignored){}
                    }
                }
            }catch(RuntimeException ignored){}
            return List.copyOf(list);
        }
    }
    static List<Candidate> candidates(String selected){
        List<Candidate> result=new ArrayList<>();
        for(String key:"auto".equals(selected)?List.of("hevc","av1","avc"):List.of(selected)){
            for(Candidate item:Registry.all)
                if(item.id.equals(key)&&item.profile!=0&&(item.hardware||"av1".equals(selected)))result.add(item);
        }
        result.sort(Comparator.comparingInt(c->c.name.equals("c2.qti.hevc.encoder.hdr")&&c.hardware?0:c.hardware?1:2));
        return result;
    }
    static String reason(String id){
        if(id.equals("auto"))return "";
        if(!candidates(id).isEmpty())return "";
        return Registry.all.stream().anyMatch(c->c.id.equals(id)&&c.hardware)?"无 10 位支持":"无硬件编码器";
    }
    static String option(String id){
        String reason=reason(id);
        if(!reason.isEmpty())return label(id)+" · "+reason;
        if(id.equals("av1")&&!candidates(id).get(0).hardware)return "AV1 · 软件编码，负载高";
        return label(id);
    }
}
