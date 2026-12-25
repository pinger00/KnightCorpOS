package ai.flow.android.routes;
import android.app.*;
import android.content.*;
import android.os.*;
import java.util.List;
/** Internal transition only; never a launcher or mode menu. */
public class ModeActivity extends Activity {
    final Handler handler = new Handler();
    public void onCreate(Bundle saved) {
        super.onCreate(saved);
        getWindow().setFlags(1024,1024);
        getWindow().setBackgroundDrawable(new android.graphics.drawable.ColorDrawable(android.graphics.Color.BLACK));
        android.widget.TextView notice=new android.widget.TextView(this);notice.setTextColor(android.graphics.Color.WHITE);notice.setTextSize(18);notice.setGravity(android.view.Gravity.CENTER);
        String mode=getIntent().getStringExtra("mode");
        // 1.57: "restart" / "close" = Reiniciar app / Cerrar app desde Ajustes: cierra el proceso de conducción (:pilot)
        // y, si es reiniciar, vuelve a abrir PrexPilot.
        boolean own="restart".equals(mode)||"close".equals(mode);
        notice.setText("close".equals(mode)?ai.flow.common.Idioma.t("Cerrando PrexPilot…"):"restart".equals(mode)||"pilot".equals(mode)?ai.flow.common.Idioma.t("Preparando modelo…"):ai.flow.common.Idioma.t("Preparando grabación…"));setContentView(notice);
        ai.flow.android.debug.DebugRuntime.start(this,"transition");
        ai.flow.android.debug.DebugRuntime.event("mode_transition",getIntent().getStringExtra("mode"));
        boolean pilot="pilot".equals(mode)||own;
        if ("pilot".equals(mode)) for(ActivityManager.RunningServiceInfo s:getSystemService(ActivityManager.class).getRunningServices(Integer.MAX_VALUE)) {
            if(s.service.getClassName().equals(RecorderService.class.getName())) {
                startActivity(new Intent(this,MainActivity.class));finish();return;
            }
        }
        String process=getPackageName()+(own?":pilot":pilot?":routes":":pilot");
        List<ActivityManager.RunningAppProcessInfo> list=getSystemService(ActivityManager.class).getRunningAppProcesses();
        if(list!=null)for(ActivityManager.RunningAppProcessInfo p:list)if(p.uid==android.os.Process.myUid()&&process.equals(p.processName))android.os.Process.killProcess(p.pid);
        waitForStop(process,pilot,0);
    }
    void waitForStop(String name,boolean pilot,int attempt){
        if(isFinishing()||isDestroyed())return;
        List<ActivityManager.RunningAppProcessInfo> list=getSystemService(ActivityManager.class).getRunningAppProcesses();
        boolean alive=false;if(list!=null)for(ActivityManager.RunningAppProcessInfo p:list)if(p.uid==android.os.Process.myUid()&&name.equals(p.processName))alive=true;
        if(alive){if(attempt>=25){finish();return;}handler.postDelayed(()->waitForStop(name,pilot,attempt+1),200);return;}
        if("close".equals(getIntent().getStringExtra("mode"))){finishAndRemoveTask();return;}
        Intent next=new Intent(this,pilot?ai.flow.android.LoadingActivity.class:MainActivity.class);
        if(!pilot)next.putExtra("auto_record",true);
        next.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK|Intent.FLAG_ACTIVITY_CLEAR_TASK);startActivity(next);finish();
    }
    protected void onDestroy(){handler.removeCallbacksAndMessages(null);super.onDestroy();}
}
