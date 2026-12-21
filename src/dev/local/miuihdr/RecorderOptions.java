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
        if(parts.length<=i)return Lang.pick("未知","Unknown");
        return switch(parts[i]){
            case "qti","qcom","qualcomm" -> Lang.pick("高通","Qualcomm");
            case "mtk","mediatek" -> Lang.pick("联发科","MediaTek");
            case "mi","xiaomi","miui" -> Lang.pick("小米","Xiaomi");
            case "oppo" -> "OPPO";
            case "oplus" -> "OPLUS";
            case "android" -> "Google / Android";
            case "google" -> "Google";
            case "exynos","sec","samsung" -> Lang.pick("三星","Samsung");
            case "hisi","hisilicon" -> Lang.pick("海思","HiSilicon");
            case "sprd","unisoc" -> Lang.pick("紫光展锐","Unisoc");
            default -> Lang.pick("未知","Unknown");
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
            case "default" -> Lang.pick("系统默认","System default");
            case "idle" -> Lang.pick("未录制","Idle");
            default -> Lang.pick("未知","Unknown");
        };
    }
    static boolean validBackend(String mode) {return "gles".equals(mode)||"vulkan".equals(mode);}
    static boolean validWait(int ms) {return ms==500||ms==1000||ms==2000||ms==5000||ms==10000;}
    static boolean recording(String phase) {return "recording".equals(phase)||"prepared".equals(phase);}
    static String waitLabel(int ms) {return ms==500?Lang.pick("0.5 秒","0.5 seconds"):(ms/1000)+Lang.pick(" 秒"," s");}
}
