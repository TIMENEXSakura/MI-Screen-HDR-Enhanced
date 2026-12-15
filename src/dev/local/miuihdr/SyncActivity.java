package dev.local.miuihdr;

import android.app.Activity;
import android.content.Intent;
import android.content.res.ColorStateList;
import android.graphics.*;
import android.net.Uri;
import android.os.*;
import android.view.*;
import android.widget.*;
import java.util.regex.*;

/** User starts and stops Xiaomi recording. Read only a user-selected short clip. */
public final class SyncActivity extends Activity implements Choreographer.VsyncCallback {
    private static native boolean begin(int[] marks);
    private static native long position(long expected);
    private static native int end();

    private static final int PICK=31;
    private static final int BG=0xff10171c, FG=0xffe3edf2, ACCENT=0xff78e0ce;
    private static final Pattern STATE=Pattern.compile("[|]profile=([a-z0-9.]+) applied=(-?[0-9]+) ");
    private TextView title,body;
    private Button action,details;
    private View patch;
    private String profile="";
    private int previous;
    private long began;
    private boolean running,light,ready,decoding;
    private Thread worker;
    private int dp(float n){return Math.round(n*getResources().getDisplayMetrics().density);}
    private TextView text(int size,int color){
        TextView t=new TextView(this);t.setTextColor(color);t.setTextSize(size);
        t.setGravity(Gravity.CENTER);t.setPadding(dp(18),dp(8),dp(18),dp(8));return t;
    }
    private FrameLayout.LayoutParams place(int w,int h,int gravity){
        return new FrameLayout.LayoutParams(w,h,gravity);
    }
    @Override protected void onCreate(Bundle saved){
        super.onCreate(saved);
        getWindow().addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
        FrameLayout page=new FrameLayout(this);page.setBackgroundColor(BG);
        title=text(23,FG);body=text(16,0xffb8cbd4);
        LinearLayout heading=new LinearLayout(this);heading.setOrientation(LinearLayout.VERTICAL);
        heading.addView(title);heading.addView(body);
        FrameLayout.LayoutParams top=place(-1,-2,Gravity.TOP);
        top.topMargin=dp(58);page.addView(heading,top);
        patch=new View(this);patch.setBackgroundColor(0xff1d363d);
        page.addView(patch,place(dp(106),dp(106),Gravity.CENTER));
        action=new Button(this);action.setTextSize(16);action.setTextColor(BG);
        action.setBackgroundTintList(ColorStateList.valueOf(ACCENT));
        FrameLayout.LayoutParams bottom=place(-1,dp(58),Gravity.BOTTOM);
        bottom.setMargins(dp(30),0,dp(30),dp(64));page.addView(action,bottom);
        details=new Button(this);
        details.setText("查看每组时间");details.setTextColor(ACCENT);
        details.setBackgroundColor(Color.TRANSPARENT);details.setVisibility(View.GONE);
        FrameLayout.LayoutParams extra=place(-2,dp(50),Gravity.BOTTOM|Gravity.CENTER_HORIZONTAL);
        extra.bottomMargin=dp(128);page.addView(details,extra);
        setContentView(page);
        if(saved!=null&&saved.getBoolean("ready")){
            profile=saved.getString("profile","");previous=saved.getInt("previous");finished();
        }else reset("将录屏声音设为「系统声音」，从控制中心开始录屏，再点下方按钮。画面会亮起 10 次，并播放短提示音。");
    }
    private void reset(String message){
        ready=false;title.setText("高级校准");body.setText(message);
        Bundle s=RecorderCommunication.current();
        String backend=s.getString("backend","gles");
        String[] entries=s.getString(SyncFit.TABLE,"").split(",");
        java.util.ArrayList<String> keys=new java.util.ArrayList<>();
        for(String entry:entries){
            String key=entry.split("=",2)[0];
            if(SyncFit.keyOk(key)&&key.startsWith(backend+"."))keys.add(key);
        }
        if(!keys.isEmpty()){
            details.setVisibility(View.VISIBLE);
            details.setText("使用已有校准录像");
            details.setOnClickListener(v->{
                String[] names=new String[keys.size()];
                for(int i=0;i<names.length;i++){
                    String k=keys.get(i);
                    int us=SyncFit.find(s.getString(SyncFit.TABLE,""),k);
                    names[i]=RecorderOptions.label(backend)+" · "+k.split("[.]")[1]+" 帧 · "+SyncFit.label(us);
                }
                new android.app.AlertDialog.Builder(this).setTitle("选择录像对应的配置")
                    .setItems(names,(dialog,index)->{
                        profile=keys.get(index);
                        previous=0;
                        finished();
                        title.setText("使用已有校准录像");
                        body.setText("请选择还没叠加偏移的测试录像。重新导入同一段视频不会重复累加。");
                        action.setText("选择校准录像");
                    }).setNegativeButton("取消",null).show();
            });
        }
        action.setEnabled(true);action.setText("已开始录屏，播放提示音");
        action.setOnClickListener(v->play());
    }
    private void play(){
        try{
            Bundle b=RecorderModuleBridge.snapshot();
            Matcher m=STATE.matcher(b.getString("audio_status",""));
            if(!"recording".equals(b.getString("recorder_phase"))||!m.find()||!SyncFit.keyOk(m.group(1))){
                reset("未检测到系统内录。请选择高级校准和系统声音，在录屏开始约一秒后重试。");return;
            }
            profile=m.group(1);previous=Integer.parseInt(m.group(2));
            details.setVisibility(View.GONE);
            System.loadLibrary("syncmarker");
            if(!begin(SyncFit.MS)){reset("无法播放提示音，请检查音频输出。");return;}
            running=true;light=false;began=SystemClock.elapsedRealtime();
            title.setText("正在校准");body.setText("每次方格亮起时会播放一声 1000 Hz 提示音，约 15 秒后结束。");
            action.setText("取消");action.setOnClickListener(v->{stopTone();reset("已取消。请先停止系统录屏。");});
            Choreographer.getInstance().postVsyncCallback(this);
        }catch(RuntimeException|LinkageError e){stopTone();reset("校准未能启动，请重试。");}
    }
    @Override public void onVsync(Choreographer.FrameData data){
        if(!running)return;
        long us=position(data.getPreferredFrameTimeline().getExpectedPresentationTimeNanos());
        if(us==-2||SystemClock.elapsedRealtime()-began>17000){
            stopTone();reset("音频输出中断。请停止录屏，确认设备连接后重试。");return;
        }
        if(us>=14200000){
            stopTone();
            finished();return;
        }
        boolean next=false;int count=0;
        for(int ms:SyncFit.MS)if(us>=ms*1000L){count++;next=us<ms*1000L+150000;}
        if(next!=light){
            patch.setBackgroundColor(next?ACCENT:0xff1d363d);
            if(next)title.setText("正在校准  "+count+" / 10");
            light=next;
        }
        Choreographer.getInstance().postVsyncCallback(this);
    }
    private int stopTone(){
        if(!running)return 0;
        running=false;Choreographer.getInstance().removeVsyncCallback(this);
        patch.setBackgroundColor(0xff1d363d);
        return end();
    }
    private void finished(){
        details.setVisibility(View.GONE);ready=true;decoding=false;title.setText("提示音已播放完毕");
        body.setText("请停止系统录屏，选择刚录好的视频。只在本机分析这段视频，校准完成后可自行删除。");
        action.setEnabled(true);action.setText("选择刚才的录屏");
        action.setOnClickListener(v->{
            if(RecorderModuleBridge.recording()){body.setText("请先停止录屏，等待视频保存。");return;}
            try{startActivityForResult(new Intent(Intent.ACTION_OPEN_DOCUMENT).addCategory(Intent.CATEGORY_OPENABLE).setType("video/*"),PICK);}
            catch(Exception e){body.setText("无法打开系统文件选择器。");}
        });
    }
    @Override protected void onActivityResult(int request,int result,Intent data){
        super.onActivityResult(request,result,data);
        if(request!=PICK||result!=RESULT_OK||data==null||data.getData()==null||!ready||decoding)return;
        Uri uri=data.getData();
        if(!"content".equals(uri.getScheme()))return;
        decoding=true;action.setEnabled(false);title.setText("正在测量音画偏差");body.setText("逐帧查找方格亮起的时刻，匹配前后 200 毫秒内的 1000 Hz 提示音。");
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
                    finished();title.setText("未能校准");body.setText(e instanceof IllegalArgumentException&&e.getMessage()!=null&&e.getMessage().matches(".*[一-龥].*")?e.getMessage():"请重新选择刚录制的校准视频。");
                });
            }
        },"sync-clip");worker.start();
    }
    private void offer(SyncFit.Estimate result,String id,int recordedBase){
        decoding=false;title.setText("已匹配 "+result.count()+" 组提示音");
        String label=result.residual()==0?"声音与画面同步":("声音比画面"+(result.residual()>0?"晚":"早")+" "+SyncFit.label(result.residual()));
        body.setText(label+"（中位数）。保存后在普通同步基础上再"+
            (result.applied()<0?"延后 ":"提前 ")+SyncFit.label(result.applied())+"。只需校准一次。");
        details.setVisibility(View.VISIBLE);
        details.setOnClickListener(v->new android.app.AlertDialog.Builder(this)
            .setTitle("音画偏差明细").setMessage(result.details()+"\n正数表示声音晚，负数表示声音早。")
            .setPositiveButton("关闭",null).show());
        action.setEnabled(true);action.setText("保存校准结果");
        action.setOnClickListener(v->{
            try{
                Bundle b=new Bundle();b.putString("sync_key",profile);b.putInt("sync_us",result.applied());
                RecorderCommunication.save(this,b);
                getSharedPreferences("sync_markers",MODE_PRIVATE).edit().putInt(id,recordedBase).apply();
                Toast.makeText(this,"校准结果已保存",Toast.LENGTH_SHORT).show();finish();
            }catch(RuntimeException e){body.setText("保存失败，请确认录屏已停止，且录屏模式没有变化。");}
        });
    }
    @Override protected void onSaveInstanceState(Bundle b){
        super.onSaveInstanceState(b);b.putBoolean("ready",ready);b.putInt("previous",previous);b.putString("profile",profile);
    }
    @Override protected void onPause(){
        if(running){stopTone();reset("校准已中断。请停止录屏后重试。");}
        super.onPause();
    }
    @Override protected void onDestroy(){
        stopTone();if(worker!=null)worker.interrupt();super.onDestroy();
    }
}
