package ai.flow.modeld;

import java.util.concurrent.atomic.AtomicLong;
import org.opencv.core.*;
import org.opencv.imgproc.Imgproc;

/** Per-preparer geometric maps. No image/history cache: every frame is sampled anew. */
final class PerspectiveMapCache {
 private static final int W=512,H=256;
 private final Mat yXY=new Mat(H,W,CvType.CV_16SC2),yAlpha=new Mat(H,W,CvType.CV_16UC1);
 private final Mat uvXY=new Mat(H/2,W/2,CvType.CV_16SC2),uvAlpha=new Mat(H/2,W/2,CvType.CV_16UC1);
 private final short[] yCoords=new short[W*H*2],yFractions=new short[W*H],uvCoords=new short[W*H/2],uvFractions=new short[W*H/4];
 private final int[] bits=new int[9];private boolean ready,disabled;
 private final boolean verify;
 PerspectiveMapCache(){this(new java.io.File("/sdcard/flowpilot/warp-map-verifica").isFile());}
 PerspectiveMapCache(boolean verify){this.verify=verify;}
 private final Mat refY=new Mat(),refUV=new Mat();
 final AtomicLong hits=new AtomicLong(),builds=new AtomicLong(),buildNs=new AtomicLong(),mismatches=new AtomicLong();
 private static final Scalar Y_BORDER=new Scalar(0),UV_BORDER=new Scalar(128,128);
 private static final Size Y_SIZE=new Size(W,H),UV_SIZE=new Size(W/2,H/2);
 static void coordinates(float[] t,int w,int h,short[] xy,short[] alpha){
  for(int y=0;y<h;y++)for(int x=0;x<w;x++){
   double z=t[6]*(double)x+t[7]*(double)y+t[8],scale=z!=0?32/z:0;
   int u=(int)Math.rint((t[0]*(double)x+t[1]*(double)y+t[2])*scale);
   int v=(int)Math.rint((t[3]*(double)x+t[4]*(double)y+t[5])*scale),p=y*w+x;
   xy[2*p]=(short)Math.max(-32768,Math.min(32767,u>>5));xy[2*p+1]=(short)Math.max(-32768,Math.min(32767,v>>5));
   alpha[p]=(short)(((v&31)<<5)|(u&31));
  }
 }
 boolean apply(Mat yIn,Mat uvIn,Mat yOut,Mat uvOut,float[] t,Mat tF,Mat tHalf){
  if(disabled)return false;
  boolean same=ready;for(int i=0;i<9;i++){if(!Float.isFinite(t[i]))return false;if(bits[i]!=Float.floatToRawIntBits(t[i]))same=false;}
  if(!same){long start=System.nanoTime();
   coordinates(t,W,H,yCoords,yFractions);
   float[] half={t[0],t[1],t[2]/2,t[3],t[4],t[5]/2,2*t[6],2*t[7],t[8]};
   coordinates(half,W/2,H/2,uvCoords,uvFractions);
   yXY.put(0,0,yCoords);yAlpha.put(0,0,yFractions);uvXY.put(0,0,uvCoords);uvAlpha.put(0,0,uvFractions);
   for(int i=0;i<9;i++)bits[i]=Float.floatToRawIntBits(t[i]);ready=true;builds.incrementAndGet();buildNs.addAndGet(System.nanoTime()-start);
  }else hits.incrementAndGet();
  Imgproc.remap(yIn,yOut,yXY,yAlpha,Imgproc.INTER_LINEAR,Core.BORDER_CONSTANT,Y_BORDER);
  Imgproc.remap(uvIn,uvOut,uvXY,uvAlpha,Imgproc.INTER_LINEAR,Core.BORDER_CONSTANT,UV_BORDER);
  if(verify){
   Imgproc.warpPerspective(yIn,refY,tF,Y_SIZE,Imgproc.INTER_LINEAR|Imgproc.WARP_INVERSE_MAP,Core.BORDER_CONSTANT,Y_BORDER);
   Imgproc.warpPerspective(uvIn,refUV,tHalf,UV_SIZE,Imgproc.INTER_LINEAR|Imgproc.WARP_INVERSE_MAP,Core.BORDER_CONSTANT,UV_BORDER);
   if(Core.norm(yOut,refY,Core.NORM_INF)!=0||Core.norm(uvOut,refUV,Core.NORM_INF)!=0){
    mismatches.incrementAndGet();disabled=true;refY.copyTo(yOut);refUV.copyTo(uvOut);
   }
  }
  return true;
 }
 String report(){return "hits="+hits.get()+" builds="+builds.get()+" build_ms="+buildNs.get()/1e6+" mismatches="+mismatches.get()+" verify="+verify+" disabled="+disabled;}
}
