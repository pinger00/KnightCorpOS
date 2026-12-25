package ai.flow.android.sensor;

import ai.flow.common.ParamsInterface;
import ai.flow.common.Path;
import ai.flow.common.transformations.Camera;
import ai.flow.definitions.Definitions;
import ai.flow.modeld.messages.MsgFrameData;
import ai.flow.sensor.SensorInterface;
import ai.flow.sensor.messages.MsgFrameBuffer;
import android.Manifest;
import android.annotation.SuppressLint;
import android.content.Context;
import android.content.pm.PackageManager;
import android.hardware.camera2.CaptureRequest;
import android.hardware.camera2.CameraCharacteristics;
import android.hardware.camera2.CameraCaptureSession;
import android.hardware.camera2.TotalCaptureResult;
import android.os.Build;
import android.util.Range;
import android.util.Size;
import android.view.Surface;
import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import androidx.annotation.RequiresApi;
import androidx.camera.camera2.interop.Camera2Interop;
import androidx.camera.camera2.interop.Camera2CameraInfo;
import androidx.camera.core.*;
import androidx.camera.lifecycle.ProcessCameraProvider;
import androidx.core.app.ActivityCompat;
import androidx.core.content.ContextCompat;
import androidx.fragment.app.Fragment;
import com.google.common.util.concurrent.ListenableFuture;
import messaging.ZMQPubHandler;
import org.capnproto.PrimitiveList;
import org.opencv.core.Core;

import java.io.File;
import java.io.IOException;
import java.nio.ByteBuffer;
import java.text.SimpleDateFormat;
import java.util.Arrays;
import java.util.Date;
import java.util.TimeZone;
import java.util.concurrent.ExecutionException;

import android.media.Image;
import android.media.MediaCodec;
import android.media.MediaExtractor;
import android.media.MediaFormat;

import static ai.flow.android.sensor.Utils.fillYUVBuffer;
import static ai.flow.common.BufferUtils.byteToFloat;
import static ai.flow.common.transformations.Camera.CAMERA_TYPE_ROAD;
import static ai.flow.common.transformations.Camera.fcamIntrinsicParam;

public class CameraManager extends SensorInterface {

    private ImageAnalysis liveAnalysis;
    private final android.os.Handler rotationHandler=new android.os.Handler(android.os.Looper.getMainLooper());
    private volatile int appliedRotation=-1;
    private int reportedFrameRotation=-1;
    private final Runnable rotationPoll=new Runnable(){public void run(){
        if(liveAnalysis==null)return;
        updateAnalysisRotation();rotationHandler.postDelayed(this,250);
    }};
    private void updateAnalysisRotation(){
        int next=landscapeRotation();
        if(liveAnalysis!=null&&next!=appliedRotation){
            liveAnalysis.setTargetRotation(next);appliedRotation=next;
            ai.flow.common.DebugSignals.event("camera_target_rotation",Integer.toString(next));
        }
    }
    private android.hardware.display.DisplayManager displayManager;
    private final android.hardware.display.DisplayManager.DisplayListener displayListener = new android.hardware.display.DisplayManager.DisplayListener() {
        public void onDisplayAdded(int id) {} public void onDisplayRemoved(int id) {}
        public void onDisplayChanged(int id) { updateAnalysisRotation(); }
    };
    private int landscapeRotation() {
        int rotation=((android.view.WindowManager)context.getSystemService(Context.WINDOW_SERVICE)).getDefaultDisplay().getRotation();
        return rotation==Surface.ROTATION_270?Surface.ROTATION_270:Surface.ROTATION_90;
    }
    public ProcessCameraProvider cameraProvider;
    public String frameDataTopic, frameBufferTopic;
    public ZMQPubHandler ph;
    public boolean running = false;
    public int W = Camera.frameSize[0];
    public int H = Camera.frameSize[1];
    public MsgFrameData msgFrameData = new MsgFrameData(CAMERA_TYPE_ROAD);
    public MsgFrameBuffer msgFrameBuffer;
    public PrimitiveList.Float.Builder K = msgFrameData.intrinsics;
    public int frequency;
    public int frameID = 0;
    public boolean recording = false;
    public Context context;
    public ParamsInterface params = ParamsInterface.getInstance();
    public Fragment lifeCycleFragment;
    int cameraType;
    CameraControl cameraControl;
    SimpleDateFormat df = new SimpleDateFormat("yyyy-MM-dd--HH-mm-ss.SSS");
    ByteBuffer yuvBuffer;
    ai.flow.common.FrameRing frameRing;
    MsgFrameBuffer addrFrameBuffer;
    String videoFileName, vidFilePath, videoLockPath;
    File lockFile;

    @SuppressLint("RestrictedApi")
    public VideoCapture videoCapture = new VideoCapture.Builder()
            .setTargetResolution(new Size(Camera.frameSize[0], Camera.frameSize[1]))
            .setVideoFrameRate(20)
            .setBitRate(2000_000)
            .setTargetRotation(Surface.ROTATION_90)
            .build();

