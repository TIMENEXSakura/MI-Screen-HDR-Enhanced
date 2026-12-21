package dev.local.miuihdr;
public final class DexProbe {
 public static void main(String[] args){
  try{check(args);}catch(Throwable failure){failure.printStackTrace();System.exit(1);}
 }
 static void check(String[] args)throws Exception{
  long start=System.nanoTime();
  if(args.length>1){
   RecorderDex d=RecorderDex.scan(args[0]);
   System.out.println("scan_ms="+(System.nanoTime()-start)/1000000);
   for(var role:d.hits.entrySet())System.out.println(role);
   String f=d.unique("preferences",null).owner();
   for(String key:new String[]{"prepare","validated","width","height","fps","input","settings","callback","listener","callbackStop","callbackError","initialize","current","texture","time","halt","run","finish","release","start","stop","getter","key","add","title","summary","entries","values","value","context","runCore","reset","delay","audioReady","videoReady","list:"+f,"listen:"+f})d.unique(key,null);
   for(String key:new String[]{"create","destroy","resume"})d.unique(key,f);
   System.out.println("PASS recorder");
   ClassLoader cl=DexProbe.class.getClassLoader();
   for(String k:new String[]{"prepare","fps","callbackStop","callbackError","initialize","current","texture","time","halt","run","finish","release","start","stop","getter","add","title","summary","entries","values","value","context","runCore","reset","delay","audioReady","videoReady","listen:"+f})d.method(cl,k,null);
   for(String k:new String[]{"width","height","input","settings","callback","listener","key","list:"+f})d.field(cl,k,null);
   for(String k:new String[]{"create","destroy","resume"})d.method(cl,k,f);
   d.unique("audioValidated",null);
   for(String k:new String[]{"aacChannels","audioInit","present","videoLoop","audioWrite","pcm","audioStart","audioStop","audioDrain","audioEnd","audioLoop","audioPosition","videoClock","videoDrain"})d.method(cl,k,null);
   for(String k:new String[]{"micEnabled","videoCodec","audioBlock","audioInfo","audioRunning","audioMux","audioCodec","audioPts","playbackInput","otherInput"})d.field(cl,k,null);
   System.out.println("PASS audio graph and reflection");
   System.out.println("PASS reflection");return;
  }
  ScreenshotDex d=ScreenshotDex.scan(args[0]);
  System.out.println("scan_ms="+(System.nanoTime()-start)/1000000);
  String owner=d.controller().owner();
  System.out.println(d.controller());
  for(String k:new String[]{"preview","thumbnail","binder","view:"+owner})System.out.println(d.unique(k,owner));
  for(String k:new String[]{"capture","gate","bitmap:"+owner,"worker","writer"})System.out.println(d.unique(k,null));
  for(String k:new String[]{"shell","rearCopy","rearRound"})if(d.hits.containsKey(k))System.out.println(d.unique(k,null));
  d.add("preview",new ScreenshotDex.Hit(owner,"ambiguous","(Ljava/lang/Runnable;)V"));
  try{d.unique("preview",owner);throw new AssertionError();}catch(NoSuchMethodException expected){}
  System.out.println("PASS screenshot");
  for(String k:new String[]{"thumbnail","binder"})d.unique(k,owner).resolve(DexProbe.class.getClassLoader());
  System.out.println("PASS reflection");
 }
}
