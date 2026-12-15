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
   System.out.println("PASS recorder");return;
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
 }
}
