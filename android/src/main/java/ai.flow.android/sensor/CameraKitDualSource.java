package ai.flow.android.sensor;

import android.content.Context;
import android.graphics.ImageFormat;
import android.graphics.SurfaceTexture;
import android.media.Image;
import android.media.ImageReader;
import android.os.*;
import android.util.*;
import com.huawei.camera.camerakit.*;
import java.util.*;

/** CameraKit owns images until the synchronous sink returns; no image escapes its callback. */
final class CameraKitDualSource {
 static final int WIDE_WIDTH=640,WIDE_HEIGHT=480;
 interface Sink { void frame(int camera,int id,Image image); void failed(String detail); }
 final boolean timingEnabled=new java.io.File("/sdcard/flowpilot/tiempos-camara-prueba").isFile();
 final CameraIngressTrace[] ingress=new CameraIngressTrace[2];
 final Context context; final Sink sink; final int width,height; final long[] periods;
 final long[] lastCapture = new long[2];
 final int[] stabilizationResult=new int[]{Mode.ResultCode.RESULT_UNSUPPORTED_OPERATION,Mode.ResultCode.RESULT_UNSUPPORTED_OPERATION};
 final Handler ui=new Handler(Looper.getMainLooper());
 final ImageReader[] readers=new ImageReader[2]; final Mode[] modes=new Mode[2];
 final boolean[] configured=new boolean[2]; final long[] due=new long[2],received=new long[2],sent=new long[2],workNs=new long[2];
 final java.util.concurrent.atomic.AtomicIntegerArray seen=new java.util.concurrent.atomic.AtomicIntegerArray(2);
 // One ID sequence per camera. A shared one made each camera's IDs jump and let them go back.
 final TreeMap<Long,Integer> mainIds=new TreeMap<>(),wideIds=new TreeMap<>(); final int[] nextIds=new int[2]; long statsStart;
 HandlerThread thread; Handler frames; volatile boolean stopping; boolean started; boolean reportedActive; boolean errorDelivered; String failureDetail; boolean closing,closed; final List<Runnable> closeCallbacks=new ArrayList<>();
 CameraKitDualSource(Context context,int width,int height,int frequency,Sink sink){this.context=context;this.width=width;this.height=height;this.periods=new long[]{1_000_000_000L/frequency,1_000_000_000L/(new java.io.File("/sdcard/flowpilot/amplia-20hz").isFile()?frequency:Math.min(frequency,5))};this.sink=sink;}
 void start(){ui.post(this::open);}
 void open(){
  if(stopping)return;if(timingEnabled){ingress[0]=new CameraIngressTrace();ingress[1]=new CameraIngressTrace();}thread=new HandlerThread("PrexPilotDualCamera");thread.start();frames=new Handler(thread.getLooper());statsStart=System.nanoTime();
  try{
   CameraKit kit=CameraKit.getInstance(context);if(kit==null)throw new IllegalStateException("CameraKit unavailable");
   List<Integer> types=Arrays.asList(Mode.CameraType.BACK_MAIN,Mode.CameraType.BACK_WIDE);
   List<List<Integer>> combos=kit.getMultiViewCameraType();if(combos==null||!combos.contains(types))throw new IllegalStateException("Main+wide unsupported");
   List<ModeCharacteristics> cs=kit.getMultiViewModeCharacteristics(types);if(cs==null||cs.size()!=2)throw new IllegalStateException("Missing characteristics");
   List<ModeStateCallback> callbacks=new ArrayList<>();
   for(int n=0;n<2;n++){final int i=n;
    reportCaptureCapabilities(i,cs.get(i));
    List<Size> sizes=cs.get(i).getSupportedPreviewSizes(SurfaceTexture.class);
    int streamWidth=i==0?width:WIDE_WIDTH,streamHeight=i==0?height:WIDE_HEIGHT;
    if(sizes==null||!sizes.contains(new Size(streamWidth,streamHeight)))throw new IllegalStateException("Required size unsupported stream="+i);
    readers[i]=ImageReader.newInstance(streamWidth,streamHeight,ImageFormat.YUV_420_888,3);readers[i].setOnImageAvailableListener(r->consume(i,r),frames);
    callbacks.add(new ModeStateCallback(){
     public void onCreated(Mode m){ui.post(()->{if(stopping){m.release();return;}modes[i]=m;if(timingEnabled)reportNativeTimestampSource(i,m);if(modes[0]!=null&&modes[1]!=null)configure();});}
     public void onConfigured(Mode m){ui.post(()->{if(stopping)return;
      // The dual session opts out of Huawei stabilization when the public API permits it.
      try{
       List<Boolean> range=m.getModeCharacteristics().getParameterRange(RequestKey.HW_VIDEO_STABILIZATION);
       if(range!=null&&range.contains(Boolean.FALSE))stabilizationResult[i]=m.setParameter(RequestKey.HW_VIDEO_STABILIZATION,Boolean.FALSE);
       status("PREXPILOT camara: stream="+i+" stabilization requested OFF result="+stabilizationResult[i]);
      }catch(Throwable e){stabilizationResult[i]=Mode.ResultCode.RESULT_FAILED_UNKNOWN;Log.w("PREXPILOT","stabilization OFF unavailable",e);}
      configured[i]=true;if(configured[0]&&configured[1]&&!started){started=true;try{modes[0].startPreview();modes[1].startPreview();Log.i("PREXPILOT","CameraKit dual preview started");}catch(Throwable e){fail(e.toString());}}});}
     public void onCreateFailed(String id,int type,int error){fail("create stream="+i+" error="+error);}
     public void onConfigureFailed(Mode m,int error){fail("configure stream="+i+" error="+error);}
     public void onFatalError(Mode m,int error){fail("fatal stream="+i+" error="+error);}
    });
   }
   kit.createMultiViewMode(types,callbacks,Arrays.asList(ui,ui));
   ui.postDelayed(()->{if(!stopping&&(seen.get(0)==0||seen.get(1)==0))fail("No YUV images on both cameras within10s");},10000);
  }catch(Throwable e){fail(e.toString());}
 }
 // Inventory only: advertised CameraKit parameters do not establish physical sensor cadence.
 void reportCaptureCapabilities(int stream,ModeCharacteristics characteristics){
  StringBuilder text=new StringBuilder("PREXPILOT captura capacidades: stream=").append(stream);
  android.hardware.camera2.CaptureRequest.Key<android.util.Range<Integer>> fpsKey=android.hardware.camera2.CaptureRequest.CONTROL_AE_TARGET_FPS_RANGE;
  boolean fpsSupported=false;
  try{
   List<android.hardware.camera2.CaptureRequest.Key<?>> keys=characteristics.getSupportedParameters();
   List<String> names=new ArrayList<>();if(keys!=null)for(android.hardware.camera2.CaptureRequest.Key<?> key:keys)names.add(key.getName());
   fpsSupported=keys!=null&&keys.contains(fpsKey);
   text.append(" requestKeys=").append(names).append(" targetFpsSupported=").append(fpsSupported);
  }catch(Throwable e){text.append(" requestKeysError=").append(e.getClass().getSimpleName());}
  if(fpsSupported)try{text.append(" targetFpsRanges=").append(characteristics.getParameterRange(fpsKey));}
  catch(Throwable e){text.append(" targetFpsRangesError=").append(e.getClass().getSimpleName());}
  try{
   android.util.Range<Integer>[] ranges=characteristics.get(android.hardware.camera2.CameraCharacteristics.CONTROL_AE_AVAILABLE_TARGET_FPS_RANGES);
   text.append(" camera2FpsRanges=").append(Arrays.toString(ranges));
  }catch(Throwable e){text.append(" camera2FpsError=").append(e.getClass().getSimpleName());}
  text.append(" captureParametersChanged=false");status(text.toString());
 }
 // Read static metadata for the actual Mode ID through CameraManager, not
 // the restricted CameraKit ModeCharacteristics parameter wrapper.
 void reportNativeTimestampSource(int stream,Mode mode){
  StringBuilder text=new StringBuilder("PREXPILOT native camera timestamp: stream=").append(stream);
  try{
   String id=mode.getCameraId();text.append(" modeCameraId=").append(id);
   android.hardware.camera2.CameraManager manager=(android.hardware.camera2.CameraManager)context.getSystemService(Context.CAMERA_SERVICE);
   android.hardware.camera2.CameraCharacteristics characteristics=manager.getCameraCharacteristics(id);
   Integer source=characteristics.get(android.hardware.camera2.CameraCharacteristics.SENSOR_INFO_TIMESTAMP_SOURCE);
   ingress[stream].source(source==null?-1:source);text.append(" halDeclaredTimestampSource=").append(source);
   text.append(" imageTimestampPreservationVerified=false captureParametersChanged=false");
  }catch(Throwable e){text.append(" nativeTimestampSourceError=").append(e.getClass().getSimpleName());}
  status(text.toString());
 }
 void configure(){for(int i=0;i<2;i++)try{
  final int stream=i;
  com.huawei.camera.camerakit.ModeConfig.Builder builder=modes[i].getModeConfigBuilder();
  builder.addPreviewSurface(readers[i].getSurface());
  if(timingEnabled)builder.setStateCallback(new ActionStateCallback(){
   public void onParameters(Mode mode,int state,ActionStateCallback.ParametersResult result){
    long now=System.nanoTime();
    try{
     Long stamp=result.getResultValue(android.hardware.camera2.CaptureResult.SENSOR_TIMESTAMP);
     Long exposure=result.getResultValue(android.hardware.camera2.CaptureResult.SENSOR_EXPOSURE_TIME);
     Long duration=result.getResultValue(android.hardware.camera2.CaptureResult.SENSOR_FRAME_DURATION);
     Byte depth=result.getResultValue(android.hardware.camera2.CaptureResult.REQUEST_PIPELINE_DEPTH);
     ingress[stream].metadata(stamp==null?-1:stamp,now,exposure==null?-1:exposure,duration==null?-1:duration,depth==null?-1:depth);
    }catch(Throwable e){ingress[stream].metadataError();}
   }
  },frames);
  modes[i].configure();}catch(Throwable e){fail(e.toString());return;}}
 void consume(int i,ImageReader r){
  long enteredNano=timingEnabled?System.nanoTime():0;
  long enteredBoot=timingEnabled?android.os.SystemClock.elapsedRealtimeNanos():0;
  try(Image image=r.acquireLatestImage()){
  if(image==null||stopping)return;long acquiredNano=timingEnabled?System.nanoTime():0;
  received[i]++;long timestamp=image.getTimestamp();
  if(timestamp<=0)throw new IllegalStateException("Invalid camera timestamp");
  lastCapture[i]=timestamp;
  long period=periods[i];if(timestamp+period/4<due[i]){
   if(timingEnabled)ingress[i].image(timestamp,enteredNano,acquiredNano,enteredBoot,0,acquiredNano,false);
   return;
  }due[i]=Math.max(due[i]+period,timestamp);
  TreeMap<Long,Integer> ids=i==0?mainIds:wideIds;Integer id=ids.get(timestamp);if(id==null){id=nextIds[i]++;ids.put(timestamp,id);while(ids.size()>16)ids.pollFirstEntry();}
  long workStart=System.nanoTime();sink.frame(i,id,image);long workEnd=System.nanoTime();workNs[i]+=workEnd-workStart;sent[i]++;seen.set(i,1);
  if(timingEnabled)ingress[i].image(timestamp,enteredNano,acquiredNano,enteredBoot,workStart,workEnd,true);
  if(!reportedActive&&seen.get(0)>0&&seen.get(1)>0){reportedActive=true;status("PREXPILOT camara: CameraKit dual activo (YUV publicado en ambas)");}
  long now=System.nanoTime();if(now-statsStart>=5_000_000_000L){double seconds=(now-statsStart)/1e9;
   status(String.format(Locale.ROOT,"PREXPILOT camara: CameraKit dual "+(reportedActive?"activo":"pendiente")+"; stabilization OFF="+Arrays.toString(stabilizationResult)+"; main received=%.1f published=%.1f work=%.1fms; wide received=%.1f published=%.1f work=%.1fms",received[0]/seconds,sent[0]/seconds,sent[0]>0?workNs[0]/1e6/sent[0]:0,received[1]/seconds,sent[1]/seconds,sent[1]>0?workNs[1]/1e6/sent[1]:0));
   status("PREXPILOT tiempos camara: principal_ns="+lastCapture[0]+" amplia_ns="+lastCapture[1]+" local_ns="+now+" elapsed_ns="+android.os.SystemClock.elapsedRealtimeNanos());
   if(timingEnabled)for(int stream=0;stream<2;stream++){
    String report="PREXCAMTIMING "+ingress[stream].take(stream);
    Log.i("PREXPILOT",report);System.out.println(report); // no extra file I/O on the camera thread
   }
   statsStart=now;Arrays.fill(received,0);Arrays.fill(sent,0);Arrays.fill(workNs,0);
  }
 }catch(Throwable e){fail("frame stream="+i+" "+e);}}
 void status(String text){
  long statusStart=timingEnabled?System.nanoTime():0;
  Log.i("PREXPILOT",text);System.out.println(text);
  try(java.io.FileOutputStream file=new java.io.FileOutputStream(new java.io.File(context.getExternalFilesDir(null),"dual-camera-status.txt"))){file.write((System.currentTimeMillis()+" "+text+"\n").getBytes(java.nio.charset.StandardCharsets.UTF_8));}catch(Exception e){Log.w("PREXPILOT","dual status file",e);}
  if(timingEnabled&&ingress[0]!=null)ingress[0].statusCost(System.nanoTime()-statusStart);
 }
 void fail(String detail){ui.post(()->{if(stopping||errorDelivered)return;errorDelivered=true;failureDetail=detail;status("PREXPILOT camara: fallback CameraX: "+detail);sink.failed(detail);});}
 void stop(Runnable completed){stopping=true;ui.post(()->{
  if(closed){completed.run();return;}closeCallbacks.add(completed);if(closing)return;closing=true;
  for(Mode m:modes)if(m!=null)try{m.stopPreview();m.release();}catch(Throwable e){Log.w("PREXPILOT","CameraKit release",e);}
  Runnable cleanup=()->{status(errorDelivered?"PREXPILOT camara: fallback CameraX: "+failureDetail:"PREXPILOT camara: CameraKit dual detenido");for(ImageReader r:readers)if(r!=null)r.close();if(thread!=null)thread.quitSafely();ui.post(()->{closed=true;for(Runnable callback:closeCallbacks)callback.run();closeCallbacks.clear();});};
  if(frames!=null)frames.post(cleanup);else cleanup.run();
 });}
}
