package dev.local.miuihdr;
import android.app.Application;
import android.content.*;
import android.net.Uri;
import android.os.Bundle;
import java.util.*;
public class RecorderColdStartTest {
 static class Store implements SharedPreferences, SharedPreferences.Editor {
  final Map<String,Object> m=new HashMap<>(); int writes;
  public boolean contains(String k){return m.containsKey(k);} public String getString(String k,String d){return (String)m.getOrDefault(k,d);}
  public int getInt(String k,int d){return (Integer)m.getOrDefault(k,d);} public boolean getBoolean(String k,boolean d){return (Boolean)m.getOrDefault(k,d);}
  public long getLong(String k,long d){return (Long)m.getOrDefault(k,d);} public Editor edit(){return this;}
  public Editor putString(String k,String v){m.put(k,v);return this;} public Editor putInt(String k,int v){m.put(k,v);return this;}
  public Editor putBoolean(String k,boolean v){m.put(k,v);return this;} public Editor putLong(String k,long v){m.put(k,v);return this;}
  public Editor remove(String k){m.remove(k);return this;} public Editor clear(){m.clear();return this;} public void apply(){commit();}
  public boolean commit(){writes++;return true;}
 }
 static class MockContext extends Context {
  final Map<String,Store> stores=new HashMap<>(); Bundle reply; RuntimeException failure;volatile java.util.concurrent.CountDownLatch hold;String pkg="com.miui.screenrecorder";
  public String getPackageName(){return pkg;}public SharedPreferences getSharedPreferences(String n,int m){return stores.computeIfAbsent(n,k->new Store());}
  public ContentResolver getContentResolver(){return new ContentResolver(){public Bundle call(Uri u,String m,String a,Bundle x){if(hold!=null)try{hold.await();}catch(InterruptedException e){throw new IllegalStateException(e);}if(failure!=null)throw failure;return reply;}};}
  Store current(){return (Store)getSharedPreferences("mi_hdr_recorder_snapshot_v1_"+Integer.toHexString(Application.process.hashCode()),0);}
 }
 static void require(boolean b,String why){if(!b)throw new AssertionError(why);}
 static Bundle values(String backend,int wait,boolean fatal,long rev){Bundle b=new Bundle();b.putString("backend",backend);b.putInt("timeout_ms",wait);b.putBoolean("timeout_fatal",fatal);b.putLong("settings_revision",rev);return b;}
 static class App {static Context instance;private static Context h(){return instance;}static void g(Object a,Object b){}}
 static class Ambiguous {static Context x(){return App.instance;}static Context y(){return App.instance;}}
 static class Owner {private Context c;Owner(Context value){c=value;}}
 public static void main(String[] args)throws Exception{
  require(RecorderOptions.defaultOn("fixed_fps"),"fixed cadence default");
  MockContext c=new MockContext();c.reply=values("vulkan",5000,true,1);
  require("auto".equals(RecorderOptions.pick(RecorderOptions.TRANSFER,"wrong"))&&"auto".equals(RecorderOptions.pick(RecorderOptions.CODEC,"av1")),"invalid selection");
  Locale.setDefault(Locale.ENGLISH);
  require("Qualcomm".equals(RecorderOptions.vendor("c2.qti.hevc.encoder.hdr")),"English vendor");
  Locale.setDefault(Locale.SIMPLIFIED_CHINESE);
  require("高通".equals(RecorderOptions.vendor("c2.qti.hevc.encoder.hdr"))&&"高通".equals(RecorderOptions.vendor("OMX.qcom.video.encoder.hevc")),"Qualcomm names");
  require("联发科".equals(RecorderOptions.vendor("OMX.MTK.VIDEO.DECODER.AVC"))&&"联发科".equals(RecorderOptions.vendor("c2.mtk.hevc.encoder")),"MTK names");
  require("小米".equals(RecorderOptions.vendor("c2.xiaomi.av1.decoder"))&&"OPPO".equals(RecorderOptions.vendor("OMX.OPPO.av1.decoder"))&&"Google".equals(RecorderOptions.vendor("OMX.google.av1.decoder"))&&"未知".equals(RecorderOptions.vendor("c2.other.google.encoder")),"software component vendors");
  MockContext modes=new MockContext();
  modes.getSharedPreferences("recorder_test",0).edit().putBoolean("advanced_sync",true).putString("sync_profiles","vulkan.120.aa=7210").commit();
  Bundle choice=new Bundle();choice.putBoolean("auto_sync",true);
  Bundle selected=RecorderSettings.write(modes,choice);
  require(!selected.getBoolean("advanced_sync")&&selected.getBoolean("auto_sync"),"automatic excludes calibration");
  choice=new Bundle();choice.putBoolean("advanced_sync",true);
  selected=RecorderSettings.write(modes,choice);
  require(!selected.getBoolean("auto_sync")&&selected.getBoolean("advanced_sync")&&"vulkan.120.aa=7210".equals(selected.getString("sync_profiles")),"custom offsets survive mode change");
  require(!selected.getBoolean("stereo_mic",true),"mic stereo must be opt-in");
  Bundle stereoMic=new Bundle();stereoMic.putBoolean("stereo_mic",true);
  require(RecorderSettings.write(modes,stereoMic).getBoolean("stereo_mic"),"mic stereo persisted");
  App.instance=c;
  require(RecorderContext.current(App.class)==c,"renamed getter");
  require(RecorderContext.current(Ambiguous.class)==null,"ambiguous getter");
  require(RecorderContext.owner(new Owner(c))==c,"encoder owner");
  c.pkg="other";require(RecorderContext.current(App.class)==null,"wrong package");c.pkg="com.miui.screenrecorder";
  Bundle a=RecorderCommunication.recordingOptions(c);require("vulkan".equals(a.getString("backend")),"live backend");require(c.current().writes==1,"snapshot written once");
  RecorderCommunication.recordingOptions(c);require(c.current().writes==1,"no repeat disk write");
  c.failure=new IllegalStateException("provider unavailable");a=RecorderCommunication.recordingOptions(c);
  require(a.getBoolean("settings_cached")&&"vulkan".equals(a.getString("backend"))&&a.getInt("timeout_ms")==5000&&a.getBoolean("timeout_fatal"),"offline snapshot");
  require(a.getInt(AudioBufferPolicy.BUFFER,-2)==0&&a.getInt(AudioBufferPolicy.BLOCK)==512,"audio defaults after migration");
  require(a.getBoolean("audio_sync")&&a.getBoolean("efficient_video"),"migrate old confirmed settings");
  require(!a.getBoolean("auto_sync",true)&&!a.getBoolean("advanced_sync",true),"never enable extra modes on upgrade");
  require(!a.getBoolean("keep_hdr",true)&&a.getInt(RecorderOptions.HS)==20,"HDR off on upgrade");
  require(RecorderOptions.ratio(9)==20&&RecorderOptions.ratio(81)==20&&RecorderOptions.ratio(10)==10&&RecorderOptions.ratio(80)==80,"HS bounds");
  c.failure=null;c.reply=values("gles",1000,false,2);c.reply.putInt(PcmGain.KEY,-5);c.reply.putInt(AudioBufferPolicy.BUFFER,4096);c.reply.putInt(AudioBufferPolicy.BLOCK,256);c.reply.putBoolean("fixed_fps",false);c.reply.putBoolean("keep_hdr",true);c.reply.putInt(RecorderOptions.HS,37);c.reply.putString(RecorderOptions.CODEC,"sw:av1:c2.android.av1.encoder");c.reply.putString(RecorderOptions.TRANSFER,"hlg");c.reply.putString(RecorderOptions.SDR_CODEC,"hw:avc:c2.qti.avc.encoder");c.reply.putBoolean("audio_sync",false);c.reply.putBoolean("efficient_video",true);a=RecorderCommunication.recordingOptions(c);require("gles".equals(a.getString("backend"))&&c.current().writes==2,"latest authoritative selection");
  c.failure=new SecurityException("provider blocked");a=RecorderCommunication.recordingOptions(c);require("gles".equals(a.getString("backend"))&&a.getInt("timeout_ms")==1000,"never invent vk");
  require(a.getInt(AudioBufferPolicy.BUFFER)==4096&&a.getInt(AudioBufferPolicy.BLOCK)==256,"buffers with sync off");
  require(a.getInt(PcmGain.KEY)==-5,"gain with sync off after cold start");
  require(!a.getBoolean("fixed_fps",true),"variable rate opt-out survives cold start");
  require(!a.getBoolean("audio_sync",true)&&a.getBoolean("efficient_video"),"explicit audio opt-out survives cold start");
  require("sw:av1:c2.android.av1.encoder".equals(a.getString(RecorderOptions.CODEC))&&"hlg".equals(a.getString(RecorderOptions.TRANSFER))&&"hw:avc:c2.qti.avc.encoder".equals(a.getString(RecorderOptions.SDR_CODEC))&&a.getBoolean("keep_hdr")&&a.getInt(RecorderOptions.HS)==37,"offline HDR selection");
  c.current().m.put("wait_ms",42);require(RecorderCommunication.recordingOptions(c)==null,"corrupt cache");
  c.current().m.clear();require(RecorderCommunication.recordingOptions(c)==null,"missing cache");
  Application.process="com.miui.screenrecorder:other";require(RecorderCommunication.recordingOptions(c)==null,"other process");
  c.failure=null;c.reply=values("vulkan",2000,false,3);c.reply.putBoolean("auto_sync",true);c.reply.putString("sync_profiles","vulkan.120.aa=7210");
  c.reply.putInt(AudioBufferPolicy.BUFFER,-1);c.reply.putInt(AudioBufferPolicy.BLOCK,1024);
  RecorderCommunication.save(c,new Bundle());
  c.reply=values("gles",1000,false,2);
  Bundle newer=RecorderCommunication.settings(c,false);
  require(newer.getInt(AudioBufferPolicy.BUFFER)==-1&&newer.getInt(AudioBufferPolicy.BLOCK)==1024,"stale heartbeat");

  c.hold=new java.util.concurrent.CountDownLatch(1);
  try{
   Bundle offline=RecorderCommunication.recordingOptions(c);
   require(offline.getInt(AudioBufferPolicy.BUFFER)==-1&&offline.getInt(AudioBufferPolicy.BLOCK)==1024,"persist minimum and block");
   require(offline.getBoolean("auto_sync")&&"vulkan.120.aa=7210".equals(offline.getString("sync_profiles")),"restore calibration");
   require(offline.getBoolean("settings_cached")&&"vulkan".equals(offline.getString("backend")),"provider stalled after save");
  }finally{c.hold.countDown();}
  require(RecorderSnapshot.validate("vulkan",2000,false,-1)==null&&RecorderSnapshot.validate("evil",2000,false,1)==null,"validation");
  System.out.println("PASS recorder cold start: provider success, durable validated cache, no redundant writes, failure, latest settings, corrupted/missing cache and process isolation");
 }
}
