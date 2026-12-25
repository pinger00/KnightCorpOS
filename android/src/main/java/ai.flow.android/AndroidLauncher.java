package ai.flow.android;

import ai.flow.android.sensor.CameraManager;
import ai.flow.android.sensor.SensorManager;
import ai.flow.android.vision.SNPEModelRunner;
import ai.flow.app.FlowUI;
import ai.flow.common.ParamsInterface;
import ai.flow.common.StartupTrace;
import ai.flow.common.Path;
import ai.flow.hardware.HardwareManager;
import ai.flow.launcher.Launcher;
import ai.flow.modeld.*;
import ai.flow.sensor.SensorInterface;
import android.annotation.SuppressLint;
import android.app.Application;
import android.content.Context;
import android.os.Process;
import android.os.*;
import android.provider.Settings;
import android.system.ErrnoException;
import android.system.Os;
import android.telephony.TelephonyManager;
import android.view.LayoutInflater;
import android.view.View;
import android.view.ViewGroup;
import android.widget.Toast;
import androidx.fragment.app.FragmentActivity;
import androidx.fragment.app.FragmentTransaction;
import com.badlogic.gdx.backends.android.AndroidApplicationConfiguration;
import com.badlogic.gdx.backends.android.AndroidFragmentApplication;
import org.acra.ACRA;
import org.acra.BuildConfig;
import org.acra.ErrorReporter;
import org.acra.config.CoreConfigurationBuilder;
import org.acra.config.HttpSenderConfigurationBuilder;
import org.acra.config.ToastConfigurationBuilder;
import org.acra.data.StringFormat;
import org.acra.sender.HttpSender;
import org.jetbrains.annotations.NotNull;

import java.util.*;


/** Launches the main android flowpilot application. */
public class AndroidLauncher extends FragmentActivity implements AndroidFragmentApplication.Callbacks {
	public static Map<String, SensorInterface> sensors;
	public static Context appContext;
	public static ParamsInterface params;
    private TrialThermalGuard trialThermalGuard;
    private ai.flow.android.debug.DebugPanel debugPanel;

	@SuppressLint("HardwareIds")
	@Override
	protected void onCreate(Bundle savedInstanceState) {
        long activityStart = StartupTrace.begin("activity.create");
		// The fragment owns live camera/model objects, which cannot be restored from a Bundle.
        // Rebuild it below instead of asking Android to instantiate its runtime-only constructor.
        super.onCreate(null);
        if (ai.flow.android.routes.ModeGuard.redirectIfRecording(this)) return;

		appContext = getApplicationContext();

		// set environment variables from intent extras.
		Bundle bundle = getIntent().getExtras();
		if (bundle != null) {
			for (String key : bundle.keySet()) {
				if (bundle.get(key) == null)
					continue;
				try {
					Os.setenv(key, (String)bundle.get(key), true);
				} catch (Exception ignored) {
				}
			}
		}

		try {
			Os.setenv("USE_GPU", "1", true);
		} catch (ErrnoException e) {
			throw new RuntimeException(e);
		}


		HardwareManager androidHardwareManager = new AndroidHardwareManager(getWindow());
		// keep app from dimming due to inactivity.
		androidHardwareManager.enableScreenWakeLock(true);

		// get wakelock so we can switch windows without getting killed.
		PowerManager powerManager = (PowerManager) getSystemService(POWER_SERVICE);
		PowerManager.WakeLock wakeLock = powerManager.newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "ai.flow.app::wakelock");

		// PrexPilot: hold it. This P30 reboots when the CPU enters deep sleep (hardware fault seen since), and
		// keeping the screen on is not enough when the screen goes off anyway (lock, cover magnet). With Termux
		// open (which holds its own wake lock) the phone stopped rebooting. Released in onDestroy. Guarded:
		// flowpilot noted it crashed on some devices.
		try {
			wakeLock.setReferenceCounted(false);
			wakeLock.acquire();
			cpuWakeLock = wakeLock;
			System.out.println("PREXPILOT: bloqueo de reposo del procesador activo");
		} catch (Exception e){
			System.err.println("PREXPILOT: no se pudo mantener despierto el procesador: " + e);
		}

		// tune system for max throughput. Does this really help ?
		//if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.N) {
		//	getWindow().setSustainedPerformanceMode(true);
		//}

		params = ParamsInterface.getInstance();

		// Prexpilot: ANDROID_ID needs no phone permission.
		String dongleID = Settings.Secure.getString(appContext.getContentResolver(), Settings.Secure.ANDROID_ID);