    public CameraManager(Context context, int frequency){
        System.loadLibrary(Core.NATIVE_LIBRARY_NAME);
        df.setTimeZone(TimeZone.getTimeZone("UTC"));
        this.context = context;
        this.frequency = frequency;
        this.periodNs = 1_000_000_000L / frequency;

        this.frameDataTopic = "roadCameraState";
        this.frameBufferTopic = "roadCameraBuffer";

        msgFrameBuffer = new MsgFrameBuffer(W * H * 3/2, CAMERA_TYPE_ROAD);
        yuvBuffer = msgFrameBuffer.frameBuffer.getImage().asByteBuffer();
        // PrexPilot: frames shared by address instead of copied through the bus (see FrameRing). On by default;
        // /sdcard/flowpilot/frame-copy brings the old copy back (nothing in Termux reads the pixels).
        if (!new java.io.File("/sdcard/flowpilot/frame-copy").isFile()) {
            ai.flow.common.FrameRing ring = new ai.flow.common.FrameRing(W * H * 3 / 2);
            if (ring.usable()) { frameRing = ring; addrFrameBuffer = new MsgFrameBuffer(0, CAMERA_TYPE_ROAD); }
            android.util.Log.i("PREXPILOT", "camara: fotogramas por dirección " + (frameRing != null ? "activos" : "no disponibles"));
        }
        msgFrameBuffer.frameBuffer.setEncoding(Definitions.FrameBuffer.Encoding.YUV);
        msgFrameBuffer.frameBuffer.setFrameHeight(H);
        msgFrameBuffer.frameBuffer.setFrameWidth(W);

        ph = new ZMQPubHandler();
        ph.createPublishers(Arrays.asList(frameDataTopic, frameBufferTopic));

        // Read the per-open option on the same thread that owns this Params client.
        // CameraX callbacks and GL rendering only consume the immutable result.
        dashcamAtOpen = !new File(NO_DASHCAM).exists()
                && !(params.exists("FlowpilotEnabledToggle") && params.getBool("FlowpilotEnabledToggle"));
        loadIntrinsics();
    }

    // With nobody calibrating, CameraMatrix holds the nominal 910 px, but the P30 main camera is a 5.56 mm lens on a
    // 7.3 mm-wide sensor (camera HAL), 975 px at 1280 wide. With 910 the model sees the road 7 % small (narrower
    // lanes and a lower plan speed than the GPS). A matrix that is not the nominal one (chessboard) is kept;
    // /sdcard/flowpilot/focal-nominal brings 910 back for comparison.
    static final double MAIN_FOCAL_MM = 5.56, MAIN_SENSOR_W_MM = 7.3;

    // Lens and sensor width read from this phone's first back camera (the main one, the same LivePreview and the
    // recorder open), so another model gets its own focal instead of the P30's. On the P30 the HAL gives exactly 5.56
    // / 7.3. The P30's values stay as the fallback when the HAL gives nothing or a field of view outside 50-85 degrees
    // across (that would be a wide or tele lens, not the main).
    String opticsSource = "P30 por defecto";
    double[] mainOptics() {
        try {
            android.hardware.camera2.CameraManager cm = context.getSystemService(android.hardware.camera2.CameraManager.class);
            for (String id : cm.getCameraIdList()) {
                CameraCharacteristics cc = cm.getCameraCharacteristics(id);
                if (!Integer.valueOf(CameraCharacteristics.LENS_FACING_BACK).equals(cc.get(CameraCharacteristics.LENS_FACING))) continue;
                float[] fl = cc.get(CameraCharacteristics.LENS_INFO_AVAILABLE_FOCAL_LENGTHS);
                android.util.SizeF size = cc.get(CameraCharacteristics.SENSOR_INFO_PHYSICAL_SIZE);
                android.util.Size pix = cc.get(CameraCharacteristics.SENSOR_INFO_PIXEL_ARRAY_SIZE);
                android.graphics.Rect act = cc.get(CameraCharacteristics.SENSOR_INFO_ACTIVE_ARRAY_SIZE);
                if (fl == null || fl.length == 0 || fl[0] <= 0 || size == null || size.getWidth() <= 0) break;
                double w = size.getWidth();
                if (pix != null && act != null && pix.getWidth() > 0) w *= (double) act.width() / pix.getWidth();   // only the active pixels
                double fov = 2 * Math.toDegrees(Math.atan(w / 2 / fl[0]));
                if (fov < 50 || fov > 85) { opticsSource = String.format(java.util.Locale.ROOT, "P30 por defecto (cámara %s: %.0f grados)", id, fov); break; }
                opticsSource = String.format(java.util.Locale.ROOT, "cámara %s: %.2f mm, sensor %.2f mm", id, fl[0], w);
                return new double[]{fl[0], w};
            }
        } catch (Exception e) {
            opticsSource = "P30 por defecto (" + e.getClass().getSimpleName() + ")";
        }
        return new double[]{MAIN_FOCAL_MM, MAIN_SENSOR_W_MM};
    }

    public void loadIntrinsics(){
        float[] cameraMatrix = params.exists(fcamIntrinsicParam) ? byteToFloat(params.getBytes(fcamIntrinsicParam)) : null;
        boolean nominal = cameraMatrix == null || cameraMatrix.length != 9 || cameraMatrix[0] == Camera.f_focal_length;
        if (nominal && !new File("/sdcard/flowpilot/focal-nominal").exists()) {
            double[] o = mainOptics();
            float f = (float) (W * o[0] / o[1]);
            cameraMatrix = new float[]{f, 0, W / 2f, 0, f, H / 2f, 0, 0, 1};
        }
        if (cameraMatrix == null) return;
        System.out.println(String.format(java.util.Locale.ROOT, "PREXPILOT camara principal: focal %.1f px (%s)", cameraMatrix[0],
                cameraMatrix[0] == Camera.f_focal_length ? "nominal" : nominal ? "lente y sensor del HAL, " + opticsSource : "calibrada"));
        updateProperty("intrinsics", cameraMatrix);
    }

    public void setIntrinsics(float[] intrinsics){
        K.set(0, intrinsics[0]);
        K.set(2, intrinsics[2]);
        K.set(4,intrinsics[4]);
        K.set(5, intrinsics[5]);
        K.set(8, 1f);
    }

