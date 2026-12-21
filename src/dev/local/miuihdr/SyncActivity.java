package dev.local.miuihdr;

import androidx.activity.ComponentActivity;
import android.content.Intent;
import android.net.Uri;
import android.os.*;
import android.view.*;
import android.widget.*;
import java.util.regex.*;

/** User starts and stops Xiaomi recording. Read only a user-selected short clip. */
public final class SyncActivity extends ComponentActivity implements Choreographer.VsyncCallback {
    private static native boolean begin(int[] marks);
    private static native long position(long expected);
    private static native int end();

    private static final int PICK=31;
    private static final int ACCENT=0xff78e0ce;
    private static final Pattern STATE=Pattern.compile("[|]profile=([a-z0-9.]+) applied=(-?[0-9]+) ");
    private CalibrationUi ui;
    private SyncFit.Estimate estimate;
    private String markerId;
    private int recordedOffset;
    private boolean importing;
    private View patch;
    private String profile="";
    private int previous;
    private long began;
    private boolean running,light,ready,decoding;
    private Thread worker;
    @Override protected void onCreate(Bundle saved){
        super.onCreate(saved);
        getWindow().addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
        // Keep the target in window coordinates, independent of scrolling and insets.
        patch=new View(this);
        patch.setBackgroundColor(0xff1d363d);
        patch.setVisibility(View.GONE);
        ui=new CalibrationUi(this);
        ui.attach();
        int side=Math.round(106*getResources().getDisplayMetrics().density);
        addContentView(patch,new FrameLayout.LayoutParams(side,side,Gravity.CENTER));
        if(saved!=null&&saved.getBoolean("ready")){
            profile=saved.getString("profile","");previous=saved.getInt("previous");
            importing=saved.getBoolean("importing");
            finished();
            if(saved.containsKey("markerId")){
                offer(new SyncFit.Estimate(saved.getInt("residual"),saved.getInt("applied"),
                    saved.getInt("count"),saved.getInt("spread"),saved.getString("details","")),
                    saved.getString("markerId"),saved.getInt("recordedOffset"));
            }
        }else reset("");
    }
    private void reset(String message){
        ready=false;importing=false;estimate=null;
        ui.intro(message);
    }
    void cancelTest(){
        stopTone();reset(Lang.pick("已取消校准。请记得停止系统录屏。","Calibration canceled. Remember to stop recording."));
    }
    void importClip(String key){
        if(!SyncFit.keyOk(key))return;
        profile=key;previous=0;importing=true;
        finished();
    }
    void play(){
        if(running||decoding||ready)return;
        try{
            Bundle b=RecorderModuleBridge.snapshot();
            Matcher m=STATE.matcher(b.getString("audio_status",""));
            if(!"recording".equals(b.getString("recorder_phase"))||!m.find()||!SyncFit.keyOk(m.group(1))){
                reset(Lang.pick("请启用自定义模式，单独录制系统声音或麦克风。开始录屏 1 秒后再试。","Choose Custom sync and record only device audio or the microphone. Wait one second after starting."));return;
            }
            profile=m.group(1);previous=Integer.parseInt(m.group(2));
            System.loadLibrary("syncmarker");
            if(!begin(SyncFit.MS)){reset(Lang.pick("无法播放提示音，请检查音频输出。","Can’t play tones. Check audio output."));return;}
            running=true;light=false;began=SystemClock.elapsedRealtime();
            ui.playing();
            patch.setVisibility(View.VISIBLE);
            Choreographer.getInstance().postVsyncCallback(this);
        }catch(RuntimeException|LinkageError e){stopTone();reset(Lang.pick("校准未能启动，请重试。","Couldn’t start calibration. Try again."));}
    }
    @Override public void onVsync(Choreographer.FrameData data){
        if(!running)return;
        long us=position(data.getPreferredFrameTimeline().getExpectedPresentationTimeNanos());
        if(us==-2||SystemClock.elapsedRealtime()-began>17000){
            stopTone();reset(Lang.pick("音频输出中断。请停止录屏，确认设备连接后重试。","Audio interrupted. Stop recording, check your connection and try again."));return;
        }
        if(us>=14200000){
            stopTone();
            finished();return;
        }
        boolean next=false;int count=0;
        for(int ms:SyncFit.MS)if(us>=ms*1000L){count++;next=us<ms*1000L+150000;}
        if(next!=light){
            patch.setBackgroundColor(next?ACCENT:0xff1d363d);
            if(next)ui.progress(count);
            light=next;
        }
        Choreographer.getInstance().postVsyncCallback(this);
    }
    private int stopTone(){
        if(!running)return 0;
        running=false;Choreographer.getInstance().removeVsyncCallback(this);
        patch.setBackgroundColor(0xff1d363d);
        patch.setVisibility(View.GONE);
        return end();
    }
    private void finished(){
        ready=true;decoding=false;estimate=null;
        ui.selectClip(profile,importing);
    }
    private static Intent videoIntent(String action){
        return new Intent(action).addCategory(Intent.CATEGORY_OPENABLE).setType("video/*")
            .putExtra(Intent.EXTRA_ALLOW_MULTIPLE,false);
    }
    private static Intent galleryIntent(){
        return videoIntent(Intent.ACTION_GET_CONTENT).setPackage("com.miui.gallery");
    }
    boolean hasGallery(){
        return galleryIntent().resolveActivity(getPackageManager())!=null;
    }
    boolean canPick(){
        if(!ready||decoding)return false;
        if(RecorderModuleBridge.recording()){ui.error(Lang.pick("请先停止录屏，等视频保存后再选择。","Stop recording and wait for the video to save."));return false;}
        return true;
    }
    void pickGallery(){openVideo(galleryIntent(),Lang.pick("无法打开小米相册，请改用系统文件。","Can’t open Xiaomi Gallery. Try Files."));}
    void pickDocument(){openVideo(videoIntent(Intent.ACTION_OPEN_DOCUMENT),Lang.pick("无法打开系统文件，请尝试其他应用。","Can’t open Files. Try another app."));}
    void pickOther(){
        openVideo(Intent.createChooser(videoIntent(Intent.ACTION_GET_CONTENT),Lang.pick("选择应用","Choose app")),Lang.pick("没有可用的视频选择应用。","No app can select videos."));
    }
    private void openVideo(Intent intent,String message){
        if(!canPick())return;
        ui.error("");
        try{startActivityForResult(intent,PICK);}
        catch(android.content.ActivityNotFoundException|SecurityException e){ui.error(message);}
    }
    private static Uri singleVideo(Intent data){
        if(data==null)return null;
        android.content.ClipData clips=data.getClipData();
        if(clips!=null&&clips.getItemCount()>1)return null;
        if(data.getData()!=null)return data.getData();
        return clips!=null&&clips.getItemCount()==1?clips.getItemAt(0).getUri():null;
    }
    @Override protected void onActivityResult(int request,int result,Intent data){
        super.onActivityResult(request,result,data);
        if(request!=PICK||result!=RESULT_OK||!ready||decoding)return;
        Uri uri=singleVideo(data);
        if(uri==null||!"content".equals(uri.getScheme())){
            ui.error(Lang.pick("无法读取所选视频，请通过系统文件选择一段录屏。","Can’t read this video. Select a recording in Files."));return;
        }
        decoding=true;estimate=null;ui.analyzing();
        worker=new Thread(()->{
            try{
                android.os.Process.setThreadPriority(android.os.Process.THREAD_PRIORITY_BACKGROUND);
                SyncFit.Estimate raw=SyncDecoder.analyze(this,uri,0);
                String id="markers."+profile+"."+java.util.UUID.nameUUIDFromBytes(
                    raw.details().getBytes(java.nio.charset.StandardCharsets.UTF_8));
                int recordedBase=getSharedPreferences("sync_markers",MODE_PRIVATE).getInt(id,previous);
                SyncFit.Estimate fit=raw.withBase(recordedBase);
                runOnUiThread(()->{if(!isDestroyed()&&!isFinishing())offer(fit,id,recordedBase);});
            }catch(Exception e){
                runOnUiThread(()->{
                    if(isDestroyed()||isFinishing())return;
                    finished();ui.error(e instanceof IllegalArgumentException&&e.getMessage()!=null&&e.getMessage().matches(".*[一-龥].*")?e.getMessage():Lang.pick("请重新选择刚录制的校准视频。","Select the calibration video you just recorded."));
                });
            }
        },"sync-clip");worker.start();
    }
    private void offer(SyncFit.Estimate result,String id,int recordedBase){
        decoding=false;estimate=result;markerId=id;recordedOffset=recordedBase;
        ui.result(profile,result);
    }
    void save(int delayMs){
        if(estimate!=null&&!decoding)commitAdjustment(profile,estimate.applied(),delayMs,false);
    }
    void adjust(String key,int base,int delayMs){
        if(!running&&!decoding&&!ready)commitAdjustment(key,base,delayMs,true);
    }
    private void commitAdjustment(String key,int base,int delayMs,boolean trimOnly){
        try{
            Bundle b=new Bundle();b.putString("sync_key",key);b.putInt("sync_us",base);
            b.putInt("sync_delay_ms",delayMs);b.putBoolean("trim_only",trimOnly);
            RecorderCommunication.save(this,b);
            if(!trimOnly)getSharedPreferences("sync_markers",MODE_PRIVATE).edit().putInt(markerId,recordedOffset).apply();
            Toast.makeText(this,Lang.pick("校准结果已保存","Calibration saved"),Toast.LENGTH_SHORT).show();finish();
        }catch(RuntimeException e){ui.error(Lang.pick("保存失败。请先停止录屏，并确认录屏模式与校准时一致。","Stop recording and select the mode used for calibration before saving."));}
    }
    @Override protected void onSaveInstanceState(Bundle b){
        super.onSaveInstanceState(b);b.putBoolean("ready",ready);b.putInt("previous",previous);b.putString("profile",profile);
        b.putBoolean("importing",importing);
        if(estimate!=null){
            b.putString("markerId",markerId);b.putInt("recordedOffset",recordedOffset);
            b.putInt("residual",estimate.residual());b.putInt("applied",estimate.applied());
            b.putInt("count",estimate.count());b.putInt("spread",estimate.spread());b.putString("details",estimate.details());
        }
    }
    @Override protected void onPause(){
        if(running){stopTone();reset(Lang.pick("校准已中断。请停止录屏后重试。","Calibration interrupted. Stop recording and try again."));}
        super.onPause();
    }
    @Override protected void onDestroy(){
        stopTone();if(worker!=null)worker.interrupt();super.onDestroy();
    }
}
