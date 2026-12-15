package dev.local.miuihdr;
public final class DexProbe {
 public static void main(String[] args)throws Exception{
  long start=System.nanoTime();
  ScreenshotDex d=ScreenshotDex.scan(args[0]);
  System.out.println("scan_ms="+(System.nanoTime()-start)/1000000);
  String owner=d.controller().owner();
  System.out.println(d.controller());
  for(String k:new String[]{"preview","thumbnail","binder","view:"+owner})System.out.println(d.unique(k,owner));
  for(String k:new String[]{"capture","gate","bitmap:"+owner})System.out.println(d.unique(k,null));
  if(d.hits.containsKey("shell"))System.out.println(d.unique("shell",null));
  d.add("preview",new ScreenshotDex.Hit(owner,"ambiguous","(Ljava/lang/Runnable;)V"));
  try{d.unique("preview",owner);throw new AssertionError();}catch(NoSuchMethodException expected){}
 }
}