    public void setLifeCycleFragment(Fragment lifeCycleFragment){
        this.lifeCycleFragment = lifeCycleFragment;
    }

    // Prexpilot: practice mode. If this file exists, frames come from the video instead of the camera,
    // through the same messages, so the whole pipeline (model, planner, UI) runs on recorded roads.
    public static final String VIDEO_SOURCE = "/sdcard/flowpilot/video.mp4";
    Thread videoThread;
    public static final String DUAL_CAMERA = "/sdcard/flowpilot/doble-camara";
    CameraKitDualSource dualCamera;
    boolean disposing, pendingDualRestart;
    MsgFrameData wideFrameData;
    MsgFrameBuffer wideFrameBuffer;
    ByteBuffer wideYuvBuffer;
    ai.flow.common.FrameRing wideRing;
    MsgFrameBuffer wideAddrBuffer;
    final boolean[] dualLayoutLogged = new boolean[2];
    final byte[] dualRow = new byte[W], dualU = new byte[W], dualV = new byte[W];

    void startDualCamera() {
        if (wideFrameData == null) {
            wideFrameData = new MsgFrameData(Camera.CAMERA_TYPE_WIDE_ROAD);
            wideFrameBuffer = new MsgFrameBuffer(CameraKitDualSource.WIDE_WIDTH * CameraKitDualSource.WIDE_HEIGHT * 3 / 2, Camera.CAMERA_TYPE_WIDE_ROAD);
            wideYuvBuffer = wideFrameBuffer.getImageBuffer();
            // Ultra-wide through its own leased ring: each slot carries its frameId and capture time, so the model
            // gets the exact capture time of the very pixels it uses (no state/buffer pairing by order).
            ai.flow.common.FrameRing wr = new ai.flow.common.FrameRing(CameraKitDualSource.WIDE_WIDTH * CameraKitDualSource.WIDE_HEIGHT * 3 / 2, "wide");
            if (wr.usable()) { wideRing = wr; wideAddrBuffer = new MsgFrameBuffer(0, Camera.CAMERA_TYPE_WIDE_ROAD); }
            ph.createPublishers(Arrays.asList("wideRoadCameraState", "wideRoadCameraBuffer"));
            // Wide intrinsics remain unknown; never copy the main-camera calibration.
        }
        dualCamera = new CameraKitDualSource(context, W, H, frequency, new CameraKitDualSource.Sink() {
            public void frame(int camera, int id, Image image) {
                if (!running) return;
                MsgFrameData data = camera == 0 ? msgFrameData : wideFrameData;
                // Main stream through the FrameRing too: event photos need the exact frame the model saw.
                ai.flow.common.FrameRing fr = camera == 0 ? frameRing : wideRing;
                boolean ring = fr != null;
                MsgFrameBuffer buffer = camera == 0 ? (ring ? addrFrameBuffer : msgFrameBuffer) : (ring ? wideAddrBuffer : wideFrameBuffer);
                ByteBuffer pixels = ring ? null : (camera == 0 ? yuvBuffer : wideYuvBuffer);   // ring slot taken after the checks
                int width = camera == 0 ? W : CameraKitDualSource.WIDE_WIDTH;
                int height = camera == 0 ? H : CameraKitDualSource.WIDE_HEIGHT;
                if (image.getWidth() != width || image.getHeight() != height ||
                        !image.getCropRect().equals(new android.graphics.Rect(0, 0, width, height)))
                    throw new IllegalArgumentException("Unexpected CameraKit dimensions/crop");
                if (ring) { pixels = fr.beginWrite(); if (pixels == null) return; }   // next slot leased: drop this frame
                try {
                Image.Plane[] p = image.getPlanes();
                boolean direct = YuvPlanePacker.tryContiguousNv21(p[0].getBuffer(), p[0].getRowStride(), p[0].getPixelStride(),
                        p[1].getBuffer(), p[1].getRowStride(), p[1].getPixelStride(),
                        p[2].getBuffer(), p[2].getRowStride(), p[2].getPixelStride(), width, height, pixels);
                if (!direct) YuvPlanePacker.pack(p[0].getBuffer(), p[0].getRowStride(), p[0].getPixelStride(),
                        p[1].getBuffer(), p[1].getRowStride(), p[1].getPixelStride(),
                        p[2].getBuffer(), p[2].getRowStride(), p[2].getPixelStride(), width, height, pixels, dualRow, dualU, dualV);
                if (!dualLayoutLogged[camera]) {
                    dualLayoutLogged[camera] = true;
                    android.util.Log.i("PREXPILOT", "PREXPILOT camara: stream=" + camera + " " + width + "x" + height + " packing=" + (direct ? "contiguous NV21" : "generic strides"));
                }
                buffer.frameBuffer.setEncoding(Definitions.FrameBuffer.Encoding.YUV);
                buffer.frameBuffer.setFrameWidth(width); buffer.frameBuffer.setFrameHeight(height);
                buffer.frameBuffer.setYWidth(width); buffer.frameBuffer.setYHeight(height);
                buffer.frameBuffer.setYPixelStride(1); buffer.frameBuffer.setStride(width);
                buffer.frameBuffer.setUvWidth(width / 2); buffer.frameBuffer.setUvHeight(height / 2);
                buffer.frameBuffer.setUvPixelStride(2);
                buffer.frameBuffer.setUOffset(width * height + 1); buffer.frameBuffer.setVOffset(width * height);
                if (ring) { buffer.setImageBufferAddress(fr.writingAddress()); fr.endWrite(id, image.getTimestamp()); }
                } catch (RuntimeException e) { if (ring) fr.abortWrite(); throw e; }
                data.frameData.setFrameId(id); data.frameData.setTimestampSof(image.getTimestamp());
                // Synchronous serialization/send completes before Image.close and reuse.
                ph.publishBuffer(camera == 0 ? "roadCameraState" : "wideRoadCameraState", data.serialize(true));
                ph.publishBuffer(camera == 0 ? "roadCameraBuffer" : "wideRoadCameraBuffer", buffer.serialize(true));
                if(camera==0)ai.flow.common.DebugSignals.cameraFrame();
            }
            public void failed(String detail) {
                android.util.Log.e("PREXPILOT", "PREXPILOT camara: fallback CameraX: " + detail);
                System.out.println("PREXPILOT camara: fallback CameraX: " + detail);
                CameraKitDualSource failed = dualCamera;
                if (failed == null) return;
                failed.stop(() -> {
                    if (dualCamera == failed) dualCamera = null;
                    if (running && !disposing) startLegacyCamera();
                });
            }
        });
        dualCamera.start();
    }


