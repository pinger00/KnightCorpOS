package ai.flow.android.routes;
import android.app.Activity;
import android.content.Intent;
import android.graphics.Color;
import android.view.Gravity;
import android.view.ViewGroup;
import android.widget.Button;
import android.widget.FrameLayout;
public final class RecButton {
    public static void attach(Activity activity) {
        Button button = new Button(activity);
        button.setText("● REC");
        button.setTextColor(Color.WHITE);
        button.setBackgroundTintList(android.content.res.ColorStateList.valueOf(0xffa01818));
        button.setContentDescription(ai.flow.common.Idioma.t("Entrar en modo dashcam"));
        float density = activity.getResources().getDisplayMetrics().density;
        FrameLayout.LayoutParams params = new FrameLayout.LayoutParams((int)(100*density), (int)(48*density), Gravity.TOP|Gravity.RIGHT);
        params.topMargin=(int)(8*density);params.rightMargin=(int)(12*density);
        button.setElevation(30*density);
        ((ViewGroup)activity.getWindow().getDecorView()).addView(button,params);
        // Con NAP enganchado no hace nada; pasar a dashcam cierra el piloto y NAP soltaría sin aviso.
        button.setOnClickListener(v -> {
            if (ai.flow.common.nap.NapLoop.holding()) { android.widget.Toast.makeText(activity, ai.flow.common.Idioma.t("Suelta PrexPilot antes de pasar a dashcam"), android.widget.Toast.LENGTH_LONG).show(); return; }
            button.setEnabled(false);activity.startActivity(new Intent(activity, ModeActivity.class).putExtra("mode","routes"));activity.finish();});
    }
}
