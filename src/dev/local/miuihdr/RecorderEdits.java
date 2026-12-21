package dev.local.miuihdr;

import android.media.MediaMuxer;
import android.os.ParcelFileDescriptor;
import android.system.Os;
import android.system.OsConstants;
import java.io.File;
import java.io.FileDescriptor;
import java.lang.reflect.Field;
import java.lang.reflect.Modifier;
import java.util.WeakHashMap;
import java.util.Locale;

/** The muxer is constructed before Xiaomi loads the per-recording options.
 * Hold only its exact output handle. Never guess a name or scan the gallery. */
final class RecorderEdits {
    private static final WeakHashMap<Object,RecorderEdits> files=new WeakHashMap<>();
    private static Field muxer;
    private ParcelFileDescriptor handle;
    private TimelineFile file;
    private Mp4Timeline.Start timing;
    private LoopbackCheck loopback;
    private RecorderEdits(ParcelFileDescriptor fd){handle=fd;}
    private void close(){
        try{handle.close();}catch(Exception ignored){}
    }
    static void install(ClassLoader loader,RecorderDex dex)throws Exception{
        Class<?> owner=dex.method(loader,"audioWrite",null).getDeclaringClass();
        Field field=null;
        for(Class<?> t=owner;t!=null;t=t.getSuperclass())for(Field f:t.getDeclaredFields()){
            if(f.getType()!=MediaMuxer.class||Modifier.isStatic(f.getModifiers()))continue;
            if(field!=null)throw new NoSuchFieldException("Ambiguous recorder muxer");
            field=f;
        }
        if(field==null)throw new NoSuchFieldException("No recorder muxer");
        field.setAccessible(true);
        HookRuntime.add(MediaMuxer.class.getDeclaredMethod("stop"),new HookRuntime.Callback(){
            protected void after(HookRuntime.Call c){finish(c.thisObject,!c.hasThrowable());}
        });
        HookRuntime.add(MediaMuxer.class.getDeclaredMethod("release"),new HookRuntime.Callback(){
            protected void after(HookRuntime.Call c){finish(c.thisObject,false);}
        });
        HookRuntime.Callback constructed=new HookRuntime.Callback(){
            protected void after(HookRuntime.Call c)throws Exception{
                if(c.hasThrowable()||c.thisObject==null||(Integer)c.args[1]!=MediaMuxer.OutputFormat.MUXER_OUTPUT_MPEG_4)return;
                ParcelFileDescriptor fd=c.args[0] instanceof FileDescriptor raw?ParcelFileDescriptor.dup(raw):
                    ParcelFileDescriptor.open(new File((String)c.args[0]),ParcelFileDescriptor.MODE_READ_WRITE);
                synchronized(files){
                    RecorderEdits old=files.put(c.thisObject,new RecorderEdits(fd));
                    if(old!=null)old.close();
                }
            }
        };
        HookRuntime.add(MediaMuxer.class.getConstructor(FileDescriptor.class,int.class),constructed);
        HookRuntime.add(MediaMuxer.class.getConstructor(String.class,int.class),constructed);
        muxer=field;
    }
    static boolean begin(Object owner,Mp4Timeline.Start start,LoopbackCheck loopback){
        try{
            if(muxer==null)return false;
            synchronized(files){
                RecorderEdits target=files.get(muxer.get(owner));
                if(target==null||target.timing!=null)return false;
                target.prepare();
                target.timing=start;target.loopback=loopback;
            }
            RecorderHook.editStatus=Lang.pick("MP4 同步标记待写入","MP4 timing pending");
            return true;
        }catch(Throwable failure){HookRuntime.log("MP4 handle unavailable: "+failure);return false;}
    }
    private void prepare()throws Exception{
        FileDescriptor fd=handle.getFileDescriptor();
        if((Os.fcntlInt(fd,OsConstants.F_GETFL,0)&(OsConstants.O_WRONLY|OsConstants.O_RDWR))==OsConstants.O_WRONLY){
            // Some MediaStore providers return a write-only descriptor.
            var before=Os.fstat(fd);
            ParcelFileDescriptor rw=ParcelFileDescriptor.open(new File("/proc/self/fd/"+handle.getFd()),ParcelFileDescriptor.MODE_READ_WRITE);
            try{
                var after=Os.fstat(rw.getFileDescriptor());
                if(before.st_ino!=after.st_ino||before.st_dev!=after.st_dev)throw new java.io.IOException("Output changed");
            }catch(Exception bad){rw.close();throw bad;}
            close();handle=rw;
        }
        file=new TimelineFile(handle.getFileDescriptor());
    }
    private static void finish(Object key,boolean stopped){
        RecorderEdits target;
        synchronized(files){target=files.remove(key);}
        if(target==null)return;
        Mp4Timeline.Start start=target.timing;
        try{
            if(start==null)return;
            if(!stopped)throw new java.io.IOException("Muxer did not finalize");
            int lag=target.loopback==null?0:target.loopback.correction();
            if(lag!=0)start=new Mp4Timeline.Start(start.audio(),start.video(),0,start.warmup(),true,lag);
            Mp4Timeline.Result result=Mp4Timeline.apply(target.file,start);
            RecorderHook.editStatus=String.format(Locale.ROOT,Lang.pick("已写入 MP4 同步标记 · 音频跳过 %.3f ms · 画面跳过 %.3f ms · 校准 %+.2f ms","MP4 timing saved · Skip %.3f ms of audio and %.3f ms of video · Adjustment %+.2f ms"),
                result.audioMs(),result.videoMs(),(start.calibration()+result.residual())/1000d)
                +(lag!=result.residual()?Lang.pick(" · 文件时序不兼容，仅保留预热补偿"," · Incompatible timing. Applied AAC priming only"):"");
        }catch(Throwable failure){
            RecorderHook.editStatus=Lang.pick("MP4 标记写入失败，原始音轨未对齐","Couldn’t save MP4 timing. Audio start unchanged");
            HookRuntime.log("MP4 timeline not applied: "+failure);
        }finally{target.close();if(start!=null)RecorderCommunication.ping();}
    }
}
