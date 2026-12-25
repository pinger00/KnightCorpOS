package ai.flow.android.routes;
import android.app.Activity;
import android.hardware.camera2.*;
import android.os.Handler;
import android.view.Surface;
import java.util.Collections;
/** Preview only while the recorder is stopped; never shares an open camera with it. */
final class LivePreview {
    final Activity activity; final Handler handler;
    CameraDevice camera; CameraCaptureSession session; boolean opening, closing; Runnable afterClose;
    LivePreview(Activity activity, Handler handler){this.activity=activity;this.handler=handler;}
    boolean active(){return opening||camera!=null;}
    void open(Surface surface){
        if(active()||closing||surface==null||!surface.isValid()||RecorderService.instance!=null)return;
        if(!ModeGuard.acquire(activity))return;
        try{
            CameraManager manager=activity.getSystemService(CameraManager.class);String id=null;
            for(String candidate:manager.getCameraIdList())if(Integer.valueOf(CameraCharacteristics.LENS_FACING_BACK).equals(manager.getCameraCharacteristics(candidate).get(CameraCharacteristics.LENS_FACING))){id=candidate;break;}
            if(id==null){ModeGuard.release();return;}
            opening=true;
            manager.openCamera(id,new CameraDevice.StateCallback(){
                public void onOpened(CameraDevice device){opening=false;camera=device;if(closing||!surface.isValid()){device.close();return;}try{
                    device.createCaptureSession(Collections.singletonList(surface),new CameraCaptureSession.StateCallback(){
                        public void onConfigured(CameraCaptureSession configured){if(closing||camera!=device||!surface.isValid()){configured.close();return;}session=configured;try{CaptureRequest.Builder request=device.createCaptureRequest(CameraDevice.TEMPLATE_PREVIEW);request.addTarget(surface);request.set(CaptureRequest.CONTROL_MODE,CaptureRequest.CONTROL_MODE_AUTO);configured.setRepeatingRequest(request.build(),new CameraCaptureSession.CaptureCallback(){public void onCaptureCompleted(CameraCaptureSession s,CaptureRequest r,TotalCaptureResult result){ai.flow.common.DebugSignals.cameraFrame();ai.flow.common.DebugSignals.cameraSource="phone_live";}},handler);}catch(Exception e){close(null);}}
                        public void onConfigureFailed(CameraCaptureSession s){s.close();close(null);}
                    },handler);
                }catch(Exception e){close(null);}}
                public void onClosed(CameraDevice device){camera=null;opening=false;finishClose();}
                public void onDisconnected(CameraDevice device){device.close();}
                public void onError(CameraDevice device,int error){ai.flow.android.debug.DebugRuntime.event("preview_camera_error","code_"+error);device.close();}
            },handler);
        }catch(Exception e){opening=false;finishClose();}
    }
    void close(Runnable next){
        afterClose=next;closing=true;
        if(session!=null){try{session.stopRepeating();session.abortCaptures();}catch(Exception ignored){}session.close();session=null;}
        if(camera!=null)camera.close();else if(!opening)finishClose();
    }
    void finishClose(){closing=false;if(RecorderService.instance==null)ModeGuard.release();Runnable callback=afterClose;afterClose=null;if(callback!=null)callback.run();}
}