    final java.util.concurrent.ExecutorService analysisExecutor = java.util.concurrent.Executors.newSingleThreadExecutor();
    long nextDueNs = 0;
    long statStartNs = 0, statFrames = 0, statSent = 0, statWorkNs = 0;
    long periodNs;

    // Create this file to turn the dashcam recording off (A/B measurements, or to save the CPU).
    public static final String NO_DASHCAM = "/sdcard/flowpilot/sin-dashcam";

    // Experimental, read on camera startup. Removing this file restores CameraX defaults.
    public static final String CAMERA_LITE = "/sdcard/flowpilot/camera-lite";
    public static final String FOCO_FIJO = "/sdcard/flowpilot/foco-fijo";

    private static boolean hasMode(int[] modes, int wanted) {
        if (modes == null) return false;
        for (int mode : modes) if (mode == wanted) return true;
        return false;
    }

    @SuppressLint("UnsafeOptInUsageError")
    private void configureCameraLite(Camera2Interop.Extender<ImageAnalysis> ext, CameraInfo info, CameraXFrameTrace trace) {
        boolean lite = new File(CAMERA_LITE).isFile();
        Camera2CameraInfo camera = Camera2CameraInfo.from(info);
        fijarEnfoque(ext, camera);
        if(trace!=null){try{Integer source=camera.getCameraCharacteristic(CameraCharacteristics.SENSOR_INFO_TIMESTAMP_SOURCE);
            trace.source(source==null?-1:source);}catch(RuntimeException unavailable){trace.metadataError();}}
        if (lite) {
        setOffIfSupported(ext, camera, CaptureRequest.NOISE_REDUCTION_MODE,
                CameraCharacteristics.NOISE_REDUCTION_AVAILABLE_NOISE_REDUCTION_MODES,
                CaptureRequest.NOISE_REDUCTION_MODE_OFF);
        setOffIfSupported(ext, camera, CaptureRequest.EDGE_MODE,
                CameraCharacteristics.EDGE_AVAILABLE_EDGE_MODES, CaptureRequest.EDGE_MODE_OFF);
        setOffIfSupported(ext, camera, CaptureRequest.CONTROL_VIDEO_STABILIZATION_MODE,
                CameraCharacteristics.CONTROL_AVAILABLE_VIDEO_STABILIZATION_MODES,
                CaptureRequest.CONTROL_VIDEO_STABILIZATION_MODE_OFF);
        setOffIfSupported(ext, camera, CaptureRequest.LENS_OPTICAL_STABILIZATION_MODE,
                CameraCharacteristics.LENS_INFO_AVAILABLE_OPTICAL_STABILIZATION,
                CaptureRequest.LENS_OPTICAL_STABILIZATION_MODE_OFF);
        }
        final java.util.concurrent.atomic.AtomicBoolean logged = new java.util.concurrent.atomic.AtomicBoolean();
        ext.setSessionCaptureCallback(new CameraCaptureSession.CaptureCallback() {
            @Override public void onCaptureCompleted(@NonNull CameraCaptureSession session,
                    @NonNull CaptureRequest request, @NonNull TotalCaptureResult result) {
                if(trace!=null){
                    long callbackNano=System.nanoTime(),callbackBoot=android.os.SystemClock.elapsedRealtimeNanos();
                    try{
                        Long stamp=result.get(android.hardware.camera2.CaptureResult.SENSOR_TIMESTAMP);
                        Long exp=result.get(android.hardware.camera2.CaptureResult.SENSOR_EXPOSURE_TIME);
                        Long duration=result.get(android.hardware.camera2.CaptureResult.SENSOR_FRAME_DURATION);
                        Byte depth=result.get(android.hardware.camera2.CaptureResult.REQUEST_PIPELINE_DEPTH);
                        trace.metadata(stamp==null?0:stamp,callbackNano,callbackBoot,exp==null?0:exp,duration==null?0:duration,depth==null?-1:depth.intValue()&255);
                    }catch(RuntimeException unavailable){trace.metadataError();}
                }
                if (logged.compareAndSet(false, true)) {
                    android.util.Log.i("PREXPILOT", "camera-profile lite=" + lite + " actual: noise=" + result.get(android.hardware.camera2.CaptureResult.NOISE_REDUCTION_MODE)
                            + " edge=" + result.get(android.hardware.camera2.CaptureResult.EDGE_MODE)
                            + " videoStab=" + result.get(android.hardware.camera2.CaptureResult.CONTROL_VIDEO_STABILIZATION_MODE)
                            + " opticalStab=" + result.get(android.hardware.camera2.CaptureResult.LENS_OPTICAL_STABILIZATION_MODE)
                            + " af=" + result.get(android.hardware.camera2.CaptureResult.CONTROL_AF_MODE)
                            + " foco=" + result.get(android.hardware.camera2.CaptureResult.LENS_FOCUS_DISTANCE));
                }
            }
        });
    }

