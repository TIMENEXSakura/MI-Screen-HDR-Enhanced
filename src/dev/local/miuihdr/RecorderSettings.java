package dev.local.miuihdr;

import android.content.Context;
import android.content.SharedPreferences;
import android.os.Bundle;

/** Both UIs commit through this provider-owned store; active sessions keep a
 * single snapshot of the choices made before their encoder was created. */
final class RecorderSettings {
    static Bundle read(Context context) {
        synchronized(RecorderModuleBridge.class) {
            SharedPreferences p=context.getSharedPreferences("recorder_test",Context.MODE_PRIVATE);
            Bundle reply=RecorderModuleBridge.snapshot();
            reply.putString("backend",p.getString("backend","gles"));
            for(String key:RecorderOptions.PICKS)reply.putString(key,RecorderOptions.pick(key,p.getString(key,"auto")));
            reply.putInt(PcmGain.KEY,PcmGain.validOrZero(p.getInt(PcmGain.KEY,0)));
            reply.putInt(AudioBufferPolicy.BUFFER,AudioBufferPolicy.capacity(p.getInt(AudioBufferPolicy.BUFFER,AudioBufferPolicy.AUTO)));
            reply.putInt(AudioBufferPolicy.BLOCK,AudioBufferPolicy.block(p.getInt(AudioBufferPolicy.BLOCK,AudioBufferPolicy.READ)));
            reply.putInt(RecorderOptions.HS,RecorderOptions.ratio(p.getInt(RecorderOptions.HS,RecorderOptions.DEFAULT_HS)));
            reply.putInt("timeout_ms",p.getInt("timeout_ms",2000));
            reply.putBoolean("timeout_fatal",p.getBoolean("timeout_fatal",false));
            for(String key:RecorderOptions.SWITCHES)reply.putBoolean(key,p.getBoolean(key,RecorderOptions.defaultOn(key)));
            reply.putString(SyncFit.TABLE,p.getString(SyncFit.TABLE,""));
            reply.putLong("settings_revision",p.getLong("revision",0));
            return reply;
        }
    }
    static Bundle write(Context context,Bundle request) {
        synchronized(RecorderModuleBridge.class) {
            if(request==null)throw new IllegalArgumentException(Lang.pick("缺少录屏设置","Missing recording settings"));
            if(RecorderModuleBridge.recording())throw new IllegalStateException(Lang.pick("请先结束录屏，再修改设置","Stop recording before changing settings."));
            SharedPreferences prefs=context.getSharedPreferences("recorder_test",Context.MODE_PRIVATE);
            SharedPreferences.Editor edit=prefs.edit().putLong("revision",prefs.getLong("revision",0)+1);
            if(request.containsKey(PcmGain.KEY)){
                if(!(request.get(PcmGain.KEY) instanceof Integer db)||db!=PcmGain.validOrZero(db))
                    throw new IllegalArgumentException(Lang.pick("录屏增益范围为 -24 到 +12 dB","Set the gain from −24 to +12 dB."));
                edit.putInt(PcmGain.KEY,db);
            }
            if(request.containsKey("backend")) {
                String backend=request.getString("backend","");
                if(!RecorderOptions.validBackend(backend))throw new IllegalArgumentException(Lang.pick("不支持此录屏模式","Unsupported recording mode"));
                edit.putString("backend",backend);
            }
            for(String key:RecorderOptions.PICKS)if(request.containsKey(key)){
                String choice=request.getString(key,"");
                if(!choice.equals(RecorderOptions.pick(key,choice)))throw new IllegalArgumentException(Lang.pick("无效的编码格式","Invalid encoding format"));
                if(choice.startsWith("sw:")&&!request.getBoolean("confirm_cpu"))
                    throw new IllegalArgumentException(Lang.pick("请先确认是否使用软件编码","Confirm software encoding first"));
                edit.putString(key,choice);
            }
            if(request.containsKey(AudioBufferPolicy.BUFFER)||request.containsKey(AudioBufferPolicy.BLOCK)){
                if(!(request.get(AudioBufferPolicy.BUFFER) instanceof Integer frames)
                    ||!(request.get(AudioBufferPolicy.BLOCK) instanceof Integer block)
                    ||!AudioBufferPolicy.validCapacity(frames)||AudioBufferPolicy.block(block)!=block)
                    throw new IllegalArgumentException(Lang.pick("录屏音频缓冲设置无效","Invalid audio buffer"));
                edit.putInt(AudioBufferPolicy.BUFFER,frames).putInt(AudioBufferPolicy.BLOCK,block);
            }
            if(request.containsKey(RecorderOptions.HS)){
                int hs=request.getInt(RecorderOptions.HS,-1);
                if(hs!=RecorderOptions.ratio(hs))throw new IllegalArgumentException(Lang.pick("请选择 1.0 到 8.0 倍之间的亮度比例","Choose a brightness ratio from 1.0 to 8.0."));
                edit.putInt(RecorderOptions.HS,hs);
            }
            if(request.containsKey("timeout_ms")) {
                int wait=request.getInt("timeout_ms",0);
                if(!RecorderOptions.validWait(wait))throw new IllegalArgumentException(Lang.pick("无效的帧等待时间","Invalid frame timeout"));
                edit.putInt("timeout_ms",wait);
            }
            if(request.containsKey("timeout_fatal"))edit.putBoolean("timeout_fatal",request.getBoolean("timeout_fatal"));
            for(String key:RecorderOptions.SWITCHES)if(request.containsKey(key)){
                if(!(request.get(key) instanceof Boolean))throw new IllegalArgumentException(Lang.pick("录屏选项格式不正确","Invalid recording options"));
                edit.putBoolean(key,request.getBoolean(key));
            }
            if(request.getBoolean("advanced_sync")&&request.getBoolean("auto_sync"))
                throw new IllegalArgumentException(Lang.pick("只能选择一种同步方式","Choose only one sync mode."));
            if(request.getBoolean("advanced_sync"))edit.putBoolean("auto_sync",false);
            if(request.getBoolean("auto_sync"))edit.putBoolean("advanced_sync",false);
            if(request.getBoolean("clear_sync"))edit.remove(SyncFit.TABLE);
            if(request.containsKey("sync_key")){
                String key=request.getString("sync_key","");
                if(!key.startsWith(prefs.getString("backend","gles")+"."))throw new IllegalArgumentException(Lang.pick("录屏模式已更改","Recording mode changed."));
                String table=prefs.getString(SyncFit.TABLE,"");
                int base=request.getInt("sync_us",Integer.MIN_VALUE);
                if(request.getBoolean("trim_only")&&base!=SyncFit.baseUs(table,key))
                    throw new IllegalStateException(Lang.pick("校准记录已更改，请重新打开","Calibration changed. Open it again."));
                edit.putString(SyncFit.TABLE,SyncFit.store(table,key,base,request.getInt("sync_delay_ms",0)));
            }
            if(!edit.commit())throw new IllegalStateException(Lang.pick("录屏设置未能保存，请重试","Couldn’t save recording settings. Try again."));
            if(request.getBoolean("clear_sync"))context.getSharedPreferences("sync_markers",Context.MODE_PRIVATE).edit().clear().apply();
            return read(context);
        }
    }
}