		// populate device specific info.
		params.put("DongleId", dongleID);
		// In-process only: keyvald accepts a fixed list of keys and an unknown one kills its put thread.
		System.setProperty("prexpilot.version", ai.flow.app.BuildConfig.VERSION_NAME.replace("-", " "));
		params.put("DeviceManufacturer", Build.MANUFACTURER);
		params.put("DeviceModel", Build.MODEL);

		AndroidApplicationConfiguration configuration = new AndroidApplicationConfiguration();
		CameraManager cameraManager = new CameraManager(getApplication().getApplicationContext(), 20);
		SensorManager sensorManager = new SensorManager(appContext, 100);
		sensors = new HashMap<String, SensorInterface>() {{
			put("roadCamera", cameraManager);
			put("motionSensors", sensorManager);
			// PrexPilot: GPS speed for calibration when no panda gives the car speed (optional permission).
			new ai.flow.android.sensor.GpsPublisher(appContext).start();
			// PrexPilot 1.06: the phone's gyroscope in every output row, an independent check of the plan's turn.
			new ai.flow.android.sensor.ImuRecorder(appContext).start();
			// PrexPilot 1.19: the car's CAN from the panda over USB, listening only (off without /sdcard/flowpilot/can-grabar).
			ai.flow.android.can.PandaRecorder.startIfEnabled(appContext);
		}};

		int pid = Process.myPid();

		String modelPath = Path.getModelDir();

		ModelRunner model;
		boolean useGPU = true; // always use gpus on android phones.
		if (params.getBool("UseSNPE"))
			model = new SNPEModelRunner(getApplication(), modelPath, useGPU);
		else
			model = new TNNModelRunner(modelPath, useGPU);

        boolean captureShadowImu = new java.io.File("/sdcard/flowpilot/shadow-imu-capture").isFile();
        if (captureShadowImu || new java.io.File("/sdcard/flowpilot/shadow-vision-capture").isFile())
            System.setProperty("prex.shadow.run", java.util.UUID.randomUUID().toString());
        String shadowUsbToken = getIntent().getStringExtra("prexShadowUsb");
        if (shadowUsbToken != null && shadowUsbToken.matches("[0-9a-f]{32}")) {
            ai.flow.android.can.SteeringExitAudio shadowAudio = new ai.flow.android.can.SteeringExitAudio(appContext);
            ai.flow.common.ShadowUsbBench.start(shadowUsbToken, shadowAudio::playNotice);
        }
		ModelExecutor modelExecutor;
		modelExecutor = new ModelExecutorF2(model);
		Launcher launcher = new Launcher(sensors, modelExecutor);
        PreflightCapture.install(appContext,modelExecutor);
        if (captureShadowImu)
            shadowImuFile = new ai.flow.android.sensor.ShadowImuFile(appContext, System.getProperty("prex.shadow.run"));
        trialThermalGuard = new TrialThermalGuard(this, modelExecutor, cameraManager);
        // 1.50: el lazo de NAP decide cuándo despertar cámara y modelo (doble tirón); arranca ya para que el
        // modelo empiece dormido aunque aún no haya llegado CAN.
        if (ai.flow.common.nap.NapLoop.ENABLED) {
            ai.flow.android.can.NapVoice.get(appContext);   // Frases con la voz del perfil
            ai.flow.android.can.NapWakeAudio wakeAudio = new ai.flow.android.can.NapWakeAudio(appContext);
            final TrialThermalGuard guard = trialThermalGuard;
            ai.flow.common.nap.NapLoop.listener = ev -> { wakeAudio.event(ev); guard.poke(); };
            ai.flow.common.nap.NapLoop.get();
            ai.flow.android.can.PrepareListener.start(appContext);   // 1.51: «prepara auto» por voz desde PREX
        }
        trialThermalGuard.start();

		ErrorReporter ACRAreporter = ACRA.getErrorReporter();
		ACRAreporter.putCustomData("DongleId", dongleID);
		ACRAreporter.putCustomData("AndroidAppVersion", ai.flow.app.BuildConfig.VERSION_NAME);
		ACRAreporter.putCustomData("FlowpilotVersion", params.getString("Version"));
		ACRAreporter.putCustomData("VersionMisMatch", checkVersionMisMatch().toString());

		ACRAreporter.putCustomData("GitCommit", params.getString("GitCommit"));
		ACRAreporter.putCustomData("GitBranch", params.getString("GitBranch"));
		ACRAreporter.putCustomData("GitRemote", params.getString("GitRemote"));