    /** Enfoque fijo al infinito. CameraX deja el autoenfoque continuo y cancelFocusAndMetering solo cancela el enfoque
     * por toque: con lluvia, el P30 enfocaría las gotas del parabrisas. */
    @SuppressLint("UnsafeOptInUsageError")
    private static void fijarEnfoque(Camera2Interop.Extender<ImageAnalysis> ext, Camera2CameraInfo camera) {
        // Los mejores viajes (hasta la 1.82) iban con autoenfoque. El foco fijo solo con /sdcard/flowpilot/foco-fijo
        // (Opciones), al reabrir la app.
        if (!new java.io.File(FOCO_FIJO).exists()) { android.util.Log.i("PREXPILOT", "camera-enfoque: autoenfoque (como la 1.82)"); return; }
        Float min = camera.getCameraCharacteristic(CameraCharacteristics.LENS_INFO_MINIMUM_FOCUS_DISTANCE);
        if (min == null || min <= 0f) { android.util.Log.i("PREXPILOT", "camera-enfoque: lente de foco fijo"); return; }
        ext.setCaptureRequestOption(CaptureRequest.CONTROL_AF_MODE, CaptureRequest.CONTROL_AF_MODE_OFF);
        ext.setCaptureRequestOption(CaptureRequest.LENS_FOCUS_DISTANCE, 0f);
        android.util.Log.i("PREXPILOT", "camera-enfoque: autoenfoque OFF, foco al infinito (mínima " + min + " dioptrías)");
    }

    @SuppressLint("UnsafeOptInUsageError")
    private static void setOffIfSupported(Camera2Interop.Extender<ImageAnalysis> ext,
            Camera2CameraInfo camera, CaptureRequest.Key<Integer> requestKey,
            CameraCharacteristics.Key<int[]> modesKey, int off) {
        boolean supported = hasMode(camera.getCameraCharacteristic(modesKey), off);
        if (supported) ext.setCaptureRequestOption(requestKey, off);
        android.util.Log.i("PREXPILOT", "camera-lite " + requestKey.getName()
                + (supported ? " requested OFF" : " unchanged: OFF unavailable"));
    }

    // One or the other: with "Activar PrexPilot" on, the camera is all for the model (the P30's
    // LIMITED camera drops analysis to 5 fps while recording); with it off, PrexPilot is a dashcam.
    // Read when the camera starts, so a change applies the next time the app opens.
    private final boolean dashcamAtOpen;
    public boolean dashcamEnabled() {
        return !new File(NO_DASHCAM).exists() && dashcamAtOpen;
    }

    public boolean videoMode() {
        return new File(VIDEO_SOURCE).isFile();
    }

    public void start() {
        ai.flow.common.DebugSignals.cameraSource=videoMode()?"file_video":"phone_live";
        ai.flow.common.DebugSignals.event("camera_start_requested",ai.flow.common.DebugSignals.cameraSource);
        if (running)
            return;
        if (disposing) return;
        if (dualCamera != null) { if (dualCamera.stopping) pendingDualRestart = true; return; }
        running = true;
        if (videoMode()) {
            videoThread = new Thread(this::runVideoSource, "prexpilot-video");
            videoThread.start();
            return;
        }
        if (new File(DUAL_CAMERA).isFile() && !dashcamEnabled()) {
            startDualCamera();
            return;
        }
        startLegacyCamera();
    }

    void startLegacyCamera() {
        if (!running || disposing) return;
        ListenableFuture<ProcessCameraProvider> cameraProviderFuture = ProcessCameraProvider.getInstance(context);
        cameraProviderFuture.addListener(new Runnable() {
            @Override
            public void run() {
                try {
                    cameraProvider = cameraProviderFuture.get();
                    if (running && !disposing) bindUseCases(cameraProvider);
                } catch (ExecutionException | InterruptedException e) {
                    e.printStackTrace();
                }
            }
        }, ContextCompat.getMainExecutor(context));
    }

