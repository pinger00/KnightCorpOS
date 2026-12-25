package ai.flow.android.debug;

import ai.flow.app.BuildConfig;
import android.app.*;
import android.content.*;
import android.os.*;
import android.os.Process;
import org.json.*;
import java.io.*;
import java.nio.charset.StandardCharsets;
import java.util.*;
import java.util.concurrent.atomic.AtomicInteger;

/** Isolated, bounded diagnostic writer. Never handles camera, model or route coordinates. */
public final class DebugService extends Service {
    private HandlerThread worker;private Handler handler;
    private File dir,current;private FileOutputStream stream;private BufferedWriter writer;
    private final AtomicInteger queued=new AtomicInteger(),dropped=new AtomicInteger();
    private final Map<String,JSONObject> sources=new HashMap<>();
    private long bytes,lastFlush,lastSync,lastActive;private String lastError;private boolean shutting;
    public IBinder onBind(Intent intent){return null;}
    public void onCreate(){super.onCreate();if(!BuildConfig.DIAGNOSTICS){stopSelf();return;}
        NotificationManager notifications=getSystemService(NotificationManager.class);
        notifications.createNotificationChannel(new NotificationChannel("prex-debug","PrexPilot: diagnóstico",NotificationManager.IMPORTANCE_LOW));
        startForeground(901,new Notification.Builder(this,"prex-debug").setSmallIcon(android.R.drawable.ic_menu_info_details).setContentTitle("PrexPilot DEBUG").setContentText("Diagnóstico activo; no es grabación de vídeo").build());
        worker=new HandlerThread("prex-debug-writer");worker.start();handler=new Handler(worker.getLooper());lastActive=SystemClock.elapsedRealtime();
        handler.post(()->{try{File base=getExternalFilesDir(null);if(base==null)throw new IOException();dir=new File(base,"debug");if(!dir.isDirectory()&&!dir.mkdirs())throw new IOException();open();write(new JSONObject().put("event","diagnostics_started").put("version",BuildConfig.VERSION_NAME).put("schema",1));}catch(Exception e){lastError=e.getClass().getSimpleName();}handler.post(tick);});
    }
    public int onStartCommand(Intent intent,int flags,int id){if(!BuildConfig.DIAGNOSTICS){stopSelf();return START_NOT_STICKY;}
        String payload=intent==null?null:intent.getStringExtra("payload");if(payload!=null&&payload.length()<=16384){if(queued.incrementAndGet()>128){queued.decrementAndGet();dropped.incrementAndGet();}else handler.post(()->{try{JSONObject j=new JSONObject(payload);String source=j.optString("process","unknown");sources.put(source,j);if(j.optBoolean("foreground")||j.optBoolean("workload_active")||j.optBoolean("recording"))lastActive=SystemClock.elapsedRealtime();write(j);}catch(Exception e){lastError=e.getClass().getSimpleName();}finally{queued.decrementAndGet();}});}
        return START_NOT_STICKY;
    }
    private void open()throws Exception{if(stream!=null){writer.flush();stream.getFD().sync();writer.close();stream.close();}
        File[] old=dir.listFiles((d,n)->n.endsWith(".jsonl"));if(old!=null){Arrays.sort(old,Comparator.comparing(File::getName));for(int i=0;i<old.length-7;i++)old[i].delete();}
        current=new File(dir,System.currentTimeMillis()+"-"+Process.myPid()+".jsonl");stream=new FileOutputStream(current,true);writer=new BufferedWriter(new OutputStreamWriter(stream,StandardCharsets.UTF_8));bytes=current.length();
    }
    private void write(JSONObject event)throws Exception{if(writer==null)return;
        if(dir.getUsableSpace()<64L*1024*1024){lastError="low_storage";return;}
        if(bytes>=4L*1024*1024)open();
        event.put("writer_elapsed_ns",SystemClock.elapsedRealtimeNanos()).put("writer_utc_ms",System.currentTimeMillis());
        String text=event.toString()+"\n";writer.write(text);bytes+=text.getBytes(StandardCharsets.UTF_8).length;
        long now=SystemClock.elapsedRealtime();if(now-lastFlush>=5000||!"sample".equals(event.optString("event"))){writer.flush();lastFlush=now;}
        if(now-lastSync>=30000){stream.getFD().sync();lastSync=now;}
    }
    private void atomic(File target,JSONObject record)throws Exception{File temporary=new File(dir,target.getName()+".tmp");try(FileOutputStream out=new FileOutputStream(temporary)){out.write(record.toString().getBytes(StandardCharsets.UTF_8));}if(!temporary.renameTo(target))throw new IOException("rename");}
    private final Runnable tick=new Runnable(){public void run(){if(shutting)return;
        try{
            long now=SystemClock.elapsedRealtimeNanos();JSONArray states=new JSONArray();boolean active=false;
            for(JSONObject state:sources.values()){
                JSONObject copy=new JSONObject(state.toString());double age=Math.max(0,(now-copy.optLong("elapsed_ns",now))/1e9);copy.put("heartbeat_age_s",age).put("heartbeat_stale",age>5);
                if(age<=5&&(copy.optBoolean("foreground")||copy.optBoolean("workload_active")||copy.optBoolean("recording")))active=true;
                states.put(copy);
            }
            if(active)lastActive=SystemClock.elapsedRealtime();
            JSONObject health=new JSONObject().put("event","diagnostics_health").put("elapsed_ns",now).put("sources",states).put("queued",queued.get()).put("dropped",dropped.get()).put("log_error",lastError==null?JSONObject.NULL:lastError);
            JSONArray processes=new JSONArray();List<ActivityManager.RunningAppProcessInfo> running=getSystemService(ActivityManager.class).getRunningAppProcesses();
            if(running!=null)for(ActivityManager.RunningAppProcessInfo p:running)if(p.uid==Process.myUid())processes.put(new JSONObject().put("name",p.processName).put("pid",p.pid));health.put("own_processes",processes);
            write(health);
            if(dir!=null)atomic(new File(dir,"status.json"),new JSONObject().put("elapsed_ns",now).put("log_error",lastError==null?JSONObject.NULL:lastError).put("dropped",dropped.get()).put("file",current==null?JSONObject.NULL:current.getName()));
            if(SystemClock.elapsedRealtime()-lastActive>=30000){write(new JSONObject().put("event","diagnostics_idle_stop"));stopSelf();return;}
        }catch(Exception e){lastError=e.getClass().getSimpleName();}
        handler.postDelayed(this,2000);
    }};
    public void onDestroy(){shutting=true;if(handler!=null)handler.post(()->{handler.removeCallbacks(tick);try{if(writer!=null)writer.flush();if(stream!=null)stream.getFD().sync();if(writer!=null)writer.close();if(stream!=null)stream.close();}catch(Exception ignored){}worker.quitSafely();});stopForeground(true);super.onDestroy();}
}
