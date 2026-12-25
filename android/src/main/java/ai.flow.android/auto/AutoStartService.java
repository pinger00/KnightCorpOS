package ai.flow.android.auto;

import android.annotation.SuppressLint;
import android.app.ActivityManager;
import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.app.Service;
import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.content.pm.PackageManager;
import android.location.Location;
import android.location.LocationListener;
import android.location.LocationManager;
import android.os.BatteryManager;
import android.os.Bundle;
import android.os.IBinder;
import android.os.Looper;
import android.os.SystemClock;

import ai.flow.android.LoadingActivity;

/**
 * PrexPilot opens by itself in the car, without touching the screen (the phone goes with the driver, so
 * «plugged in» alone is not enough: it also charges at home). While charging it listens to the GPS; after a
 * few fresh fixes above {@link #START_KMH} it opens PrexPilot, over the lock screen if needed. Unplugged,
 * it stops listening. Nothing is sent anywhere: positions are only compared on the phone.
 * */
public class AutoStartService extends Service implements LocationListener {
    static final String WAIT_CHANNEL = "prexpilot_auto";
    static final String START_CHANNEL = "prexpilot_auto_start";
    static final float START_KMH = 15f;
    static final int FIXES_NEEDED = 10;      // ten seconds in a row
    static final float MAX_ACCURACY_M = 25f;
    static final float MIN_TRAVEL_M = 60f;   // indoor glitches report 30-38 km/h without really moving
    static final long RETRY_MS = 120_000;   // after a launch, do not insist for two minutes

    private boolean listening = false;
    private int fastFixes = 0;
    private long lastLaunch = 0;
    private float lastKmh = 0;
    private Location firstFast = null;

    /** Also kept in a file: the system log only holds the last minute on this phone (camera spam). */
    static void note(String text) {
        System.out.println("PREXPILOT auto: " + text);
        try (java.io.FileWriter f = new java.io.FileWriter("/sdcard/Download/prexpilot/arranque-auto.log", true)) {
            f.write(new java.text.SimpleDateFormat("yyyy-MM-dd HH:mm:ss", java.util.Locale.ROOT).format(new java.util.Date()) + " " + text + "\n");
        } catch (Exception ignored) {
        }
    }

    public static void start(Context context) {
        try {
            context.startForegroundService(new Intent(context, AutoStartService.class));
        } catch (Exception e) {
            System.out.println("PREXPILOT auto: no se pudo iniciar el servicio: " + e);
        }
    }

    private final BroadcastReceiver power = new BroadcastReceiver() {
        @Override public void onReceive(Context c, Intent i) { update(Intent.ACTION_POWER_CONNECTED.equals(i.getAction())); }
    };

    @Override
    public void onCreate() {
        super.onCreate();
        NotificationManager nm = getSystemService(NotificationManager.class);
        nm.createNotificationChannel(new NotificationChannel(WAIT_CHANNEL, ai.flow.common.Idioma.t("Arranque automático"), NotificationManager.IMPORTANCE_MIN));
        nm.createNotificationChannel(new NotificationChannel(START_CHANNEL, ai.flow.common.Idioma.t("Abrir PrexPilot en marcha"), NotificationManager.IMPORTANCE_HIGH));
        startForeground(41, new Notification.Builder(this, WAIT_CHANNEL)
                .setSmallIcon(android.R.drawable.ic_menu_mylocation)
                .setContentTitle("PrexPilot")
                .setContentText(ai.flow.common.Idioma.t("Se abrirá solo al circular con el móvil cargando"))
                .build());
        IntentFilter filter = new IntentFilter(Intent.ACTION_POWER_CONNECTED);
        filter.addAction(Intent.ACTION_POWER_DISCONNECTED);
        registerReceiver(power, filter);
        update(isCharging());
    }

    @Override public int onStartCommand(Intent intent, int flags, int startId) { return START_STICKY; }

