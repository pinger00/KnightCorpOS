package ai.flow.app;
import java.util.ArrayList;
/** UI-only projection, same float operation order as Draw/Preprocess; never changes inference. */
public final class UiProjection {
 public final float[] road=new float[12],path=new float[12];
 private final float[] rotation=new float[9];
 public void update(float[] k,float roll,float pitch,float yaw){
  float cp=(float)Math.cos(pitch),sp=(float)Math.sin(pitch),sr=(float)Math.sin(roll),cr=(float)Math.cos(roll),sy=(float)Math.sin(yaw),cy=(float)Math.cos(yaw);
  // Preprocess returns transpose(rot), then vstack(R,t).transpose(): the two transposes cancel.
  rotation[0]=cp*cy;rotation[3]=sr*sp*cy-cr*sy;rotation[6]=cr*sp*cy+sr*sy;
  rotation[1]=cp*sy;rotation[4]=sr*sp*sy+cr*cy;rotation[7]=cr*sp*sy-sr*cy;
  rotation[2]=-sp;rotation[5]=sr*cp;rotation[8]=cr*cp;
  for(int row=0;row<3;row++)for(int col=0;col<4;col++){
   float a=0,b=0;
   for(int inner=0;inner<3;inner++){
    float r=col<3?rotation[inner*3+col]:0f;
    a+=k[row*3+inner]*r;
    b+=k[row*3+inner]*(col<3?r:inner==1?1.22f:0f);
   }
   road[row*4+col]=a;path[row*4+col]=b;
  }
 }
 public static void point(float[] p,float x,float y,float z,float w,float[] out,int offset){
  float a=0,b=0,depth=0;
  a+=p[0]*x;b+=p[4]*x;depth+=p[8]*x;
  a+=p[1]*y;b+=p[5]*y;depth+=p[9]*y;
  a+=p[2]*z;b+=p[6]*z;depth+=p[10]*z;
  a+=p[3]*w;b+=p[7]*w;depth+=p[11]*w;
  out[offset]=a/depth;out[offset+1]=b/depth;
 }
 public static void strip(float[] p,ArrayList<float[]> lane,float width,float[][] out){
  for(int i=0;i<lane.get(0).length;i++){
   float x=lane.get(1)[i],y=lane.get(2)[i],z=lane.get(0)[i];
   point(p,(float)(x-width/2.0),y,z,1,out[0],2*i);
   point(p,(float)(x+width/2.0),y,z,1,out[1],2*i);
  }
 }
 public static void lead(float[] p,float x,float y,float scale,float[] out){
  point(p,y*10f,1.32f,x*10f,1,out,0);
  point(p,y*10f-scale,1.32f+scale,x*10f,1,out,2);
  point(p,y*10f+scale,1.32f+scale,x*10f,1,out,4);
 }
}