		MainFragment fragment = new MainFragment(new FlowUI(launcher, androidHardwareManager, pid));
		cameraManager.setLifeCycleFragment(fragment);
		FragmentTransaction trans = getSupportFragmentManager().beginTransaction();
		trans.replace(android.R.id.content, fragment);
		trans.commit();
        ai.flow.android.routes.RecButton.attach(this);
        ai.flow.common.AppControl.restart = () -> runOnUiThread(() -> { startActivity(new android.content.Intent(this, ai.flow.android.routes.ModeActivity.class).putExtra("mode", "restart")); finish(); });
        ai.flow.common.AppControl.close = () -> runOnUiThread(() -> { startActivity(new android.content.Intent(this, ai.flow.android.routes.ModeActivity.class).putExtra("mode", "close")); finish(); });
        debugPanel=ai.flow.android.debug.DebugPanel.attach(this,"model");
        StartupTrace.end("activity.create", activityStart);
	}

    @Override protected void onResume(){super.onResume();if(debugPanel!=null)debugPanel.resume();}
    private ai.flow.android.sensor.ShadowImuFile shadowImuFile;

    @Override protected void onPause(){if(debugPanel!=null)debugPanel.pause();super.onPause();}

    PowerManager.WakeLock cpuWakeLock;

    @Override
    protected void onDestroy() {
        if (shadowImuFile != null) shadowImuFile.close();
        try { if (cpuWakeLock != null && cpuWakeLock.isHeld()) cpuWakeLock.release(); } catch (Exception ignored) {}
        if(debugPanel!=null)debugPanel.destroy();
        if (trialThermalGuard != null) trialThermalGuard.stop();
        super.onDestroy();
    }

	public static class MainFragment extends AndroidFragmentApplication {
		FlowUI flowUI;

		MainFragment(FlowUI flowUI) {
			this.flowUI = flowUI;
		}

		@Override
		public View onCreateView(@NotNull LayoutInflater inflater, ViewGroup container, Bundle savedInstanceState) {
			return initializeForView(flowUI);
		}
	}

	@Override
	protected void attachBaseContext(Context base) {
		super.attachBaseContext(base);
		initACRA(base);
	}

	private void initACRA(Context base) {
		String ACRA_URI = null, ACRA_AUTH_LOGIN = null, ACRA_AUTH_PASSWORD = null;
		try {
			ACRA_URI = (String)ai.flow.app.BuildConfig.class.getField("ACRA_URI").get(null);
			ACRA_AUTH_LOGIN = (String)ai.flow.app.BuildConfig.class.getField("ACRA_AUTH_LOGIN").get(null);
			ACRA_AUTH_PASSWORD = (String)ai.flow.app.BuildConfig.class.getField("ACRA_AUTH_PASSWORD").get(null);
		} catch (Exception e) {}

		if (ACRA_URI == null || ACRA_AUTH_LOGIN == null || ACRA_AUTH_PASSWORD == null)
			return;

		CoreConfigurationBuilder builder = new CoreConfigurationBuilder(this)
				.withBuildConfigClass(BuildConfig.class)
				.withReportFormat(StringFormat.JSON);

		builder.getPluginConfigurationBuilder(HttpSenderConfigurationBuilder.class)
				.withUri(ACRA_URI)
				.withBasicAuthLogin(ACRA_AUTH_LOGIN)
				.withBasicAuthPassword(ACRA_AUTH_PASSWORD)
				.withHttpMethod(HttpSender.Method.POST)
				.setEnabled(true);
		builder.getPluginConfigurationBuilder(ToastConfigurationBuilder.class)
				.withText("crash report sent to flowpilot maintainers")
				.setEnabled(false);

		ACRA.init((Application) base.getApplicationContext(), builder);
	}

	private Boolean checkVersionMisMatch() {
		// Check version mismatch between android app and github repo project. Without Termux
		// (ParamsFiles) nobody writes "Version": not a mismatch.
		String version = params.getString("Version");
		if (version != null && !version.equals(ai.flow.app.BuildConfig.FLOWPILOT_VERSION)) {
			Toast.makeText(appContext, "WARNING: App version mismatch detected. Make sure you are using compatible versions of apk and github repo.", Toast.LENGTH_LONG).show();
			return true;
		}
		return false;
	}

	@Override
	public void exit() {
	}

	@Override
	public void onBackPressed() {
		return;
	}
}

