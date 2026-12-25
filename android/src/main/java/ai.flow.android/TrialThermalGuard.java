package ai.flow.android;

import ai.flow.common.TrialThermalPolicy;
import ai.flow.modeld.ModelExecutor;
import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.os.*;
import org.json.JSONObject;
import java.io.*;

/** Reads public Android battery/thermal state; never changes system protections or charging. */
final class TrialThermalGuard {
    private final Context context;
    private final ModelExecutor model;
    private final ai.flow.android.sensor.CameraManager camera;
    private boolean cameraWasStarted;
    private final android.view.Window window;
    private final float normalBrightness;
    private final TrialThermalPolicy policy = new TrialThermalPolicy();
    // Low-speed pause (0.80), recent GPS evidence required: /sdcard/flowpilot/sin-pausa-parado disables it (desk benches with a GPS fix).
    private final ai.flow.common.ParkedPolicy parked = new ai.flow.common.ParkedPolicy();
    private final boolean parkedEnabled = !new File("/sdcard/flowpilot/sin-pausa-parado").exists();
    private boolean wasParked;
    private final Handler handler = new Handler(Looper.getMainLooper());
    private boolean running;
    private int previousLevel = -1;
    // Al abrir la app, hasta que el coche se mueve o pasan PLACING_MS, cámara y modelo encendidos aunque NAP duerma o
    // esté parado, para colocar el móvil con la foto fantasma y el texto de orientación. El calor sigue mandando.
    static final long PLACING_MS = 5 * 60_000L;
    static final float PLACING_FPS = 5f;
    private final long startedMs = SystemClock.elapsedRealtime();
    private boolean movedSinceStart;
    private final ai.flow.common.ChargeWatch charge = new ai.flow.common.ChargeWatch();
    private long lastChargeLogMs;
    TrialThermalGuard(Context context, ModelExecutor model, ai.flow.android.sensor.CameraManager camera) {
        this.context = context.getApplicationContext(); this.model = model; this.camera = camera;
        this.window = ((android.app.Activity)context).getWindow();
        this.normalBrightness = window.getAttributes().screenBrightness;
    }
    private final Runnable tick = new Runnable() {
        public void run() {
            if (!running) return;
            Intent battery = context.registerReceiver(null, new IntentFilter(Intent.ACTION_BATTERY_CHANGED));
            double c = battery != null && battery.hasExtra(BatteryManager.EXTRA_TEMPERATURE)
                    ? battery.getIntExtra(BatteryManager.EXTRA_TEMPERATURE, 0) / 10.0 : Double.NaN;
            PowerManager pm = (PowerManager)context.getSystemService(Context.POWER_SERVICE);
            int status = Build.VERSION.SDK_INT >= 29 && pm != null ? pm.getCurrentThermalStatus() : 0;
            // Desk test: /sdcard/flowpilot/termico-prueba holds a battery °C; it can only make things warmer.
            double sim = Double.NaN;
            try { sim = Double.parseDouble(new String(java.nio.file.Files.readAllBytes(new File("/sdcard/flowpilot/termico-prueba").toPath())).trim()); }
            catch (Exception ignored) {}
            double used = Double.isFinite(sim) && Double.isFinite(c) ? Math.max(c, sim) : c;
            int level = policy.update(used, status);
            boolean parkedNow = parkedEnabled && parked.update(parkedSpeed(), SystemClock.elapsedRealtime());
            ai.flow.common.DebugSignals.parkedPaused = parkedNow;
            if (parkedNow != wasParked) {
                ai.flow.android.debug.DebugRuntime.event(parkedNow ? "model_parked_pause" : "model_parked_resume", "speed_mps=" + parkedSpeed());
                System.out.println("PREXPILOT coche " + (parkedNow ? "parado 3 min: pausa (enfriar)" : "en marcha: reanuda"));
                wasParked = parkedNow;
            }
            ai.flow.common.DebugSignals.heatPaused = policy.paused();
            // 1.50: dormido hasta el doble tirón (NapWake); el CAN sigue leyéndose y pasando a PREX.
            boolean asleep = !ai.flow.common.nap.NapLoop.modelWanted();
            ai.flow.common.DebugSignals.napAsleep = asleep;
            // Punto 3: con NAP despierto, fps fijos NapLoop.AWAKE_FPS (0 = sin límite; NAP exige ≥ 16 planes/s); el calor lo gestiona
            // NapThermal: aviso a 43 °C y, a 44 °C o Android severo, NAP avisa 3 s y suelta. La pausa espera a que suelte.
            ai.flow.common.nap.NapLoop.thermal(used, status);
            boolean napHolds = ai.flow.common.nap.NapLoop.holding();
            // Móvil conectado a la panda (hay CAN) pero sin cargar.
            boolean plugged = battery != null && battery.getIntExtra(BatteryManager.EXTRA_PLUGGED, 0) != 0;
            int pct = battery != null ? battery.getIntExtra(BatteryManager.EXTRA_LEVEL, -1) * 100 / Math.max(1, battery.getIntExtra(BatteryManager.EXTRA_SCALE, 100)) : -1;
            boolean canOk = ai.flow.common.CanStatus.framesRecent();
            if (charge.update(canOk, plugged, napHolds, SystemClock.elapsedRealtime())) {
                System.out.println("PREXPILOT móvil sin carga con CAN: aviso");
                ai.flow.common.nap.NapLoop.Listener li = ai.flow.common.nap.NapLoop.listener;
                if (li != null) li.event(ai.flow.common.ChargeWatch.EV_SIN_CARGA);
            }
            ai.flow.common.DebugSignals.noCharge = charge.activo;
            int evBat = charge.bateria(pct, plugged, napHolds);
            if (evBat != 0) {
                System.out.println("PREXPILOT batería " + pct + " %: aviso");
                ai.flow.common.nap.NapLoop.Listener li = ai.flow.common.nap.NapLoop.listener;
                if (li != null) li.event(evBat);
            }
            logCharge(plugged, pct, c, canOk);
            float v = parkedSpeed();
            if (Float.isFinite(v) && v > 3f) movedSinceStart = true;
            boolean placing = !movedSinceStart && SystemClock.elapsedRealtime() - startedMs < PLACING_MS;
            ai.flow.common.DebugSignals.placing = placing;
            boolean paused = (policy.paused() && !napHolds) || (!placing && ((parkedNow && !napHolds) || asleep));
            // 1.62: colocando con NAP dormido basta con 5 fps (foto fantasma y orientación); sin límite calentaba de más.
            float cap = ai.flow.common.nap.NapLoop.awake() ? ai.flow.common.nap.NapLoop.AWAKE_FPS
                    : placing && asleep ? PLACING_FPS : policy.fpsCap();
            model.setThermalFpsCap(cap);
            model.setThermalPaused(paused);
            ai.flow.common.DebugSignals.thermalPaused=paused;
            if(previousLevel!=level){
                ai.flow.android.debug.DebugRuntime.event(paused?"model_thermal_pause":(previousLevel==TrialThermalPolicy.PAUSED?"model_thermal_resume":"model_thermal_level"),"level="+level+" cap_fps="+cap+" battery_c="+c+" sim_c="+sim+" android="+status);
                System.out.println("PREXPILOT térmico: nivel "+level+(paused?" (pausa)":cap>0?" ("+cap+" fps)":" (sin límite)")+", batería "+c+" °C"+(Double.isFinite(sim)?" (simulada "+sim+")":"")+", Android "+status);
                previousLevel=level;
            }
            // The launcher performs the initial setup; only resume a camera it already started.
            if (camera.isRunning()) cameraWasStarted = true;
            if (paused && camera.isRunning()) camera.stop();
            else if (!paused && cameraWasStarted && !camera.isRunning()) camera.start();
            android.view.WindowManager.LayoutParams attrs = window.getAttributes();
            // 1.01: at the 7 fps step the screen also dims (in the sun it is one of the main heat sources).
            float desired = paused ? 0.05f : level >= 3 ? 0.35f : normalBrightness;
            if (attrs.screenBrightness != desired) {
                attrs.screenBrightness = desired;
                window.setAttributes(attrs);
            }
            try {
                File dir = new File(Environment.getExternalStorageDirectory(), "Download/prexpilot/viajes");
                if (dir.isDirectory() || dir.mkdirs()) {
                    JSONObject record = new JSONObject();
                    record.put("battery_c", Double.isFinite(c) ? c : JSONObject.NULL);
                    record.put("android_thermal_status", status);
                    record.put("paused", paused);
                    record.put("parked", parkedNow);
                    record.put("asleep", asleep);
                    record.put("placing", placing);
                    record.put("plugged", plugged);
                    record.put("battery_pct", pct);
                    record.put("level", level);
                    if (Double.isFinite(sim)) record.put("simulated_c", sim);
                    record.put("fps_cap", cap);
                    record.put("monotonic_ms", System.nanoTime() / 1000000L);
                    File tmp = new File(dir, "thermal-state.tmp"), dst = new File(dir, "thermal-state.json");
                    try (FileOutputStream out = new FileOutputStream(tmp)) {
                        out.write(record.toString().getBytes(java.nio.charset.StandardCharsets.UTF_8));
                    }
                    tmp.renameTo(dst);
                }
            } catch (Exception ignored) { /* Pausing never depends on recording succeeding. */ }
            if (running) handler.postDelayed(this, 5000);
        }
    };
    /** Una línea por minuto en viajes/carga.csv: hora, %, cargando, °C, CAN (para ver cuándo deja de cargar). */
    private void logCharge(boolean plugged, int pct, double c, boolean canOk) {
        long now = System.currentTimeMillis();
        if (now - lastChargeLogMs < 60_000L) return;
        lastChargeLogMs = now;
        try {
            File dir = new File(Environment.getExternalStorageDirectory(), "Download/prexpilot/viajes");
            if (!dir.isDirectory() && !dir.mkdirs()) return;
            try (FileWriter w = new FileWriter(new File(dir, "carga.csv"), true)) {
                w.write(new java.text.SimpleDateFormat("yyyy-MM-dd HH:mm:ss", java.util.Locale.ROOT).format(new java.util.Date(now))
                        + "," + pct + "," + (plugged ? 1 : 0) + "," + c + "," + (canOk ? 1 : 0) + "\n");
            }
        } catch (Exception ignored) { }
    }
    /** Despertar/dormir ya, sin esperar al siguiente tick de 5 s. Desde cualquier hilo. */
    void poke() { handler.post(() -> { if (!running) return; handler.removeCallbacks(tick); tick.run(); }); }
    void start() { ai.flow.common.DebugSignals.workloadActive=true; running = true; handler.post(tick); }
    void stop() {
        running = false; ai.flow.common.DebugSignals.workloadActive=false;handler.removeCallbacks(tick);
        android.view.WindowManager.LayoutParams attrs = window.getAttributes();
        attrs.screenBrightness = normalBrightness; window.setAttributes(attrs);
    }
    /** 1.32: the car's CAN speed when the recorder has it, else the phone GPS. */
    private static float parkedSpeed() {
        return ai.flow.common.CarSpeed.mps();
    }
}