    @SuppressLint({"RestrictedApi", "UnsafeOptInUsageError"})
    private void bindUseCases(@NonNull ProcessCameraProvider cameraProvider) {
        CameraSelector cameraSelector = new CameraSelector.Builder().requireLensFacing(CameraSelector.LENS_FACING_BACK).build();
        java.util.List<CameraInfo> cameras = cameraSelector.filter(cameraProvider.getAvailableCameraInfos());
        ImageAnalysis.Builder builder = new ImageAnalysis.Builder();
        builder.setBackpressureStrategy(ImageAnalysis.STRATEGY_KEEP_ONLY_LATEST);
        builder.setTargetResolution(new Size(W, H));
        // CameraX normally rotates metadata only; the model consumes the actual YUV pixels.
        // Normalize pixels to the current landscape side before publishing to BOTH UI and inference.
        builder.setTargetRotation(landscapeRotation());
        builder.setOutputImageRotationEnabled(true);
        Camera2Interop.Extender<ImageAnalysis> ext = new Camera2Interop.Extender<>(builder);
        ext.setCaptureRequestOption(CaptureRequest.CONTROL_AE_TARGET_FPS_RANGE, new Range<>(frequency, frequency));
        final CameraXFrameTrace cameraXTrace=new File("/sdcard/flowpilot/tiempos-camarax-prueba").isFile()?new CameraXFrameTrace():null;
        if (!cameras.isEmpty()) configureCameraLite(ext, cameras.get(0), cameraXTrace);
        ImageAnalysis imageAnalysis = builder.build();
        liveAnalysis=imageAnalysis;appliedRotation=landscapeRotation();
        rotationHandler.removeCallbacks(rotationPoll);rotationHandler.post(rotationPoll);
        if(displayManager==null){
            displayManager=(android.hardware.display.DisplayManager)context.getSystemService(Context.DISPLAY_SERVICE);
            displayManager.registerDisplayListener(displayListener,new android.os.Handler(android.os.Looper.getMainLooper()));
        }

        // PrexPilot: frames are copied and published on their own thread (they used to share the main
        // thread with the UI) and at most `frequency` per second: the P30 delivers ~30 although 20 is
        // requested, and every extra frame is ~1.4 MB copied, serialized and sent for nothing.
        imageAnalysis.setAnalyzer(analysisExecutor, new ImageAnalysis.Analyzer() {
            @RequiresApi(api = Build.VERSION_CODES.N)
            @Override
            public void analyze(@NonNull ImageProxy image) {
                // Deadline pacing: from a ~30 fps camera this keeps 2 frames out of 3 (20 fps). A plain
                // "at least 45 ms since the last one" rule kept only every other frame (15 fps).
                long now = System.nanoTime();
                if(cameraXTrace!=null){
                    cameraXTrace.image(image.getImageInfo().getTimestamp(),now,android.os.SystemClock.elapsedRealtimeNanos());
                    String traceReport=cameraXTrace.takeIfDue(now);
                    if(traceReport!=null)android.util.Log.i("PREXPILOT","camerax-ingress "+traceReport);
                }
                statFrames++;
                if (now - statStartNs >= 5_000_000_000L) {
                    android.util.Log.i("PREXPILOT", String.format("camara: %.1f img/s llegan, %.1f enviadas, copia+envío media %.1f ms",
                            statFrames * 1e9 / (now - statStartNs), statSent * 1e9 / (now - statStartNs),
                            statSent > 0 ? statWorkNs / 1e6 / statSent : 0.0));
                    statStartNs = now; statFrames = 0; statSent = 0; statWorkNs = 0;
                }
                if (now + periodNs / 4 < nextDueNs) {
                    image.close();
                    return;
                }
                nextDueNs = Math.max(nextDueNs + periodNs, now);

                // Rotation may change plane strides; publish one canonical tightly packed NV21 layout.
                if(image.getWidth()!=W||image.getHeight()!=H){image.close();return;}
                int frameRotation=image.getImageInfo().getRotationDegrees();
                int orientationKey=appliedRotation*1000+frameRotation;
                if(reportedFrameRotation!=orientationKey){reportedFrameRotation=orientationKey;
                    ai.flow.common.DebugSignals.event("camera_output_rotation","target="+appliedRotation+",remaining="+frameRotation+",size="+image.getWidth()+"x"+image.getHeight());}
                ImageProxy.PlaneProxy[] planes=image.getPlanes();
                // Leased ring: write under the slot lock; if a reader still holds the next slot, drop this frame.
                ByteBuffer target=frameRing!=null?frameRing.beginWrite():yuvBuffer;
                if(target==null){image.close();return;}
                MsgFrameBuffer outMsg=frameRing!=null?addrFrameBuffer:msgFrameBuffer;
                long captureNs=image.getImageInfo().getTimestamp();
                try{
                boolean direct=YuvPlanePacker.tryContiguousNv21(planes[0].getBuffer(),planes[0].getRowStride(),planes[0].getPixelStride(),
                    planes[1].getBuffer(),planes[1].getRowStride(),planes[1].getPixelStride(),
                    planes[2].getBuffer(),planes[2].getRowStride(),planes[2].getPixelStride(),W,H,target);
                if(!direct)YuvPlanePacker.pack(planes[0].getBuffer(),planes[0].getRowStride(),planes[0].getPixelStride(),
                    planes[1].getBuffer(),planes[1].getRowStride(),planes[1].getPixelStride(),
                    planes[2].getBuffer(),planes[2].getRowStride(),planes[2].getPixelStride(),W,H,target,dualRow,dualU,dualV);
                }catch(RuntimeException e){if(frameRing!=null)frameRing.abortWrite();image.close();throw e;}   // 1.36: never leave CameraX waiting for this image
                outMsg.frameBuffer.setYWidth(W);outMsg.frameBuffer.setYHeight(H);
                outMsg.frameBuffer.setYPixelStride(1);outMsg.frameBuffer.setStride(W);
                outMsg.frameBuffer.setUvWidth(W/2);outMsg.frameBuffer.setUvHeight(H/2);
                outMsg.frameBuffer.setUvPixelStride(2);
                outMsg.frameBuffer.setUOffset(W*H+1);outMsg.frameBuffer.setVOffset(W*H);
                if(frameRing!=null){outMsg.setImageBufferAddress(frameRing.writingAddress());frameRing.endWrite(frameID,captureNs);}

                msgFrameData.frameData.setFrameId(frameID);
                msgFrameData.frameData.setTimestampSof(captureNs);

                ph.publishBuffer(frameDataTopic, msgFrameData.serialize(true));
                ph.publishBuffer(frameBufferTopic, outMsg.serialize(true));
                if("roadCameraBuffer".equals(frameBufferTopic))ai.flow.common.DebugSignals.cameraFrame();

                image.close();
                frameID += 1;
                statSent++;
                statWorkNs += System.nanoTime() - now;
            }
        });

        androidx.camera.core.Camera camera = dashcamEnabled()
                ? cameraProvider.bindToLifecycle(lifeCycleFragment.getViewLifecycleOwner(), cameraSelector, imageAnalysis, videoCapture)
                : cameraProvider.bindToLifecycle(lifeCycleFragment.getViewLifecycleOwner(), cameraSelector, imageAnalysis);

        cameraControl = camera.getCameraControl();

        // cancela el enfoque por toque; el autoenfoque continuo lo apaga fijarEnfoque()
        cameraControl.cancelFocusAndMetering();
    }

