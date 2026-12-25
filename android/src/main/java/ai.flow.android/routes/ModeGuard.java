package ai.flow.android.routes;
import android.app.Activity;
import android.app.ActivityManager;
import android.content.Intent;
public final class ModeGuard {
    private static java.io.FileOutputStream lockStream;
    private static java.nio.channels.FileLock cameraLock;
    public static synchronized boolean acquire(android.content.Context context) {
        if (cameraLock != null && cameraLock.isValid()) return true;
        try {
            lockStream = new java.io.FileOutputStream(new java.io.File(context.getFilesDir(), "camera-workload.lock"), true);
            cameraLock = lockStream.getChannel().tryLock();
            if (cameraLock != null) return true;
        } catch (Exception ignored) { }
        release();
        return false;
    }
    public static synchronized void release() {
        try { if (cameraLock != null) cameraLock.release(); } catch (Exception ignored) { }
        try { if (lockStream != null) lockStream.close(); } catch (Exception ignored) { }
        cameraLock = null; lockStream = null;
    }

    public static boolean redirectIfRecording(Activity activity) {
        for (ActivityManager.RunningServiceInfo service : activity.getSystemService(ActivityManager.class).getRunningServices(Integer.MAX_VALUE)) {
            if (service.service.getClassName().equals(RecorderService.class.getName())) {
                activity.startActivity(new Intent(activity, MainActivity.class));
                activity.finish();
                return true;
            }
        }
        if (!acquire(activity)) {
            android.widget.Toast.makeText(activity, ai.flow.common.Idioma.t("La cámara está reservada para grabar ruta"), android.widget.Toast.LENGTH_LONG).show();
            activity.startActivity(new Intent(activity, MainActivity.class));
            activity.finish();
            return true;
        }
        return false;
    }
}
