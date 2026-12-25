package ai.flow.android.sensor;
import java.nio.ByteBuffer;

/** Packs Android YUV planes to tightly packed NV21 without changing source positions. */
public final class YuvPlanePacker {
 private YuvPlanePacker() {}
 private static final java.lang.reflect.Field ADDRESS = addressField();
 private static java.lang.reflect.Field addressField(){try{java.lang.reflect.Field f=java.nio.Buffer.class.getDeclaredField("address");f.setAccessible(true);return f;}catch(Exception e){return null;}}
 /** Fast path only when real direct-buffer addresses prove U is V+1; no native pointer escapes. */
 public static boolean tryContiguousNv21(ByteBuffer y,int yRow,int yPixel,ByteBuffer u,int uRow,int uPixel,
                                        ByteBuffer v,int vRow,int vPixel,int width,int height,ByteBuffer out){
  if(ADDRESS==null||!y.isDirect()||!u.isDirect()||!v.isDirect()||yPixel!=1||uPixel!=2||vPixel!=2||yRow!=width||uRow!=width||vRow!=width)return false;
  int luma=width*height,chroma=luma/2;
  if(width<=0||height<=0||(width&1)!=0||(height&1)!=0||y.remaining()<luma||u.remaining()<chroma-1||v.remaining()<chroma-1||out.capacity()<luma+chroma)return false;
  try{if(ADDRESS.getLong(u)+u.position()!=ADDRESS.getLong(v)+v.position()+1)return false;}catch(IllegalAccessException e){return false;}
  ByteBuffer ys=y.duplicate(),vs=v.duplicate();ys.limit(ys.position()+luma);int copied=Math.min(chroma,vs.remaining());vs.limit(vs.position()+copied);
  out.clear();out.put(ys);out.put(vs);
  if(copied<chroma)out.put(u.get(u.position()+chroma-2)); // Final U byte is not exposed in V's Android plane limit.
  out.flip();return true;
 }
 public static void pack(ByteBuffer y,int yRow,int yPixel,ByteBuffer u,int uRow,int uPixel,
                         ByteBuffer v,int vRow,int vPixel,int width,int height,ByteBuffer out,byte[] row) {
  pack(y,yRow,yPixel,u,uRow,uPixel,v,vRow,vPixel,width,height,out,row,new byte[width],new byte[width]);
 }
 public static void pack(ByteBuffer y,int yRow,int yPixel,ByteBuffer u,int uRow,int uPixel,
                         ByteBuffer v,int vRow,int vPixel,int width,int height,ByteBuffer out,byte[] row,byte[] uScratch,byte[] vScratch) {
  if(width<=0||height<=0||(width&1)!=0||(height&1)!=0||row.length<width||out.capacity()<width*height*3/2)throw new IllegalArgumentException("Invalid NV21 dimensions/buffer");
  check(y,yRow,yPixel,width,height);check(u,uRow,uPixel,width/2,height/2);check(v,vRow,vPixel,width/2,height/2);
  int yBase=y.position(),uBase=u.position(),vBase=v.position();out.clear();ByteBuffer line=y.duplicate();
  for(int r=0;r<height;r++){
   if(yPixel==1){line.position(yBase+r*yRow);line.get(row,0,width);}
   else for(int c=0;c<width;c++)row[c]=y.get(yBase+r*yRow+c*yPixel);
   out.put(row,0,width);
  }
  int uBytes=(width/2-1)*uPixel+1,vBytes=(width/2-1)*vPixel+1;
  boolean bulk=uScratch.length>=uBytes&&vScratch.length>=vBytes;
  ByteBuffer uLine=u.duplicate(),vLine=v.duplicate();
  for(int r=0;r<height/2;r++){
   if(bulk){
    uLine.position(uBase+r*uRow);uLine.get(uScratch,0,uBytes);
    vLine.position(vBase+r*vRow);vLine.get(vScratch,0,vBytes);
    for(int c=0;c<width/2;c++){row[2*c]=vScratch[c*vPixel];row[2*c+1]=uScratch[c*uPixel];}
   }else for(int c=0;c<width/2;c++){row[2*c]=v.get(vBase+r*vRow+c*vPixel);row[2*c+1]=u.get(uBase+r*uRow+c*uPixel);}
   out.put(row,0,width);
  }
  out.flip();
 }
 private static void check(ByteBuffer b,int stride,int pixel,int w,int h){
  if(stride<=0||pixel<=0||stride<(w-1)*pixel+1||(long)b.position()+(long)(h-1)*stride+(long)(w-1)*pixel>=b.limit())throw new IllegalArgumentException("Truncated YUV plane or invalid stride");
 }
}