    @SuppressLint("RestrictedApi")
    public void startRecordCamera() {
        if (recording)
            return;
        recording = true;
        @SuppressLint("SdCardPath") File movieDir = new File(Path.getVideoStorageDir());

        if (!movieDir.exists()) {
            movieDir.mkdirs();
        }

        videoFileName = df.format(new Date());
        vidFilePath = movieDir.getAbsolutePath() + "/" + videoFileName + ".mp4";
        videoLockPath = movieDir.getAbsolutePath() + "/" + videoFileName + ".lock";

        lockFile = new File(videoLockPath);
        try {
            lockFile.createNewFile();
        } catch (IOException e) {
            throw new RuntimeException(e);
        }

        File vidFile = new File(vidFilePath);
        if (ActivityCompat.checkSelfPermission(context, Manifest.permission.RECORD_AUDIO) != PackageManager.PERMISSION_GRANTED) {
            // TODO: Do something
        }

        videoCapture.startRecording(
                new VideoCapture.OutputFileOptions.Builder(vidFile).build(),
                ContextCompat.getMainExecutor(context),
                new VideoCapture.OnVideoSavedCallback() {
                    @Override
                    public void onVideoSaved(@NonNull VideoCapture.OutputFileResults outputFileResults) {
                        System.out.println("[INFO] Video Saved: " + vidFile.getName());
                        lockFile.delete();
                    }
                    @Override
                    public void onError(int videoCaptureError, @NonNull String message, @Nullable Throwable cause) {
                        System.err.println("[WARNING] Video Save Error: " + vidFile.getName() + " " + message);
                        lockFile.delete();
                    }
                }
        );
    }

    @Override
    public void record(boolean shouldRecord) {
        // FlowUI calls this from its own thread. CameraX then re-posts stopRecording() to the main thread, and if
        // stop() unbinds the camera in between, that late call crashes the app (NPE in UseCase.updateSessionConfig)
        // and the trip's video is lost. Everything on the main thread, in order.
        if (android.os.Looper.myLooper() != android.os.Looper.getMainLooper()) {
            rotationHandler.post(() -> record(shouldRecord));
            return;
        }
        if (dualCamera != null || videoMode() || !dashcamEnabled())
            return;
        if (shouldRecord) {
            if (running && !disposing) startRecordCamera();   // never on a camera that is not bound
        } else
            stopRecordCamera();
    }

    @SuppressLint("RestrictedApi")
    public void stopRecordCamera() {
        if (android.os.Looper.myLooper() != android.os.Looper.getMainLooper()) {
            rotationHandler.post(this::stopRecordCamera);
            return;
        }
        if (!recording)
            return;
        recording = false;
        try {
            videoCapture.stopRecording();   // on the main thread CameraX runs it now, while the camera is still bound
        } catch (RuntimeException e) {
            android.util.Log.w("PREXPILOT", "PREXPILOT grabacion: stopRecording fallo", e);   // never take the app down
        }
    }

    // Decode VIDEO_SOURCE with the hardware decoder and publish frames as I420 W x H at `frequency` Hz, looping.
    // The video should already be W x H (1280x720): convert it on the PC with ffmpeg.
    void runVideoSource() {
        final long periodNs = 1_000_000_000L / frequency;
        byte[] row = new byte[W];
        while (running) {
            MediaExtractor extractor = new MediaExtractor();
            MediaCodec codec = null;
            try {
                extractor.setDataSource(VIDEO_SOURCE);
                int track = -1;
                for (int i = 0; i < extractor.getTrackCount(); i++) {
                    if (extractor.getTrackFormat(i).getString(MediaFormat.KEY_MIME).startsWith("video/")) { track = i; break; }
                }
                if (track < 0) throw new IllegalStateException("sin pista de vídeo");
                extractor.selectTrack(track);
                MediaFormat format = extractor.getTrackFormat(track);
                codec = MediaCodec.createDecoderByType(format.getString(MediaFormat.KEY_MIME));
                codec.configure(format, null, null, 0);
                codec.start();
                MediaCodec.BufferInfo info = new MediaCodec.BufferInfo();
                boolean inputDone = false, outputDone = false;
                long next = System.nanoTime();
                while (running && !outputDone) {
                    if (!inputDone) {
                        int in = codec.dequeueInputBuffer(10_000);
                        if (in >= 0) {
                            int size = extractor.readSampleData(codec.getInputBuffer(in), 0);
                            if (size < 0) {
                                codec.queueInputBuffer(in, 0, 0, 0, MediaCodec.BUFFER_FLAG_END_OF_STREAM);
                                inputDone = true;
                            } else {
                                codec.queueInputBuffer(in, 0, size, extractor.getSampleTime(), 0);
                                extractor.advance();
                            }
                        }
                    }
                    int out = codec.dequeueOutputBuffer(info, 10_000);
                    if (out < 0)
                        continue;
                    if ((info.flags & MediaCodec.BUFFER_FLAG_END_OF_STREAM) != 0)
                        outputDone = true;
                    Image image = codec.getOutputImage(out);
                    if (image != null && image.getWidth() >= W && image.getHeight() >= H) {
                        long wait = next - System.nanoTime();
                        if (wait > 0) Thread.sleep(wait / 1_000_000, (int) (wait % 1_000_000));
                        next += periodNs;
                        publishImage(image, row);
                    }
                    if (image != null) image.close();
                    codec.releaseOutputBuffer(out, false);
                }
            } catch (InterruptedException e) {
                return;
            } catch (Exception e) {
                System.err.println("[PREXPILOT] fuente de vídeo: " + e);
                try { Thread.sleep(2000); } catch (InterruptedException ie) { return; }
            } finally {
                if (codec != null) { try { codec.stop(); } catch (Exception ignored) {} codec.release(); }
                extractor.release();
            }
        }
    }

