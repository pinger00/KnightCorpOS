package ai.flow.app;

import ai.flow.common.ParamsInterface;
import ai.flow.common.StartupTrace;
import ai.flow.common.Path;
import ai.flow.hardware.HardwareManager;
import ai.flow.launcher.Launcher;
import ai.flow.modeld.ModelExecutor;
import ai.flow.sensor.SensorInterface;
import com.badlogic.gdx.Game;
import com.badlogic.gdx.Gdx;
import com.badlogic.gdx.graphics.Texture;
import com.badlogic.gdx.graphics.g2d.BitmapFont;
import com.badlogic.gdx.graphics.g2d.TextureAtlas;
import com.badlogic.gdx.graphics.g2d.freetype.FreeTypeFontGenerator;
import com.badlogic.gdx.graphics.glutils.ShapeRenderer;
import com.badlogic.gdx.scenes.scene2d.ui.Skin;
import com.badlogic.gdx.scenes.scene2d.ui.TextButton;
import org.nd4j.linalg.factory.Nd4j;
import org.opencv.core.Core;

import java.util.Map;


public class FlowUI extends Game {
    final String API_ENDPOINT = "https://staging-api.flowdrive.ai";
    final String AUTH_ENDPOINT = API_ENDPOINT + "/auth";
    public ShapeRenderer shapeRenderer;
    public BitmapFont font;
    /** Text drawn over the camera image: bold, bigger, with a half-transparent black edge. */
    public BitmapFont fontBorde;
    public Skin skin;
    public int pid;
    public Launcher launcher;
    public Map<String, SensorInterface> sensors;
    public ModelExecutor modelExecutor;
    // reuse common screens
    public SettingsScreen settingsScreen;
    public OnRoadScreen onRoadScreen;
    public ParamsInterface params = ParamsInterface.getInstance();
    private volatile boolean closing;
    public volatile boolean isOnRoad = false;
    static final boolean STANDALONE = ai.flow.common.ParamsInterface.standalone();
    private long thermalReadAt = 0; private boolean thermalPausedCached = false;

    boolean thermalPaused() {
        long now = System.currentTimeMillis();
        if (now - thermalReadAt < 1000) return thermalPausedCached;
        thermalReadAt = now;
        try {
            String s = new String(java.nio.file.Files.readAllBytes(java.nio.file.Paths.get("/sdcard/Download/prexpilot/viajes/thermal-state.json")));
            thermalPausedCached = s.contains("\"paused\":true");
        } catch (Exception e) { thermalPausedCached = false; }
        return thermalPausedCached;
    }
    public boolean prevIsOnRoad = false;
    public Thread updateOnroadThread;
    public HardwareManager hardwareManager;

    public FlowUI(Launcher launcher, HardwareManager hardwareManager, int pid) {
        this.pid = pid;
        this.launcher = launcher;
        this.modelExecutor = launcher.modeld;
        this.sensors = launcher.sensors;
        this.hardwareManager = hardwareManager;

        long nativeStart = StartupTrace.begin("ui.native_libraries");
        System.loadLibrary(Core.NATIVE_LIBRARY_NAME);
        Nd4j.zeros(1); // init nd4j (any better ways?)

        StartupTrace.end("ui.native_libraries", nativeStart);
        long paramsStart = StartupTrace.begin("ui.delete_boot_flag");
        params.deleteKey("F3");
        StartupTrace.end("ui.delete_boot_flag", paramsStart);

        updateOnroadThread = new Thread(new Runnable() {
            @Override
            public void run() {
                // Each ZMQ client is owned and released by its calling thread.
                ParamsInterface onroadParams = ParamsInterface.getInstance();
                try {
                while (!closing && !Thread.currentThread().isInterrupted()){
                    // Without Termux nobody publishes IsOnroad: the app is on the road unless the thermal guard
                    // paused it (its state file, written every 5 s by TrialThermalGuard).
                    isOnRoad = STANDALONE ? !thermalPaused() : onroadParams.existsAndCompare("IsOnroad", true);
                    if (closing) return;
                    try {
                        Thread.sleep(50);
                    } catch (InterruptedException e) {
                        Thread.currentThread().interrupt();
                        return;
                    }
                    if (prevIsOnRoad != isOnRoad) {
                        if (!isOnRoad) {
                            modelExecutor.stop();
                            sensors.get("roadCamera").record(false);
                        } else {
                            modelExecutor.start();
                            sensors.get("roadCamera").record(true);
                        }
                    }
                    prevIsOnRoad = isOnRoad;
                }
                } finally { onroadParams.dispose(); }
            }
        });
    }

