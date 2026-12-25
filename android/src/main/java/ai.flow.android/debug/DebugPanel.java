package ai.flow.android.debug;
import ai.flow.app.BuildConfig;
import ai.flow.common.DebugSignals;
import android.app.Activity;
import android.os.*;
import android.graphics.Color;
import android.view.*;
import android.widget.*;
import org.json.JSONObject;
import java.util.Locale;

/** Debug-only overlay; operational recording/thermal notices remain separate. */
public final class DebugPanel {
    private final Activity activity;private final String mode;private final TextView text;
    private final View content; private final int padLeft,padTop,padRight,padBottom;
    private final Handler handler=new Handler(Looper.getMainLooper());
    public static DebugPanel attach(Activity activity,String mode){if(!BuildConfig.DIAGNOSTICS)return null;return new DebugPanel(activity,mode);}
    private DebugPanel(Activity activity,String mode){this.activity=activity;this.mode=mode;DebugRuntime.start(activity,mode);
        text=new TextView(activity);text.setTextColor(0xffa8ffb0);text.setBackgroundColor(0xc8000000);text.setTextSize(10);text.setTypeface(android.graphics.Typeface.MONOSPACE);text.setPadding(8,6,8,6);text.setClickable(false);text.setFocusable(false);
        content=activity.findViewById(android.R.id.content);
        padLeft=content.getPaddingLeft();padTop=content.getPaddingTop();padRight=content.getPaddingRight();padBottom=content.getPaddingBottom();
        // Reserve actual layout space: statistics must never cover an operational alert or button.
        text.addOnLayoutChangeListener((v,l,t,r,b,ol,ot,oright,ob)->{
            int bottom=padBottom+text.getHeight();
            if(content.getPaddingBottom()!=bottom)content.setPadding(padLeft,padTop,padRight,bottom);
        });
        FrameLayout.LayoutParams p=new FrameLayout.LayoutParams(-1,-2,Gravity.BOTTOM);
        ((ViewGroup)activity.getWindow().getDecorView()).addView(text,p);
    }
    private static String number(JSONObject j,String key,String format){return j.has(key)&&!j.isNull(key)?String.format(Locale.ROOT,format,j.optDouble(key)):"?";}
    private final Runnable tick=new Runnable(){public void run(){JSONObject j=DebugRuntime.latest;String status=j.optBoolean("recording")?"REC":j.optBoolean("thermal_pause")?(j.optBoolean("heat_pause")?"PAUSA TERMICA":ai.flow.common.DebugSignals.napAsleep&&!ai.flow.common.DebugSignals.parkedPaused?"DORMIDO (DOBLE TIRON)":"PAUSA BAJA VELOCIDAD"):mode;
        if("model".equals(mode)&&!j.optBoolean("thermal_pause")&&(j.isNull("model_age_s")||j.optDouble("model_age_s")>3))status+=" SIN DATOS";
        String value="DEBUG "+status+" | bateria "+number(j,"battery_c","%.1f")+" C | Android "+(j.isNull("android_thermal_status")?"?":j.optInt("android_thermal_status"))
            +" | "+("model".equals(mode)?"Cam pub ":"Cam ")+number(j,"camera_fps","%.1f")+" | vista "+number(j,"preview_fps","%.1f")+" | modelo "+number(j,"model_fps","%.1f")+" fps\n"
            +"GPS "+(j.optBoolean("gps_fresh")?"OK":"sin dato reciente")+" "+number(j,"gps_age_s","%.1f")+"s / "+number(j,"gps_accuracy_m","%.0f")+"m"
            +" | PID "+j.optInt("pid")+" | CPU "+number(j,"process_cpu_percent_one_core","%.0f")+"% | libre "+(j.isNull("free_bytes")?"?":String.format(Locale.ROOT,"%.1f",j.optDouble("free_bytes")/1e9))+"GB | log "+j.optString("diagnostics_writer","iniciando");
        if(!text.getText().toString().equals(value))text.setText(value);handler.postDelayed(this,1000);
    }};
    public void resume(){DebugRuntime.activity(activity,mode,activity.getClass().getSimpleName(),true);handler.removeCallbacks(tick);handler.post(tick);}
    public void pause(){DebugRuntime.activity(activity,mode,activity.getClass().getSimpleName(),false);handler.removeCallbacks(tick);}
    public void destroy(){handler.removeCallbacksAndMessages(null);content.setPadding(padLeft,padTop,padRight,padBottom);ViewGroup parent=(ViewGroup)text.getParent();if(parent!=null)parent.removeView(text);}
}
