package dev.local.miuihdr;

/** Shared values for both settings surfaces. Protocol keys stay stable. */
final class RecorderOptions {
    static final java.util.List<String> SWITCHES=java.util.List.of("mp4_edit_list","audio_sync","efficient_video","auto_sync","advanced_sync","keep_hdr","fixed_fps","stereo_playback","stereo_mic");
    static final String CODEC="hdr_codec";
    static final java.util.List<String> CODECS=java.util.List.of("auto","hevc","av1","avc","vvc");
    static final String SDR_CODEC="sdr_codec", TRANSFER="hdr_transfer";
    static final java.util.List<String> PICKS=java.util.List.of(CODEC,SDR_CODEC,TRANSFER);
    static String pick(String key,String value){
        if(value==null)return "auto";
        if(TRANSFER.equals(key))return value.equals("hlg")||value.equals("pq")?value:"auto";
        if(value.matches("(hw|sw):(av1|hevc|avc|vvc):[a-zA-Z0-9_.-]{1,160}"))return value;
        return "auto";
    }
    static String vendor(String name){
        String[] parts=name.toLowerCase(java.util.Locale.ROOT).split("[._-]");
        int i=parts.length>1&&(parts[0].equals("c2")||parts[0].equals("omx"))?1:0;
        if(parts.length<=i)return "未知";
        return switch(parts[i]){
            case "qti","qcom","qualcomm" -> "高通";
            case "mtk","mediatek" -> "联发科";
            case "mi","xiaomi","miui" -> "小米";
            case "oppo" -> "OPPO";
            case "oplus" -> "OPLUS";
            case "android" -> "Google / Android";
            case "google" -> "Google";
            case "exynos","sec","samsung" -> "三星";
            case "hisi","hisilicon" -> "海思";
            case "sprd","unisoc" -> "紫光展锐";
            default -> "未知";
        };
    }
    static final String HS="hs_ratio_tenths";
    static final int DEFAULT_HS=20;
    static int ratio(int value){return value>=10&&value<=80?value:DEFAULT_HS;}
    static boolean defaultOn(String key){return "stereo_playback".equals(key)||"fixed_fps".equals(key)||"audio_sync".equals(key)||"efficient_video".equals(key);}
    static String label(String value) {
        return switch(value) {
            case "gles" -> "OpenGL ES";
            case "vulkan" -> "Vulkan";
            case "default" -> "系统默认";
            case "idle" -> "未录制";
            default -> "未知";
        };
    }
    static boolean validBackend(String mode) {return "gles".equals(mode)||"vulkan".equals(mode);}
    static boolean validWait(int ms) {return ms==500||ms==1000||ms==2000||ms==5000||ms==10000;}
    static boolean recording(String phase) {return "recording".equals(phase)||"prepared".equals(phase);}
    static String waitLabel(int ms) {return ms==500?"0.5 秒":(ms/1000)+" 秒";}
}
