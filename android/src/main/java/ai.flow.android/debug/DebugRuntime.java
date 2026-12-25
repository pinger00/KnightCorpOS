package ai.flow.android.debug;

import ai.flow.app.BuildConfig;
import ai.flow.common.DebugSignals;
import android.content.*;
import android.os.*;
import android.os.Process;
import org.json.JSONObject;
import java.io.File;
import java.io.FileInputStream;

/** Per-process heartbeat independent of Activity visibility; at most one sample/second. */
public final class DebugRuntime {
    private static Context app;
    private static Handler handler;
    private static final DiagnosticLifecycle lifecycle=new DiagnosticLifecycle();
    private static boolean sentIdle;
    private static long lastNs,lastCamera,lastPreview,lastModel,lastCpu;
    public static volatile JSONObject latest=new JSONObject();
    private DebugRuntime(){}
    public static synchronized void start(Context context,String nextMode){
        if(!BuildConfig.DIAGNOSTICS)return;
        app=context.getApplicationContext();lifecycle.start(nextMode);DebugSignals.enabled=true;
        if(handler!=null)return;
        HandlerThread worker=new HandlerThread("prex-debug-sample");worker.start();handler=new Handler(worker.getLooper());
        Thread.UncaughtExceptionHandler previous=Thread.getDefaultUncaughtExceptionHandler();
        Thread.setDefaultUncaughtExceptionHandler((thread,error)->{
            event("uncaught_java_exception",error.getClass().getSimpleName());
            if(previous!=null)previous.uncaughtException(thread,error);
        });
        event("process_started",nextMode);handler.post(tick);
    }
    public static void activity(Context context,String nextMode,String name,boolean visible){
        start(context,nextMode);if(!BuildConfig.DIAGNOSTICS)return;
        lifecycle.activity(nextMode,name,visible);event(visible?"activity_resumed":"activity_background",name);
    }
    public static void event(String event,String reason){
        if(!BuildConfig.DIAGNOSTICS||app==null)return;
        try{String mode=lifecycle.snapshot().mode;send(new JSONObject().put("event",event).put("reason",reason==null?"unknown":reason).put("mode",mode).put("pid",Process.myPid()));}catch(Exception ignored){}
    }
    private static void send(JSONObject data){
        try{
            data.put("process",(Build.VERSION.SDK_INT>=28?android.app.Application.getProcessName():app.getPackageName()+":"+Process.myPid())).put("elapsed_ns",SystemClock.elapsedRealtimeNanos()).put("utc_ms",System.currentTimeMillis());
            Intent intent=new Intent(app,DebugService.class).putExtra("payload",data.toString());
            app.startForegroundService(intent);
        }catch(RuntimeException ignored){/* Diagnostics never control camera/model operation. */}catch(Exception ignored){}
    }
    private static Object finite(double value){return Double.isFinite(value)?value:JSONObject.NULL;}
    private static Object age(long now,long timestamp){return timestamp>0?Math.max(0,(now-timestamp)/1e9):JSONObject.NULL;}
    private static final Runnable tick=new Runnable(){public void run(){
        try{
            DiagnosticLifecycle.Snapshot lifecycleState=lifecycle.snapshot();
            String mode=lifecycleState.mode,activity=lifecycleState.activity; boolean foreground=lifecycleState.foreground;
            long now=System.nanoTime(),camera=DebugSignals.cameraFrames.get(),preview=DebugSignals.previewFrames.get(),model=DebugSignals.modelFrames.get(),cpu=Process.getElapsedCpuTime();
            double seconds=lastNs==0?0:(now-lastNs)/1e9;
            JSONObject j=new JSONObject().put("event","sample").put("mode",mode).put("activity",activity).put("foreground",foreground)
                .put("pid",Process.myPid()).put("workload_active",DebugSignals.workloadActive).put("recording",DebugSignals.recording).put("thermal_pause",DebugSignals.thermalPaused).put("heat_pause",DebugSignals.heatPaused).put("parked_pause",DebugSignals.parkedPaused)
                .put("camera_source",DebugSignals.cameraSource).put("camera_counter_kind","model".equals(mode)?"published_frames":"capture_callbacks")
                .put("camera_fps",seconds>0?(camera-lastCamera)/seconds:JSONObject.NULL).put("preview_fps",seconds>0?(preview-lastPreview)/seconds:JSONObject.NULL)
                .put("model_fps",seconds>0?(model-lastModel)/seconds:JSONObject.NULL).put("camera_age_s",age(now,DebugSignals.lastCameraNs)).put("preview_age_s",age(now,DebugSignals.lastPreviewNs)).put("model_age_s",age(now,DebugSignals.lastModelNs))
                .put("model_inference_ms",finite(DebugSignals.modelMs)).put("process_cpu_percent_one_core",seconds>0?(cpu-lastCpu)/(seconds*10):JSONObject.NULL)
                .put("java_heap_bytes",Runtime.getRuntime().totalMemory()-Runtime.getRuntime().freeMemory()).put("native_allocated_bytes",android.os.Debug.getNativeHeapAllocatedSize())
                .put("last_reason",DebugSignals.lastReason);
            Intent battery=app.registerReceiver(null,new IntentFilter(Intent.ACTION_BATTERY_CHANGED));
            j.put("battery_c",battery!=null&&battery.hasExtra(BatteryManager.EXTRA_TEMPERATURE)?battery.getIntExtra(BatteryManager.EXTRA_TEMPERATURE,0)/10.0:JSONObject.NULL);
            PowerManager pm=app.getSystemService(PowerManager.class);j.put("android_thermal_status",Build.VERSION.SDK_INT>=29&&pm!=null?pm.getCurrentThermalStatus():JSONObject.NULL);
            double gpsAge=DebugSignals.gpsReceivedNs>0?DebugSignals.gpsInitialAgeS+(now-DebugSignals.gpsReceivedNs)/1e9:Double.NaN;
            j.put("gps_age_s",finite(gpsAge)).put("gps_fresh",Double.isFinite(gpsAge)&&gpsAge>=0&&gpsAge<=3).put("gps_accuracy_m",finite(DebugSignals.gpsAccuracyM)).put("gps_speed_kmh",finite(DebugSignals.gpsSpeedKmh(gpsAge,DebugSignals.gpsSpeedMps))).put("gps_speed_source","android_location");
            File storage=app.getExternalFilesDir(null);j.put("free_bytes",storage!=null?storage.getUsableSpace():JSONObject.NULL);
            try{
                File marker=new File(app.getExternalFilesDir(null),"debug/status.json");
                if(marker.isFile()&&marker.length()<8192){byte[] buffer=new byte[(int)marker.length()];try(FileInputStream in=new FileInputStream(marker)){int count=in.read(buffer);if(count!=buffer.length)throw new java.io.IOException();}JSONObject state=new JSONObject(new String(buffer,java.nio.charset.StandardCharsets.UTF_8));double writerAge=(SystemClock.elapsedRealtimeNanos()-state.optLong("elapsed_ns",0))/1e9;j.put("diagnostics_writer",writerAge<0||writerAge>6?"sin latido":state.isNull("log_error")?"OK":"ERROR");j.put("diagnostics_writer_age_s",writerAge).put("diagnostics_dropped",state.optInt("dropped"));}
                else j.put("diagnostics_writer","iniciando");
            }catch(Exception ignored){j.put("diagnostics_writer","no disponible");}
            org.json.JSONArray signals=new org.json.JSONArray();DebugSignals.SignalEvent signal;
            while((signal=DebugSignals.events.poll())!=null)signals.put(new JSONObject().put("event",signal.event).put("detail",signal.detail).put("monotonic_ns",signal.monotonicNs));
            j.put("stage",DebugSignals.stage).put("signals",signals).put("signal_drops",DebugSignals.eventDrops.get());
            latest=j;lastNs=now;lastCamera=camera;lastPreview=preview;lastModel=model;lastCpu=cpu;
            boolean active=foreground||DebugSignals.workloadActive||DebugSignals.recording;
            if(active){sentIdle=false;send(j);}else if(!sentIdle){j.put("event","process_idle");send(j);sentIdle=true;}
        }catch(Exception ignored){}
        if(handler!=null)handler.postDelayed(this,1000);
    }};
}