    void publishImage(Image image, byte[] row) {
        // Same layout as the P30 camera path (Y plane, then interleaved chroma), which is what
        // the model and the UI were tested with; planar I420 gave purple/green colours.
        Image.Plane[] planes = image.getPlanes();
        yuvBuffer.rewind();
        java.nio.ByteBuffer ys = planes[0].getBuffer();
        int yStride = planes[0].getRowStride(), yPix = planes[0].getPixelStride();
        for (int y = 0; y < H; y++) {
            int base = y * yStride;
            if (yPix == 1) { ys.position(base); ys.get(row, 0, W); }
            else for (int x = 0; x < W; x++) row[x] = ys.get(base + x * yPix);
            yuvBuffer.put(row, 0, W);
        }
        java.nio.ByteBuffer us = planes[1].getBuffer(), vs = planes[2].getBuffer();
        int uStride = planes[1].getRowStride(), uPix = planes[1].getPixelStride();
        int vStride = planes[2].getRowStride(), vPix = planes[2].getPixelStride();
        for (int y = 0; y < H / 2; y++) {
            for (int x = 0; x < W / 2; x++) {
                row[2 * x] = vs.get(y * vStride + x * vPix);       // NV21 order (V, U): U first gave an orange sky
                row[2 * x + 1] = us.get(y * uStride + x * uPix);
            }
            yuvBuffer.put(row, 0, W);
        }
        msgFrameBuffer.frameBuffer.setYWidth(W);
        msgFrameBuffer.frameBuffer.setYHeight(H);
        msgFrameBuffer.frameBuffer.setYPixelStride(1);
        msgFrameBuffer.frameBuffer.setUvWidth(W / 2);
        msgFrameBuffer.frameBuffer.setUvHeight(H / 2);
        msgFrameBuffer.frameBuffer.setUvPixelStride(2);
        msgFrameBuffer.frameBuffer.setUOffset(W * H + 1);
        msgFrameBuffer.frameBuffer.setVOffset(W * H);
        msgFrameBuffer.frameBuffer.setStride(W);
        msgFrameData.frameData.setFrameId(frameID);
        ph.publishBuffer(frameDataTopic, msgFrameData.serialize(true));
        ph.publishBuffer(frameBufferTopic, msgFrameBuffer.serialize(true));
                if("roadCameraBuffer".equals(frameBufferTopic))ai.flow.common.DebugSignals.cameraFrame();
        frameID += 1;
    }

    @Override
    public void updateProperty(String property, float[] value) {
        if (property.equals("intrinsics")){
            assert value.length == 9 : "invalid intrinsic matrix buffer length";
            setIntrinsics(value);
        }
    }

    public boolean isRunning() {
        return running;
    }

    @SuppressLint("RestrictedApi")
    @Override
    public void stop() {
        // CameraX unbind and lifecycle cleanup must run on Android's main thread.
        if (android.os.Looper.myLooper() != android.os.Looper.getMainLooper()) {
            rotationHandler.post(this::stop);
            return;
        }
        if(displayManager!=null){displayManager.unregisterDisplayListener(displayListener);displayManager=null;}
        liveAnalysis=null;rotationHandler.removeCallbacks(rotationPoll);appliedRotation=-1;
        ai.flow.common.DebugSignals.event("camera_stop_requested","camera_manager");
        android.util.Log.w("PREXPILOT", "PREXPILOT camara: stop() running=" + running, new Throwable("quien para la cámara"));   // 0.58 diagnosis
        // TODO: add pause/resume functionality
        if (!running)
            return;
        running = false;
        if (videoThread != null) {
            videoThread.interrupt();
            videoThread = null;
            return;
        }
        if (dualCamera != null) {
            CameraKitDualSource stopped = dualCamera;
            stopped.stop(() -> {
                if (dualCamera == stopped) dualCamera = null;
                if (pendingDualRestart && !disposing) { pendingDualRestart = false; start(); }
            });
            return;
        }
        stopRecordCamera();   // first, while bound (we are on the main thread here); it also clears `recording`
        if (cameraProvider != null) cameraProvider.unbindAll();
    }

    @Override
    public void dispose(){
        // Keep camera shutdown before publisher release, including GL-thread disposal.
        if (android.os.Looper.myLooper() != android.os.Looper.getMainLooper()) {
            rotationHandler.post(this::dispose);
            return;
        }
        disposing = true;
        android.util.Log.w("PREXPILOT", "PREXPILOT camara: dispose()", new Throwable("quien libera la cámara"));   // 0.58 diagnosis
        if (dualCamera != null) {
            running = false;
            CameraKitDualSource stopped = dualCamera;
            stopped.stop(() -> { dualCamera = null; ph.releaseAll(); });
        } else {
            stop();
            ph.releaseAll();
        }
    }
}
