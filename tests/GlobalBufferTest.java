package dev.local.miuihdr;

import android.os.Bundle;

public class GlobalBufferTest {
    private static final String CAP=AudioBufferPolicy.BUFFER, READ=AudioBufferPolicy.BLOCK;
    private static void check(Bundle b,int capacity,int block){
        if(b.getInt(CAP,-2)!=capacity||b.getInt(READ)!=block)throw new AssertionError("buffer state");
    }
    public static void main(String[] args){
        var app=new RecorderColdStartTest.MockContext();
        check(RecorderSettings.read(app),0,512);
        if(!RecorderSettings.read(app).getBoolean("stereo_playback"))throw new AssertionError("stereo default");
        Bundle settings=new Bundle();
        if(RecorderSettings.read(app).getInt(PcmGain.KEY,1)!=0)throw new AssertionError("gain default");
        for(int gain:new int[]{-25,13,100}){
            Bundle bad=new Bundle();bad.putInt(PcmGain.KEY,gain);
            try{RecorderSettings.write(app,bad);throw new AssertionError("bad gain");}
            catch(IllegalArgumentException expected){}
        }
        settings.putInt(PcmGain.KEY,-5);
        if(RecorderSettings.read(app).getBoolean("mp4_edit_list",true))throw new AssertionError("edit list default");
        settings.putBoolean("mp4_edit_list",true);
        settings.putBoolean("stereo_playback",false);settings.putInt(CAP,4096); settings.putInt(READ,256);
        check(RecorderSettings.write(app,settings),4096,256);
        for(String backend:new String[]{"vulkan","gles"})for(boolean sync:new boolean[]{true,false}){
            Bundle next=new Bundle();
            next.putString("backend",backend); next.putBoolean("audio_sync",sync);
            next.putBoolean("fixed_fps",!sync); next.putBoolean("advanced_sync",sync);
            next.putBoolean("clear_sync",true);
            check(RecorderSettings.write(app,next),4096,256);
            if(RecorderSettings.read(app).getBoolean("stereo_playback"))throw new AssertionError("mono selection");
            if(!RecorderSettings.read(app).getBoolean("mp4_edit_list"))throw new AssertionError("edit preference lost");
            if(RecorderSettings.read(app).getInt(PcmGain.KEY)!=-5)throw new AssertionError("gain preference lost");
        }
        for(int n:new int[]{-5,255,44101,8192}){
            Bundle bad=new Bundle();
            bad.putInt(CAP,n);bad.putInt(READ,n==8192?128:512);
            try{RecorderSettings.write(app,bad);throw new AssertionError("accepted invalid pair");}
            catch(IllegalArgumentException expected){}
            check(RecorderSettings.read(app),4096,256);
        }
        RecorderModuleBridge.busy=true;
        settings.putInt(CAP,-1);settings.putInt(READ,1024);
        try{RecorderSettings.write(app,settings);throw new AssertionError("changed active recording");}
        catch(IllegalStateException expected){}
        check(RecorderSettings.read(app),4096,256);
        RecorderModuleBridge.busy=false;
        check(RecorderSettings.write(app,settings),-1,1024);
        System.out.println("PASS global audio preferences independent of backend, FPS mode, sync and calibration; validated and frozen while recording");
    }
}
