package ai.flow.android;

import android.content.*;
import android.content.pm.PackageInfo;
import android.os.*;
import android.provider.Settings;
import ai.flow.common.*;
import ai.flow.modeld.*;
import ai.flow.android.can.PandaRecorder;
import org.json.JSONObject;
import java.io.*;
import java.nio.charset.StandardCharsets;
import java.text.SimpleDateFormat;
import java.util.*;

/** Manual one-shot data collection, installed in Settings only. Never changes
 * sensors/models/GPS/thermal limits or starts a vehicle controller. CAN metadata
 * uses the existing passive recorder owner; its normal trip log is kept alive.
 */
public final class PreflightCapture {
    private PreflightCapture(){}
    public static void install(Context c,ModelExecutor model){PreflightChecks.install(()->new Backend(c.getApplicationContext(),model));}
    private static Object number(double v){return Double.isFinite(v)?v:null;}
    private static Map<String,Object> map(){return new LinkedHashMap<>();}
    private static final class Backend implements PreflightChecks.Backend {
        final Context context;final ModelExecutor model;final File dir;
        final List<Map<String,Object>> artifacts=new ArrayList<>();
        volatile boolean cancelled;volatile PandaRecorder.InfoJob query;volatile PreflightCanWindow window;
        int reports;boolean detached;
        Backend(Context c,ModelExecutor m)throws Exception{
            context=c;model=m;
            File root=new File("/sdcard/Download/prexpilot/pruebas-previas");
            if(!root.isDirectory()&&!root.mkdirs())throw new IOException("No se pudo crear la carpeta de informes");
            File marker=new File(root,".nomedia");if(!marker.exists()&&!marker.createNewFile())throw new IOException("No se pudo excluir la captura de la galería");
            String name=new SimpleDateFormat("yyyy-MM-dd_HH-mm-ss",Locale.ROOT).format(new Date())+"-"+UUID.randomUUID().toString().substring(0,8);
            dir=new File(root,name);if(!dir.mkdir())throw new IOException("No se pudo crear una sesión nueva");
        }
        private boolean stop(PreflightChecks.Cancellation c){return cancelled||c.requested();}
        private void waitFor(long ms,PreflightChecks.Cancellation c)throws Exception{
            long end=SystemClock.elapsedRealtime()+ms;
            while(SystemClock.elapsedRealtime()<end){if(stop(c))throw new InterruptedException("Cancelado");Thread.sleep(Math.min(50,Math.max(1,end-SystemClock.elapsedRealtime())));}
        }
        private Map<String,Object> clock(){
            Map<String,Object> m=map();long a=System.nanoTime(),wall=System.currentTimeMillis(),b=System.nanoTime();
            m.put("wall_ms",wall);m.put("monotonic_mid_ns",a+(b-a)/2);m.put("pair_width_ns",b-a);
            m.put("elapsed_realtime_ns",SystemClock.elapsedRealtimeNanos());m.put("clock_domains_combined",false);return m;
        }
        private Map<String,Object> phone()throws Exception{
            Map<String,Object> m=map();m.put("clock",clock());m.put("model",Build.MODEL);m.put("android_sdk",Build.VERSION.SDK_INT);
            PackageInfo p=context.getPackageManager().getPackageInfo(context.getPackageName(),0);
            m.put("package",context.getPackageName());m.put("version_name",p.versionName);m.put("version_code",Build.VERSION.SDK_INT>=28?p.getLongVersionCode():p.versionCode);
            Intent b=context.registerReceiver(null,new IntentFilter(Intent.ACTION_BATTERY_CHANGED));
            int rawBattery=b==null?Integer.MIN_VALUE:b.getIntExtra(BatteryManager.EXTRA_TEMPERATURE,Integer.MIN_VALUE);
            m.put("battery_c",rawBattery==Integer.MIN_VALUE?null:rawBattery/10.);
            Map<String,Object> battery=map();
            for(String key:new String[]{BatteryManager.EXTRA_PLUGGED,BatteryManager.EXTRA_STATUS,BatteryManager.EXTRA_LEVEL,BatteryManager.EXTRA_SCALE,BatteryManager.EXTRA_VOLTAGE}){
                int value=b==null?Integer.MIN_VALUE:b.getIntExtra(key,Integer.MIN_VALUE);battery.put(key,value==Integer.MIN_VALUE?null:value);
            }
            BatteryManager manager=context.getSystemService(BatteryManager.class);
            int current=manager==null?Integer.MIN_VALUE:manager.getIntProperty(BatteryManager.BATTERY_PROPERTY_CURRENT_NOW);
            battery.put("current_now_ua",current==Integer.MIN_VALUE?null:current);m.put("battery_state",battery);
            PowerManager power=context.getSystemService(PowerManager.class);
            m.put("thermal_status",Build.VERSION.SDK_INT>=29&&power!=null?power.getCurrentThermalStatus():null);
            m.put("location_mode",Settings.Secure.getInt(context.getContentResolver(),Settings.Secure.LOCATION_MODE,-1));
            m.put("airplane_mode",Settings.Global.getInt(context.getContentResolver(),Settings.Global.AIRPLANE_MODE_ON,-1));
            m.put("gps_speed_mps",number(PhoneSpeed.mps()));m.put("gps_speed_age_ms",PhoneSpeed.ageMs());
            m.put("calibration_status",JavaCalibrator.shownStatus);m.put("calibration_percent",JavaCalibrator.shownPct);
            m.put("calibration_yaw_deg",number(JavaCalibrator.shownYawDeg));m.put("calibration_pitch_deg",number(JavaCalibrator.shownPitchDeg));
            m.put("calibration_diagnostics",new JSONObject(JavaCalibrator.diagJson()));
            m.put("normal_can_recorder",CanStatus.detail());m.put("control_ready",false);return m;
        }
        private Map<String,Object> modelState(){
            Map<String,Object> m=map();long now=System.nanoTime();m.put("sample_ns",now);m.put("model_running",model.isRunning());
            m.put("thermal_pause",DebugSignals.thermalPaused);m.put("parked_pause",DebugSignals.parkedPaused);
            m.put("camera_source",DebugSignals.cameraSource);m.put("diagnostic_counters_enabled",DebugSignals.enabled);m.put("reported_model_fps",number(model.getFps()));
            if(model instanceof ModelExecutorF2){
                PublishedPolicySnapshot.Ticket t=((ModelExecutorF2)model).latestPolicySnapshot();
                now=System.nanoTime();m.put("checked_ns",now);m.put("fresh_policy_available",t!=null);
                if(t!=null){m.put("session",t.session);m.put("sequence",t.sequence);m.put("generation",t.generation);m.put("context",t.cameraContext);
                    m.put("capture_ns",t.captureNs);m.put("observed_ns",t.observedNs);m.put("published_ns",t.publishedNs);
                    m.put("observed_age_ms",(now-t.observedNs)/1e6);m.put("publication_age_ms",(now-t.publishedNs)/1e6);}
            }
            m.put("control_ready",false);return m;
        }
        public PreflightChecks.Result capture(int step,PreflightChecks.Cancellation cancel)throws Exception{
            detached=false;
            if(step==1){
                Map<String,Object> m=phone();Map<String,Object> flags=map();
                for(String name:new String[]{"can-grabar","doble-camara","amplia-20hz","captura-adaptativa-prueba","policy-10hz-prueba","calibracion-agrupada-prueba","modelo-nuevo","sin-termux"})
                    flags.put(name,new File("/sdcard/flowpilot",name).isFile());
                m.put("options",flags);m.put("available_bytes",new StatFs(dir.getPath()).getAvailableBytes());m.put("model_state",modelState());
                Object battery=m.get("battery_c"),thermal=m.get("thermal_status");
                boolean cool=battery instanceof Number&&((Number)battery).doubleValue()>=0&&((Number)battery).doubleValue()<40&&(thermal==null||((Number)thermal).intValue()==0);
                return new PreflightChecks.Result(cool,cool?"Estado previo guardado":"Espera a que el teléfono se enfríe y repite la captura",m);
            }
            if(step==2){
                Map<String,Object> m=map();m.put("phone_before",phone());query=PandaRecorder.requestInfo();long end=SystemClock.elapsedRealtime()+12000;
                while(!query.finished&&SystemClock.elapsedRealtime()<end){if(stop(cancel))PandaRecorder.cancelInfo(query);Thread.sleep(25);}
                if(!query.finished){PandaRecorder.cancelInfo(query);throw new IOException("No se confirmó el fin de la consulta a la Panda");}
                m.put("clock",clock());m.put("panda",query.data);m.put("query_error",query.error);m.put("metadata_query_finished",true);
                if(query.error!=null||query.data==null){m.put("phone_after",phone());return new PreflightChecks.Result(false,query.error==null?"Panda sin datos":query.error,m);}
                if(stop(cancel))throw new InterruptedException("Cancelado");
                // Allow the NORMAL recorder to consume any frames queued during
                // metadata reads. It keeps all of them; nothing is discarded.
                waitFor(1200,cancel);String session=PandaRecorder.sessionId();
                if(session==null)return new PreflightChecks.Result(false,"La conexión de la Panda terminó",m);
                window=new PreflightCanWindow(session,System.nanoTime(),30_000_000_000L);
                if(PreflightCanWindow.active!=null)throw new IllegalStateException("Ya hay otra ventana de captura CAN");
                PreflightCanWindow.active=window;
                try{waitFor(30000,cancel);}finally{m.put("can_window",window.finish(System.nanoTime()));window=null;m.put("phone_after",phone());}
                Map<?,?> w=(Map<?,?>)m.get("can_window");Object delta=query.data.get("rx_buffer_overflow_during_query");
                boolean loss=Boolean.TRUE.equals(query.data.get("perdidas_demostradas"))||(delta instanceof Number&&((Number)delta).longValue()!=0);
                boolean enough=Boolean.TRUE.equals(w.get("sufficient"))&&!loss;
                m.put("epas_current_binary_hash",null);m.put("epas_response_measured",false);m.put("control_ready",false);
                return new PreflightChecks.Result(enough,enough?"Panda y señales guardadas":loss?"Hubo desbordes o cambió el contador de recepción. Datos guardados; revisa la conexión y repite":"Faltan señales CAN recientes o cambió la conexión. Revisa la conexión y pulsa Continuar",m);
            }
            if(step==3){
                List<Map<String,Object>> samples=new ArrayList<>();Set<String> seen=new HashSet<>();
                for(int i=0;i<10;i++){
                    if(stop(cancel))throw new InterruptedException("Cancelado");
                    Map<String,Object> s=modelState();s.put("gps_speed_mps",number(PhoneSpeed.mps()));s.put("gps_age_ms",PhoneSpeed.ageMs());
                    s.put("calibration_status",JavaCalibrator.shownStatus);samples.add(s);
                    if(s.containsKey("session"))seen.add(s.get("session")+":"+s.get("sequence"));
                    waitFor(1000,cancel);
                }
                Map<String,Object> m=map();m.put("samples",samples);m.put("distinct_fresh_policies_observed",seen.size());m.put("phone_end",phone());
                m.put("sampler","state-only at1Hz; not every model frame, not optical latency or road correctness");
                m.put("model_forced_to_start",false);m.put("control_ready",false);
                return new PreflightChecks.Result(true,"Cámara y modelo registrados; revisar calibración y pausas en el informe",m);
            }
            throw new IllegalArgumentException("Paso no reconocido");
        }
        private void write(String name,Map<String,Object> data)throws Exception{
            File target=new File(dir,name),part=new File(dir,name+".part");
            if(target.exists()||!part.createNewFile())throw new IOException("El informe ya existe");
            try(FileOutputStream out=new FileOutputStream(part)){out.write(new JSONObject(data).toString(2).getBytes(StandardCharsets.UTF_8));out.getFD().sync();}
            if(!part.renameTo(target))throw new IOException("No se pudo finalizar el informe");
        }
        public void save(int step,int attempt,PreflightChecks.Result r)throws Exception{
            String name="paso-"+step+"-intento-"+attempt+".json";Map<String,Object> d=map();d.put("step",step);d.put("sufficient_data",r.sufficient);d.put("detail",r.detail);d.put("data",r.data);d.put("control_ready",false);write(name,d);
            Map<String,Object> file=map();file.put("step",step);file.put("file",name);file.put("sufficient_data",r.sufficient);artifacts.add(file);
        }
        public void cancel(){cancelled=true;PandaRecorder.cancelInfo(query);PreflightCanWindow w=window;if(w!=null)w.invalidate("Captura cancelada");}
        public boolean detach()throws Exception{
            PandaRecorder.cancelInfo(query);long end=SystemClock.elapsedRealtime()+2000;
            while(query!=null&&!query.finished&&SystemClock.elapsedRealtime()<end)Thread.sleep(25);
            PreflightCanWindow w=window;if(w!=null){w.finish(System.nanoTime());window=null;}
            detached=query==null||query.finished;return detached;
        }
        public String finish(String phase,int completed,String reason)throws Exception{
            Map<String,Object> m=map();m.put("phase",phase);m.put("completed_steps",completed);m.put("reason",reason);m.put("artifacts",new ArrayList<>(artifacts));
            m.put("clock",clock());m.put("extra_capture_active",!detached);m.put("normal_can_recorder_continues",CanStatus.detail());
            m.put("vehicle_commands_sent_by_preflight",0);m.put("epas_compatibility_verified",false);m.put("control_ready",false);
            String name="informe-"+(++reports)+".json";write(name,m);return new File(dir,name).getAbsolutePath();
        }
    }
}
