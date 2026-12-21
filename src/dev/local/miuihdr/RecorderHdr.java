package dev.local.miuihdr;

import android.media.*;
import android.os.Bundle;
import android.view.Surface;
import dev.local.recorderlab.NativeBridge;
import java.lang.reflect.Method;
import java.util.*;
import static android.media.MediaFormat.*;

/** Scope every override to Xiaomi's resolved video preparation and lifecycle methods. */
final class RecorderHdr {
    private static final ThreadLocal<RecorderHdr> preparing=new ThreadLocal<>();
    private static final ThreadLocal<Object> lifecycle=new ThreadLocal<>();
    private static final Map<Object,RecorderHdr> owners=Collections.synchronizedMap(new WeakHashMap<>());
    private static boolean displayReady,encoderReady;
    private final boolean vk,hdr;
    private final String transfer;
    private final int hs;
    private final String selected;
    private boolean skipped,attempted,configured,surfaceReturned;
    private MediaFormat format;
    private MediaCodec codec;
    private Surface output;
    private long engine;
    private String result=Lang.pick("正在检查 HDR 编码器","Checking HDR encoders");
    private RecorderHdr(Bundle settings){
        vk="vulkan".equals(settings.getString("backend"));
        hs=RecorderOptions.ratio(settings.getInt(RecorderOptions.HS,20));
        hdr=settings.getBoolean("keep_hdr");
        String key=hdr?RecorderOptions.CODEC:RecorderOptions.SDR_CODEC;
        selected=RecorderOptions.pick(key,settings.getString(key));
        transfer=RecorderOptions.pick(RecorderOptions.TRANSFER,settings.getString(RecorderOptions.TRANSFER));
        result=Lang.pick("正在检查录屏编码器","Checking video encoders");
    }
    private void status(){
        RecorderHook.hdrStatus=(!hdr||displayReady?"":Lang.pick("无法控制屏幕 HDR 显示。","Can’t control HDR display."))+result;
    }
    static void begin(Object owner,Bundle settings){
        RecorderHook.hdrStatus="";
        owners.remove(owner);
        preparing.remove();
        if(settings==null)return;
        RecorderHdr state=new RecorderHdr(settings);
        if(!state.hdr&&state.selected.equals("auto"))return;
        if(state.hdr)owners.put(owner,state);
        preparing.set(state);state.status();
    }
    static void finish(Object owner,boolean failed){
        RecorderHdr state=preparing.get();preparing.remove();
        if(state==null)return;
        if(failed)owners.remove(owner);
        if(state.engine!=0){
            NativeBridge.stop(state.engine);
            if(!state.surfaceReturned)state.output.release();
        }
        if(!failed&&!state.attempted)state.fallback(Lang.pick("此版本的系统录屏不支持手动选择编码器","This recorder does not support manual encoder selection"));
    }
    static long take(Surface output){
        RecorderHdr state=preparing.get();
        if(state==null||state.output!=output||!state.surfaceReturned)return 0;
        long handle=state.engine;state.engine=0;return handle;
    }
    private void fallback(String why){
        result=why+Lang.pick("，本次将按系统设置录制 SDR 视频。",". Recording in SDR with system settings.");status();
        RecorderHook.notifyError(result);
    }
    static void enter(Object owner){if(displayReady&&owners.containsKey(owner))lifecycle.set(owner);}
    static void leave(Object owner,boolean finished){
        lifecycle.remove();
        if(finished)owners.remove(owner);
    }
    static void install(ClassLoader loader,RecorderDex dex){
        try{
            Method toggle=dex.method(loader,"globalHdr",null);
            HookRuntime.add(toggle,new HookRuntime.Callback(){
                @Override protected void before(HookRuntime.Call c){
                    RecorderHdr state=owners.get(lifecycle.get());
                    if(state==null||!displayReady)return;
                    if(Boolean.FALSE.equals(c.args[0])){state.skipped=true;c.setResult(null);}
                    else if(state.skipped){c.setResult(null);state.skipped=false;}
                }
            });
            displayReady=true;
        }catch(Throwable e){HookRuntime.log("Recorder HDR screen switch unavailable: "+e);}
        try{
            dex.unique("hdrFactory",null);
            HookRuntime.add(MediaFormat.class.getDeclaredMethod("createVideoFormat",String.class,int.class,int.class),new HookRuntime.Callback(){
                @Override protected void after(HookRuntime.Call c){
                    RecorderHdr p=preparing.get();
                    if(p!=null&&!p.attempted&&!c.hasThrowable())p.format=(MediaFormat)c.getResult();
                }
            });
            HookRuntime.add(MediaCodec.class.getDeclaredMethod("configure",MediaFormat.class,Surface.class,MediaCrypto.class,int.class),new HookRuntime.Callback(){
                @Override protected void before(HookRuntime.Call c){
                    RecorderHdr p=preparing.get();
                    if(p!=null&&p.codec==c.thisObject&&p.format==c.args[0]&&!p.configured){
                        p.configured=true;c.setResult(null);
                    }
                }
            });
            HookRuntime.add(MediaCodec.class.getDeclaredMethod("createInputSurface"),new HookRuntime.Callback(){
                @Override protected void before(HookRuntime.Call c){
                    RecorderHdr p=preparing.get();
                    if(p!=null&&p.codec==c.thisObject&&p.configured&&!p.surfaceReturned){
                        p.surfaceReturned=true;c.setResult(p.output);
                    }
                }
            });
            HookRuntime.add(MediaCodec.class.getDeclaredMethod("createEncoderByType",String.class),new HookRuntime.Callback(){
                @Override protected void before(HookRuntime.Call c){
                    RecorderHdr p=preparing.get();
                    if(!encoderReady||p==null||p.attempted||p.format==null||!c.args[0].equals(p.format.getString(KEY_MIME)))return;
                    p.attempted=true;
                    try {p.prepare();}catch(Throwable e){HookRuntime.log("HDR setup unavailable: "+e);}
                    if(p.codec!=null)c.setResult(p.codec);
                    else p.fallback(Lang.pick("所选编码器或格式不适用于当前录屏设置","Encoder or format incompatible with current settings"));
                }
            });
            encoderReady=true;
        }catch(Throwable e){HookRuntime.log("Recorder HDR encoder unavailable: "+e);}
    }
    // Prepare the entire HDR path before handing it to Xiaomi. Until then the
    // stock codec and its MediaFormat are untouched and available for fallback.
    private void prepare()throws Exception{
        List<String> transfers=!hdr?List.of("sdr"):transfer.equals("auto")?List.of("pq","hlg"):List.of(transfer);
        var candidates=RecorderCodecs.candidates(selected,hdr);
        for(String mode:transfers)for(var candidate:candidates){
            boolean hlg=mode.equals("hlg");
            int color=hlg?COLOR_TRANSFER_HLG:COLOR_TRANSFER_ST2084;
            MediaFormat request=new MediaFormat(format);
            request.setString(KEY_MIME,candidate.mime());
            if(hdr){
                int profile=candidate.profile();
                if(hlg&&candidate.id().equals("hevc"))profile=MediaCodecInfo.CodecProfileLevel.HEVCProfileMain10;
                if(hlg&&candidate.id().equals("av1"))profile=MediaCodecInfo.CodecProfileLevel.AV1ProfileMain10;
                request.setInteger(KEY_PROFILE,profile);
                request.setInteger(KEY_COLOR_STANDARD,COLOR_STANDARD_BT2020);
                request.setInteger(KEY_COLOR_RANGE,COLOR_RANGE_LIMITED);
                request.setInteger(KEY_COLOR_TRANSFER,color);
            }
            if(!candidate.id().equals("hevc")){
                request.removeKey("video-qp-min");request.removeKey("video-qp-max");
            }
            MediaCodec enc=null;Surface surface=null;long handle=0;
            try{
                if(!candidate.caps().isFormatSupported(request))continue;
                enc=MediaCodec.createByCodecName(candidate.name());
                enc.configure(request,null,null,MediaCodec.CONFIGURE_FLAG_ENCODE);
                surface=enc.createInputSurface();
                if(hdr){
                    MediaFormat actual=enc.getOutputFormat();
                    if(actual.getInteger(KEY_COLOR_STANDARD,-1)!=COLOR_STANDARD_BT2020||
                            actual.getInteger(KEY_COLOR_TRANSFER,-1)!=color||
                            !RecorderCodecs.tenBit(candidate.id(),actual.getInteger(KEY_PROFILE,-1)))continue;
                    handle=NativeBridge.createHdr(surface,request.getInteger(KEY_WIDTH),request.getInteger(KEY_HEIGHT),
                            request.getInteger(KEY_FRAME_RATE),vk,hs,hlg);
                    NativeBridge.configure(handle,false,0);
                }
                result=candidate.title()+" · "+(hdr?Lang.pick("10 位 ","10-bit ")+RecorderCodecs.transferLabel(mode):"SDR")+" · "+candidate.name();status();
                HookRuntime.log("HDR recorder "+result+" HS="+hs);
                output=surface;engine=handle;codec=enc;return;
            }catch(Throwable e){HookRuntime.log("HDR "+candidate.name()+" unavailable: "+e);}
            finally{
                if(codec==null){
                    if(handle!=0)NativeBridge.stop(handle);
                    if(surface!=null)surface.release();
                    if(enc!=null)enc.release();
                }
            }
        }
    }
}
