package ai.flow.android;

import ai.flow.app.R;
import ai.flow.common.ParamsInterface;
import ai.flow.common.ParamsClient;
import android.widget.TextView;
import java.util.concurrent.atomic.AtomicBoolean;
import ai.flow.common.StartupTrace;
import android.Manifest;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.os.Environment;
import android.provider.Settings;
import android.view.Window;
import android.view.WindowManager;
import android.widget.ImageView;
import androidx.appcompat.app.AppCompatActivity;
import androidx.core.app.ActivityCompat;
import androidx.core.content.ContextCompat;
import com.bumptech.glide.Glide;
import com.termux.shared.termux.TermuxConstants;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;

import static android.os.Build.VERSION.SDK_INT;

public class LoadingActivity extends AppCompatActivity {
    private ai.flow.android.debug.DebugPanel debugPanel;

    List<String> requiredPermissions = Arrays.asList(Manifest.permission.CAMERA,
            Manifest.permission.WRITE_EXTERNAL_STORAGE,
            Manifest.permission.READ_EXTERNAL_STORAGE,
            // Prexpilot: no microphone, no phone state (only used to read ANDROID_ID).
            Manifest.permission.WAKE_LOCK,
            Manifest.permission.VIBRATE);
    private volatile boolean permissionsAsked = false;

    public boolean bootComplete = false;
    private final AtomicBoolean bootInProgress = new AtomicBoolean(false);
    private final android.os.Handler retryHandler = new android.os.Handler(android.os.Looper.getMainLooper());
    private int retryCount = 0;
    private final Runnable retryBoot = () -> {
        if (!isFinishing() && !isDestroyed() && !bootComplete) ensureBoot();
    };

    /** Called when the activity is first created. */
    @Override
    public void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        ai.flow.android.auto.AutoStartService.start(this);   // opens PrexPilot by itself next time in the car
        if (ai.flow.android.routes.ModeGuard.redirectIfRecording(this)) return;

        StartupTrace.mark("loading.create");

        supportRequestWindowFeature(Window.FEATURE_NO_TITLE);
        Window window = getWindow();
        window.setFlags(WindowManager.LayoutParams.FLAG_FULLSCREEN, WindowManager.LayoutParams.FLAG_FULLSCREEN);
        window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
        setContentView(R.layout.activity_loading);
        ai.flow.android.routes.RecButton.attach(this);
        debugPanel=ai.flow.android.debug.DebugPanel.attach(this,"starting");

        ImageView imageView = findViewById(R.id.spinner);
        Glide.with(this).load(R.drawable.spinner).into(imageView);

