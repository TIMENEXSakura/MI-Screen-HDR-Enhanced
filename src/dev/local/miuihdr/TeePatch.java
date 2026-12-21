package dev.local.miuihdr;

import android.content.Context;
import android.media.AudioAttributes;
import android.media.AudioDeviceInfo;
import android.media.AudioManager;
import android.media.AudioRecord;
import android.media.AudioTrack;
import android.os.Build;
import android.os.IBinder;
import android.os.Parcel;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

/** One off-thread route snapshot for a running playback tap. No AudioTrack,
 * no mic read, no audio-policy changes. A negative delay means use fallback. */
final class TeePatch {
    record Result(long delayUs,String label){}
    private static Result missing(String why){return new Result(-1,Lang.pick("内录路径未确认 · ","Unknown loopback path · ")+why);}
    private static final String SERVICE="android.media.IAudioFlingerService";
    // The native IAudioFlingerService AIDL has no Java stub on these releases.
    // Its first six calls are createTrack, createRecord, sampleRate, format,
    // frameCount (NOT frameCountHAL), latency. Only query read-only fields.
    private static final int RATE=3,COUNT=5,LATENCY=6;
    private static long query(IBinder service,int method,int io)throws Exception{
        Parcel in=Parcel.obtain(),out=Parcel.obtain();
        try{
            in.writeInterfaceToken(SERVICE);in.writeInt(io);
            if(!service.transact(method,in,out,0))return -1;
            out.readException();
            if(out.dataAvail()!=(method==COUNT?8:4))return -1;
            return method==COUNT?out.readLong():out.readInt();
        }finally{out.recycle();in.recycle();}
    }
    private static TeePatchMath.Output read(IBinder service,int io)throws Exception{
        return new TeePatchMath.Output(io,(int)query(service,RATE,io),
                query(service,COUNT,io),(int)query(service,LATENCY,io));
    }
    private static Object get(Object receiver,String name)throws Exception{
        return receiver.getClass().getMethod(name).invoke(receiver);
    }
    private static Set<Integer> gameDevices(Context app){
        Set<Integer> ids=new HashSet<>();
        try{
            if(app!=null){
                AudioAttributes attrs=new AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_GAME)
                        .setContentType(AudioAttributes.CONTENT_TYPE_MUSIC).build();
                for(AudioDeviceInfo dev:app.getSystemService(AudioManager.class).getAudioDevicesForAttributes(attrs))
                    ids.add(dev.getId());
            }
        }catch(Exception ignored){ids.clear();}
        return ids;
    }
    record Snapshot(ArrayList<TeePatchMath.Output> outputs,ArrayList<TeePatchMath.Output> sinks,
                    int streamLatencyMs){
        TeePatchMath.Output source(){return TeePatchMath.source(outputs,streamLatencyMs);}
    }
    // A null tap is used only by the offline route diagnostic. It never
    // opens a device and never guesses the parameters of an inactive tap.
    static Snapshot snapshot(AudioRecord tap,Context app)throws Exception{
        if(Build.VERSION.SDK_INT<34||Build.VERSION.SDK_INT>37)throw new IllegalStateException(Lang.pick("接口不可用","API unavailable"));
        Class<?> system=Class.forName("android.media.AudioSystem");
        Class<?> mix=Class.forName("android.media.AudioMixPort");
        Class<?> device=Class.forName("android.media.AudioDevicePort");
        int submix=system.getField("DEVICE_OUT_REMOTE_SUBMIX").getInt(null);
        IBinder service=(IBinder)Class.forName("android.os.ServiceManager")
                .getMethod("checkService",String.class).invoke(null,"media.audio_flinger");
        if(service==null||!SERVICE.equals(service.getInterfaceDescriptor()))throw new IllegalStateException(Lang.pick("混音服务不可用","Mixer unavailable"));
        AudioDeviceInfo routed=tap==null?null:tap.getRoutedDevice();
        String address=routed==null?"":routed.getAddress();
        ArrayList<Object> ports=new ArrayList<>(),patches=new ArrayList<>();
        int[] a={-1},b={-1};
        if((int)system.getMethod("listAudioPorts",ArrayList.class,int[].class).invoke(null,ports,a)!=0||
           (int)system.getMethod("listAudioPatches",ArrayList.class,int[].class).invoke(null,patches,b)!=0||
           a[0]!=b[0])throw new IllegalStateException(Lang.pick("路由切换中","Route changing"));
        // PortConfig can contain only a base AudioPort. Resolve both ends
        // against the same generation before accessing device and IO fields.
        Map<Integer,Object> byId=new HashMap<>();
        for(Object port:ports)byId.put((Integer)get(port,"id"),port);
        Set<Integer> destinations=gameDevices(app),routes=new HashSet<>(),sinks=new HashSet<>();
        for(Object patch:patches){
            Object[] src=(Object[])get(patch,"sources"),dst=(Object[])get(patch,"sinks");
            for(Object s:src){
                Object out=byId.get(get(get(s,"port"),"id"));
                if(!mix.isInstance(out))continue;
                int io=(int)get(out,"ioHandle");
                if(io<=0)continue;
                for(Object t:dst){
                    int id=(int)get(get(t,"port"),"id");
                    Object dev=byId.get(id);
                    if(!device.isInstance(dev))continue;
                    if((int)get(dev,"type")==submix){
                        if(address==null||address.isEmpty()||address.equals(get(dev,"address")))sinks.add(io);
                    }else if(destinations.isEmpty()||destinations.contains(id))routes.add(io);
                }
            }
        }
        ArrayList<TeePatchMath.Output> candidates=new ArrayList<>(),captures=new ArrayList<>();
        for(int io:routes)candidates.add(read(service,io));
        for(int io:sinks)captures.add(read(service,io));
        int latency=0;
        try{latency=(int)system.getMethod("getOutputLatency",int.class).invoke(null,AudioManager.STREAM_MUSIC);}
        catch(ReflectiveOperationException ignored){} // A unique period is still usable.
        return new Snapshot(candidates,captures,latency);
    }
    // STREAM_MUSIC may identify a deep buffer rather than the low-latency
    // playback route. Match the running keep-alive mixer when possible. Never
    // add the latency value itself to the digital period calculation.
    private static TeePatchMath.Output playback(Snapshot view,AudioTrack keepAlive){
        if(keepAlive!=null)try{
            int ms=(int)get(keepAlive,"getLatency");
            int frames=keepAlive.getBufferCapacityInFrames();
            int rate=keepAlive.getSampleRate();
            int mixer=rate>0&&frames>0?ms-(int)(1000L*frames/rate):0;
            if(mixer>0){
                TeePatchMath.Output hinted=TeePatchMath.source(view.outputs(),mixer);
                if(hinted!=null&&hinted.latencyMs()==mixer)return hinted;
            }
        }catch(Exception ignored){}
        return view.source();
    }
    static Result estimate(AudioRecord tap,Context app,AudioTrack keepAlive){
        if(tap==null)return missing(Lang.pick("内录未启动","Device audio not started"));
        try{
            Snapshot view=snapshot(tap,app);
            if(view.sinks().size()!=1)return missing(Lang.pick("内录输出不唯一","Multiple or missing loopback outputs"));
            TeePatchMath.Output source=playback(view,keepAlive),sink=view.sinks().get(0);
            long delay=TeePatchMath.estimateUs(source,sink,tap.getSampleRate());
            if(delay<=0)return missing(Lang.pick("混音周期不明确","Ambiguous mixer period"));
            return new Result(delay,String.format(Locale.ROOT,Lang.pick("环回预估 %.2f ms (%d@%d + 2×%d@%d)","Loopback %.2f ms (%d@%d + 2×%d@%d)"),
                    delay/1000d,source.frames(),source.rate(),sink.frames(),sink.rate()));
        }catch(Throwable bad){return missing(bad.getClass().getSimpleName());}
    }
}
