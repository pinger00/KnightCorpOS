import ai.flow.android.sensor.YuvPlanePacker;
import java.nio.ByteBuffer;
import java.util.Arrays;

public class YuvPlanePackerTest {
 static final int W=4,H=4;
 static byte[] expected(){return new byte[]{0,1,2,3,4,5,6,7,8,9,10,11,12,13,14,15,40,20,41,21,42,22,43,23};}
 static ByteBuffer plane(int w,int h,int row,int pixel,int prefix,int base){
  int limit=prefix+(h-1)*row+(w-1)*pixel+1;
  ByteBuffer b=ByteBuffer.allocateDirect(limit);for(int r=0;r<h;r++)for(int c=0;c<w;c++)b.put(prefix+r*row+c*pixel,(byte)(base+r*w+c));b.position(prefix);return b;
 }
 static void check(int yRow,int yPixel,int uvRow,int uvPixel,int prefix){
  ByteBuffer y=plane(W,H,yRow,yPixel,prefix,0),u=plane(W/2,H/2,uvRow,uvPixel,prefix,20),v=plane(W/2,H/2,uvRow,uvPixel,prefix,40),out=ByteBuffer.allocateDirect(24);
  YuvPlanePacker.pack(y,yRow,yPixel,u,uvRow,uvPixel,v,uvRow,uvPixel,W,H,out,new byte[W]);
  byte[] actual=new byte[24];out.get(actual);if(!Arrays.equals(actual,expected()))throw new AssertionError(Arrays.toString(actual));
  out.clear();YuvPlanePacker.pack(y,yRow,yPixel,u,uvRow,uvPixel,v,uvRow,uvPixel,W,H,out,new byte[W],new byte[W],new byte[W]);out.get(actual);
  if(!Arrays.equals(actual,expected()))throw new AssertionError("Reusable bulk path differs");
  if(y.position()!=prefix||u.position()!=prefix||v.position()!=prefix)throw new AssertionError("Source position changed");
 }
 static void contiguous(int vLimit){
  ByteBuffer y=plane(W,H,W,1,0,0),chroma=ByteBuffer.allocateDirect(8);chroma.put(new byte[]{40,20,41,21,42,22,43,23});chroma.clear();
  ByteBuffer u=chroma.duplicate(),v=chroma.duplicate();u.position(1);v.limit(vLimit);ByteBuffer out=ByteBuffer.allocateDirect(24);
  if(!YuvPlanePacker.tryContiguousNv21(y,4,1,u,4,2,v,4,2,W,H,out))throw new AssertionError("Verified alias path rejected");
  byte[] actual=new byte[24];out.get(actual);if(!Arrays.equals(actual,expected()))throw new AssertionError("Fast NV21 differs");
  if(u.position()!=1||v.position()!=0||y.position()!=0)throw new AssertionError("Fast source positions changed");
  ByteBuffer separate=plane(2,2,4,2,0,20);
  if(YuvPlanePacker.tryContiguousNv21(y,4,1,separate,4,2,v,4,2,W,H,out))throw new AssertionError("Unverified UV accepted");
 }
 public static void main(String[]args){
  contiguous(7);contiguous(8); // Android's missing final U byte and full exposed VU storage.
  check(4,1,2,1,0); // Tightly packed planar.
  check(6,1,6,2,3); // Padded semiplanar, nonzero source positions, no trailing padding.
  check(9,2,5,2,1); // Nonunit luma pixel stride.
  ByteBuffer y=plane(4,4,4,1,0,0),u=plane(2,2,4,2,0,20),v=plane(2,2,4,2,0,40);u.limit(u.limit()-1);
  try{YuvPlanePacker.pack(y,4,1,u,4,2,v,4,2,4,4,ByteBuffer.allocateDirect(24),new byte[4]);throw new AssertionError("Accepted truncated plane");}catch(IllegalArgumentException expected){}
  System.out.println("PASS: planar, padded/interleaved, source offsets, pixel stride, truncated final plane");
 }
}