    private boolean isCharging() {
        Intent battery = registerReceiver(null, new IntentFilter(Intent.ACTION_BATTERY_CHANGED));
        int plugged = battery == null ? 0 : battery.getIntExtra(BatteryManager.EXTRA_PLUGGED, 0);
        return plugged != 0;
    }

    @SuppressLint("MissingPermission")
    private void update(boolean charging) {
        LocationManager lm = getSystemService(LocationManager.class);
        if (charging && !listening) {
            if (checkSelfPermission(android.Manifest.permission.ACCESS_FINE_LOCATION) != PackageManager.PERMISSION_GRANTED) return;
            lm.requestLocationUpdates(LocationManager.GPS_PROVIDER, 1000, 0, this, Looper.getMainLooper());
            listening = true;
            fastFixes = 0;
            note("cargando, escuchando el GPS");
        } else if (!charging && listening) {
            lm.removeUpdates(this);
            listening = false;
            note("desenchufado, deja de escuchar");
        }
    }

    @Override
    public void onLocationChanged(Location l) {
        long ageNanos = SystemClock.elapsedRealtimeNanos() - l.getElapsedRealtimeNanos();
        boolean fresh = ageNanos >= 0 && ageNanos <= 3_000_000_000L;
        boolean fast = fresh && l.hasSpeed() && l.getSpeed() * 3.6f >= START_KMH
                && l.hasAccuracy() && l.getAccuracy() <= MAX_ACCURACY_M;
        if (!fast) { fastFixes = 0; firstFast = null; return; }
        if (fastFixes++ == 0) firstFast = new Location(l);
        lastKmh = l.getSpeed() * 3.6f;
        if (fastFixes < FIXES_NEEDED || firstFast == null || firstFast.distanceTo(l) < MIN_TRAVEL_M || pilotRunning()) return;
        long now = SystemClock.elapsedRealtime();
        if (now - lastLaunch < RETRY_MS) return;
        lastLaunch = now;
        launch();
    }

    private boolean pilotRunning() {
        ActivityManager am = getSystemService(ActivityManager.class);
        if (am.getRunningAppProcesses() == null) return false;
        for (ActivityManager.RunningAppProcessInfo p : am.getRunningAppProcesses()) {
            if (p.processName.endsWith(":pilot") || p.processName.endsWith(":routes")) return true;
        }
        return false;
    }

    private void launch() {
        Intent open = new Intent(this, LoadingActivity.class).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
        note(String.format(java.util.Locale.ROOT, "en marcha (%.0f km/h), abriendo PrexPilot", lastKmh));
        try {
            startActivity(open);   // allowed when the app may draw over others
        } catch (Exception e) {
            System.out.println("PREXPILOT auto: apertura directa denegada: " + e);
        }
        // Android 10 blocks background launches otherwise; a full-screen notification opens it with the
        // screen off or locked (as an incoming call does).
        PendingIntent pi = PendingIntent.getActivity(this, 0, open, PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE);
        getSystemService(NotificationManager.class).notify(42, new Notification.Builder(this, START_CHANNEL)
                .setSmallIcon(android.R.drawable.ic_menu_mylocation)
                .setContentTitle("PrexPilot")
                .setContentText(ai.flow.common.Idioma.t("En marcha: abriendo PrexPilot"))
                .setCategory(Notification.CATEGORY_CALL)
                .setFullScreenIntent(pi, true)
                .setAutoCancel(true)
                .setTimeoutAfter(30_000)
                .build());
    }

    @Override
    public void onDestroy() {
        unregisterReceiver(power);
        if (listening) getSystemService(LocationManager.class).removeUpdates(this);
        super.onDestroy();
    }

    @Override public IBinder onBind(Intent intent) { return null; }
    @Override public void onStatusChanged(String provider, int status, Bundle extras) {}
    @Override public void onProviderEnabled(String provider) {}
    @Override public void onProviderDisabled(String provider) {}
}