    public static void loadFont(String fontPath, String fontName, int size, Skin skin){
        FreeTypeFontGenerator fontGen = new FreeTypeFontGenerator(Gdx.files.absolute(Path.internal(fontPath)));
        FreeTypeFontGenerator.FreeTypeFontParameter parameter = new FreeTypeFontGenerator.FreeTypeFontParameter();
        parameter.genMipMaps = true;
        parameter.magFilter = Texture.TextureFilter.MipMapLinearLinear;
        parameter.minFilter = Texture.TextureFilter.Linear;
        parameter.size = size;
        BitmapFont font = fontGen.generateFont(parameter);
        fontGen.dispose();
        skin.add(fontName, font);
    }

    /** Bold font with a half-transparent black border, readable over any part of the road image. */
    public static BitmapFont borderFont(int size, float border) {
        FreeTypeFontGenerator fontGen = new FreeTypeFontGenerator(Gdx.files.absolute(Path.internal("selfdrive/assets/fonts/opensans_bold.ttf")));
        FreeTypeFontGenerator.FreeTypeFontParameter parameter = new FreeTypeFontGenerator.FreeTypeFontParameter();
        parameter.size = size;
        parameter.borderWidth = border;
        parameter.borderColor = new com.badlogic.gdx.graphics.Color(0f, 0f, 0f, 0.6f);
        parameter.magFilter = Texture.TextureFilter.Linear;
        parameter.minFilter = Texture.TextureFilter.Linear;
        parameter.characters = FreeTypeFontGenerator.DEFAULT_CHARS + "\u2713";
        BitmapFont font = fontGen.generateFont(parameter);
        fontGen.dispose();
        return font;
    }

    public void loadInternalFonts(Skin skin){
        loadFont("selfdrive/assets/fonts/Inter-Regular.ttf", "default-font-16", 16, skin);
        loadFont("selfdrive/assets/fonts/Inter-Regular.ttf", "default-font-20", 20, skin);
        loadFont("selfdrive/assets/fonts/Inter-Regular.ttf", "default-font-30", 30, skin);
        loadFont("selfdrive/assets/fonts/Inter-Regular.ttf", "default-font", 36, skin);
        loadFont("selfdrive/assets/fonts/Inter-Regular.ttf", "default-font-64", 64, skin);
        loadFont("selfdrive/assets/fonts/opensans_bold.ttf", "default-font-bold", 20, skin);
        loadFont("selfdrive/assets/fonts/opensans_bold.ttf", "default-font-bold-med", 45, skin);
        loadFont("selfdrive/assets/fonts/opensans_bold.ttf", "default-font-bold-large", 100, skin);
    }

    public static TextButton getPaddedButton(String text, Skin skin, String styleName, int padding){
        TextButton button = new TextButton(ai.flow.common.Idioma.t(text), skin, styleName);
        button.getLabelCell().pad(padding);
        return button;
    }

    public static TextButton getPaddedButton(String text, Skin skin, int padding){
        TextButton button = new TextButton(ai.flow.common.Idioma.t(text), skin);
        button.getLabelCell().pad(padding);
        return button;
    }

    @Override
    public void create() {
        params.putInt("FlowpilotPID", pid);

        updateOnroadThread.start();

        if (Gdx.gl != null) { // else headless mode
            shapeRenderer = new ShapeRenderer();
            font = new BitmapFont();
            font.setColor(0f, 1f, 0f, 1f);
            font.getData().setScale(2);
            skin = new Skin(new TextureAtlas(Gdx.files.absolute(Path.internal("selfdrive/assets/skins/uiskin.atlas"))));
            for (Texture texture: skin.getAtlas().getTextures())
                texture.setFilter(Texture.TextureFilter.Linear, Texture.TextureFilter.Linear);
            long fontsStart = StartupTrace.begin("ui.fonts");
            loadInternalFonts(skin);
            fontBorde = borderFont(44, 3f);
            skin.add("font-borde", borderFont(52, 3f));
            skin.add("font-borde-large", borderFont(110, 5f));
            StartupTrace.end("ui.fonts", fontsStart);
            skin.load(Gdx.files.absolute(Path.internal("selfdrive/assets/skins/uiskin.json")));

            long screensStart = StartupTrace.begin("ui.screens");
            settingsScreen = new SettingsScreen(this);
            onRoadScreen = new OnRoadScreen(this);

            StartupTrace.end("ui.screens", screensStart);
            long setupStart = StartupTrace.begin("ui.setup");
            setScreen(new SetUpScreen(this));
            StartupTrace.end("ui.setup", setupStart);
        }
        else{
            launcher.startSensorD();
            launcher.startAllD();
        }
    }

    @Override
    public void dispose() {
        closing = true;
        updateOnroadThread.interrupt();
        try {
            if (Gdx.gl != null) { // Graphics cleanup needs a GL context; model/sensor cleanup does not.
                shapeRenderer.dispose();
                font.dispose();
            }
        } finally {
            try { launcher.dispose(); }
            finally { params.dispose(); }
        }
    }
}