        ensureBoot();
    }

    private boolean checkPermissions() {
        for (String permission: requiredPermissions){
            if (ContextCompat.checkSelfPermission(this, permission) != PackageManager.PERMISSION_GRANTED) {
                return false;
            }
        }

        // External storage access permissions for android 12 and above.
        if (SDK_INT >= Build.VERSION_CODES.R)
            return Environment.isExternalStorageManager();
        return true;
    }

    private void showBootError() {
        runOnUiThread(() -> {
            if (isFinishing() || isDestroyed()) return;
            TextView text = findViewById(R.id.boot_text);
            text.setText(ai.flow.common.Idioma.t("Recuperación automática. No es necesario tocar la pantalla."));
            text.setOnClickListener(null);
            retryHandler.removeCallbacks(retryBoot);
            long delay = Math.min(30000L, 5000L << Math.min(retryCount++, 3));
            StartupTrace.mark("loading.auto_retry_scheduled");
            retryHandler.postDelayed(retryBoot, delay);
        });
    }

    private void ensureBoot(){
        if (!bootInProgress.compareAndSet(false, true)) return;
        runOnUiThread(() -> {
            TextView text = findViewById(R.id.boot_text);
            text.setText(ai.flow.common.Idioma.t("Iniciando servicios de PrexPilot…"));
            text.setOnClickListener(null);
        });
        new Thread(new Runnable() {
            public void run() {
                try {
                // request permissions and wait till granted.
                long permissionsStart = StartupTrace.begin("loading.permissions");
                if (!checkPermissions()) runOnUiThread(() -> { showPermissionHelp(); if (!permissionsAsked) requestPermissions(); });
                while (!checkPermissions()){
                    if (isFinishing() || isDestroyed()) return;
                    try {
                        Thread.sleep(100);
                    } catch (InterruptedException e) {
                        throw new RuntimeException(e);
                    }
                }

                // boot all the flowpilot daemons in non-java land.
                StartupTrace.end("loading.permissions", permissionsStart);
                try {
                    ai.flow.common.DiagnosticMediaDirectory.ensure(new java.io.File("/sdcard/Download/prexpilot"));
                    System.out.println("PREXPILOT diagnostic media exclusion ready");
                } catch (java.io.IOException e) {
                    System.out.println("PREXPILOT diagnostic media exclusion failed: " + e.getClass().getSimpleName());
                }

                try {
                    if (ai.flow.common.PrimeraVez.preparar(new java.io.File("/sdcard/flowpilot"))) System.out.println("PREXPILOT móvil nuevo: opciones puestas");
                    System.out.println("PREXPILOT gráficos copiados: " + Graficos.copiar(getAssets(), new java.io.File("/sdcard/flowpilot")));
                } catch (java.io.IOException e) { throw new RuntimeException(e); }

                // Half-finished install: say so and wait for the installer to copy them, instead of failing further on.
                java.io.File fp = new java.io.File("/sdcard/flowpilot");
                final String falta = ai.flow.common.PrimeraVez.faltaModelo(fp);
                if (falta != null) {
                    System.out.println("PREXPILOT faltan los modelos: " + falta);
                    runOnUiThread(() -> ((TextView) findViewById(R.id.boot_text)).setText(java.util.Locale.getDefault().getLanguage().equals("es")
                            ? "Faltan los modelos de conducción.\nConecta el móvil al PC y repite «PrexPilot en el móvil» en el instalador.\n(" + falta + ")"
                            : "The driving models are missing.\nConnect the phone to the PC and run \"PrexPilot on the phone\" again in the installer.\n(" + falta + ")"));
                    while (ai.flow.common.PrimeraVez.faltaModelo(fp) != null) {
                        if (isFinishing() || isDestroyed()) return;
                        try { Thread.sleep(1000); } catch (InterruptedException e) { throw new RuntimeException(e); }
                    }
                }

                // PrexPilot without Termux: nothing to boot or wait for outside the app.
                boolean standalone = ai.flow.common.ParamsInterface.standalone();
                long termuxStart = StartupTrace.begin("loading.termux");
                if (!standalone) bootTermux();
                StartupTrace.end("loading.termux", termuxStart);
                long paramsStart = StartupTrace.begin("loading.params_probe");

                if (!standalone && !ParamsClient.awaitReady(45000)) {
                    StartupTrace.mark("loading.params_timeout");
                    ai.flow.android.debug.DebugRuntime.event("boot_timeout","params_45s");
                    showBootError();
                    return;
                }
                StartupTrace.end("loading.params_probe", paramsStart);

                bootComplete = true;
                retryHandler.removeCallbacks(retryBoot);

                Intent intent = new Intent(getApplicationContext(), AndroidLauncher.class);
                StartupTrace.mark("loading.launch_ui");
                runOnUiThread(() -> {
                    if (isFinishing() || isDestroyed()) return;
                    startActivity(intent);
                    finish();
                });
                } catch (RuntimeException e) {
                    StartupTrace.mark("loading.failed");
                    ai.flow.android.debug.DebugRuntime.event("boot_error",e.getClass().getSimpleName());
                    showBootError();
                } finally {
                    bootInProgress.set(false);
                }
            }
        }).start();
    }

    public void bootTermux(){
        Intent intent = new Intent();
        intent.setClassName(TermuxConstants.TERMUX_PACKAGE_NAME, TermuxConstants.TERMUX_APP.RUN_COMMAND_SERVICE_NAME);
        intent.setAction(TermuxConstants.TERMUX_APP.RUN_COMMAND_SERVICE.ACTION_RUN_COMMAND);
        intent.putExtra(TermuxConstants.TERMUX_APP.RUN_COMMAND_SERVICE.EXTRA_COMMAND_PATH, "/data/data/com.termux/files/usr/bin/bash");
        intent.putExtra(TermuxConstants.TERMUX_APP.RUN_COMMAND_SERVICE.EXTRA_ARGUMENTS, new String[]{"boot_flowpilot"});
        intent.putExtra(TermuxConstants.TERMUX_APP.RUN_COMMAND_SERVICE.EXTRA_WORKDIR, "/data/data/com.termux/files/home");
        intent.putExtra(TermuxConstants.TERMUX_APP.RUN_COMMAND_SERVICE.EXTRA_BACKGROUND, true);
        intent.putExtra(TermuxConstants.TERMUX_APP.RUN_COMMAND_SERVICE.EXTRA_SESSION_ACTION, "0");
        intent.putExtra(TermuxConstants.TERMUX_APP.RUN_COMMAND_SERVICE.EXTRA_COMMAND_LABEL, "boot flowpilot");
        startService(intent);
    }

    /** What is missing, on screen. Tapping it asks again (or opens the app's settings once Android no longer asks). */
    private void showPermissionHelp() {
        TextView text = findViewById(R.id.boot_text);
        text.setText(java.util.Locale.getDefault().getLanguage().equals("es")
                ? "PrexPilot necesita permiso para la cámara y los archivos.\nToca aquí para dárselo."
                : "PrexPilot needs permission for the camera and files.\nTap here to allow it.");
        text.setOnClickListener(v -> {
            for (String p : new String[]{Manifest.permission.CAMERA, Manifest.permission.WRITE_EXTERNAL_STORAGE})
                if (ContextCompat.checkSelfPermission(this, p) != PackageManager.PERMISSION_GRANTED && !ActivityCompat.shouldShowRequestPermissionRationale(this, p)) {
                    startActivity(new Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.parse("package:" + getPackageName())));
                    return;
                }
            requestPermissions();
        });
    }

    private void requestPermissions() {
        permissionsAsked = true;
        List<String> requestPermissions = new ArrayList<>();
        for (String permission: requiredPermissions){
            if (ContextCompat.checkSelfPermission(this, permission) != PackageManager.PERMISSION_GRANTED)
                requestPermissions.add(permission);
        }
        // Optional: the phone's GPS (open by itself in the car, calibrate without the car's speed). Not required to start.
        if (ContextCompat.checkSelfPermission(this, Manifest.permission.ACCESS_FINE_LOCATION) != PackageManager.PERMISSION_GRANTED) {
            requestPermissions.add(Manifest.permission.ACCESS_FINE_LOCATION);
        }
        if (!requestPermissions.isEmpty())
            ActivityCompat.requestPermissions(this, requestPermissions.toArray(new String[0]), 1);

        // External storage access permissions for android 12 and above.
        if (SDK_INT >= Build.VERSION_CODES.R) {
            if (Environment.isExternalStorageManager())
                return;
            try {
                Intent intent = new Intent(Settings.ACTION_MANAGE_APP_ALL_FILES_ACCESS_PERMISSION);
                intent.addCategory("android.intent.category.DEFAULT");
                intent.setData(Uri.parse(String.format("package:%s",getApplicationContext().getPackageName())));
                startActivityForResult(intent, 6969);
            } catch (Exception e) {
                Intent intent = new Intent();
                intent.setAction(Settings.ACTION_MANAGE_ALL_FILES_ACCESS_PERMISSION);
                startActivityForResult(intent, 6969);
            }
        }
    }

    @Override
    protected void onStart() {
        super.onStart();
    }

    @Override
    protected void onResume() {
        super.onResume();
        if(debugPanel!=null)debugPanel.resume();
    }

    @Override
    protected void onPause() {
        if(debugPanel!=null)debugPanel.pause();
        super.onPause();
    }

    @Override
    protected void onStop() {
        super.onStop();
    }

    @Override
    public void onDestroy() {
        if(debugPanel!=null)debugPanel.destroy();
        retryHandler.removeCallbacks(retryBoot);
        super.onDestroy();
    }

    @Override
    public void onBackPressed() {
        return;
    }
}