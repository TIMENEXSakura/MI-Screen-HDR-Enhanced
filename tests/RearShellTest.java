package dev.local.miuihdr;
import android.graphics.*;
import java.lang.reflect.*;

public class RearShellTest {
 public static void main(String[] args){
  try{run(args[0]);}catch(Throwable t){t.printStackTrace();System.exit(1);}
 }
 static void run(String so)throws Exception{
  System.load(so);NativeBridge.loaded=true;
  String pkg="com.miui.gallery.editor.photo.screen.shell.backscreen.";
  Class<?> mode=Class.forName(pkg+"ShellMode"),geometry=Class.forName(pkg+"ShellGeometry"),
    asset=Class.forName(pkg+"ShellAsset"),comp=Class.forName(pkg+"ShellCompositor");
  Object compositor=comp.getField("INSTANCE").get(null);
  Method mask=comp.getDeclaredMethod("topMaskHeight",geometry,int.class,int.class);mask.setAccessible(true);
  Method compose=comp.getDeclaredMethod("compose",Bitmap.class,asset);compose.setAccessible(true);
  for(Object variant:mode.getEnumConstants()){
   Object geom=geometry.getConstructor(float.class,float.class,float.class,float.class,float.class,float.class)
      .newInstance(320f,640f,16f,24f,16f,24f);
   Bitmap overlay=Bitmap.createBitmap(352,688,Bitmap.Config.ARGB_8888);
   Paint paint=new Paint();paint.setColor(Color.GRAY);new Canvas(overlay).drawRect(0,0,352,24,paint);
   Object shell=asset.getConstructor(long.class,mode,geometry,Bitmap.class).newInstance(1L,variant,geom,overlay);
   Bitmap src=Bitmap.createBitmap(320,640,Bitmap.Config.ARGB_8888);src.eraseColor(Color.rgb(180,180,180));
   Bitmap gain=Bitmap.createBitmap(160,320,Bitmap.Config.ARGB_8888);gain.eraseColor(Color.WHITE);
   Gainmap g=new Gainmap(gain);g.setRatioMin(1,1,1);g.setRatioMax(4,4,4);g.setDisplayRatioForFullHdr(4);g.setMinDisplayRatioForHdrTransition(1);src.setGainmap(g);
   Bitmap dst=(Bitmap)compose.invoke(compositor,src,shell);
   Bitmap base=dst.copy(Bitmap.Config.ARGB_8888,false);
   if(!ShellGainmap.repairAsset(compositor,shell,mask,src,dst)||!dst.hasGainmap()||!dst.sameAs(base))throw new AssertionError("base or gainmap");
   if(Math.abs(ShellTest.hdr(dst,176,344,0)/ShellTest.hdr(src,160,320,0)-1)>.02)throw new AssertionError("HDR content");
   double gray=((ColorSpace.Rgb)dst.getColorSpace()).getEotf().applyAsDouble(dst.getColor(60,10).red());
   if(Math.abs(ShellTest.hdr(dst,60,10,0)-gray)>.02)throw new AssertionError("Shell brightened");
   src.setGainmap(null);
   if(ShellGainmap.repairAsset(compositor,shell,mask,src,(Bitmap)compose.invoke(compositor,src,shell)))throw new AssertionError("SDR");
   System.out.println("PASS "+variant+" rear shell HDR, unchanged base and neutral border");
  }
 }
}
