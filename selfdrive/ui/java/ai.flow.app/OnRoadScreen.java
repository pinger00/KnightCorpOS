package ai.flow.app;

import ai.flow.app.helpers.GifDecoder;
import ai.flow.app.helpers.Utils;
import ai.flow.common.ParamsInterface;
import ai.flow.common.Path;
import ai.flow.common.transformations.Camera;
import ai.flow.definitions.CarDefinitions.CarControl.HUDControl.AudibleAlert;
import ai.flow.definitions.Definitions;
import ai.flow.modeld.CommonModelF2;
import ai.flow.modeld.ParsedOutputs;
import ai.flow.modeld.Preprocess;
import ai.flow.modeld.messages.MsgModelDataV2;
import com.badlogic.gdx.Gdx;
import com.badlogic.gdx.InputMultiplexer;
import com.badlogic.gdx.ScreenAdapter;
import com.badlogic.gdx.graphics.*;
import com.badlogic.gdx.graphics.g2d.Animation;
import com.badlogic.gdx.graphics.g2d.SpriteBatch;
import com.badlogic.gdx.graphics.g2d.TextureRegion;
import com.badlogic.gdx.graphics.glutils.ShapeRenderer;
import com.badlogic.gdx.scenes.scene2d.InputEvent;
import com.badlogic.gdx.scenes.scene2d.Stage;
import com.badlogic.gdx.scenes.scene2d.ui.*;
import com.badlogic.gdx.scenes.scene2d.utils.ClickListener;
import com.badlogic.gdx.utils.Align;
import com.badlogic.gdx.utils.viewport.FillViewport;
import com.badlogic.gdx.utils.viewport.FitViewport;
import com.badlogic.gdx.utils.viewport.ScreenViewport;
import com.badlogic.gdx.utils.viewport.StretchViewport;
import messaging.ZMQSubHandler;
import org.capnproto.PrimitiveList;
import org.nd4j.linalg.api.memory.MemoryWorkspace;
import org.nd4j.linalg.api.memory.conf.WorkspaceConfiguration;
import org.nd4j.linalg.api.memory.enums.AllocationPolicy;
import org.nd4j.linalg.api.memory.enums.LearningPolicy;
import org.nd4j.linalg.api.ndarray.INDArray;
import org.nd4j.linalg.factory.Nd4j;

import java.nio.ByteBuffer;
import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.time.format.FormatStyle;
import java.util.Arrays;
import java.util.HashMap;
import java.util.Locale;
import java.util.Map;

import static ai.flow.app.helpers.Utils.getImageButton;
import static ai.flow.app.helpers.Utils.loadTextureMipMap;
import static ai.flow.sensor.messages.MsgFrameBuffer.updateImageBuffer;


public class OnRoadScreen extends ScreenAdapter {
    // avoid GC triggers.
    final WorkspaceConfiguration wsConfig = WorkspaceConfiguration.builder()
            .policyAllocation(AllocationPolicy.STRICT)
            .policyLearning(LearningPolicy.FIRST_LOOP)
            .build();
    FlowUI appContext;
    ParamsInterface params = ParamsInterface.getInstance();
    // For camera frame receiving
    Pixmap pixelMap;
    Texture texture;
    //batch
    SpriteBatch batch;
    // ui
    Stage stageFill, stageUI, stageAlert, stageSettings;
    OrthographicCamera cameraModel, cameraAlertBox;
    Image texImage;
    int defaultDrawLength = 30;
    int drawResolution = 1;
    float fadeStrength = 0.03f;
    float minZ = 0.2f;
    float minLeadProb = 0.5f;
    float leadDrawScale = 6f;
    float borderWidth = 30;
    float expandedBorderWidth = 600;
    int defaultImageWidth = Camera.frameSize[0];
    int defaultImageHeight = Camera.frameSize[1];
    // draw array buffers
    float[][] path = new float[2][CommonModelF2.TRAJECTORY_SIZE*2], lane0 = new float[2][CommonModelF2.TRAJECTORY_SIZE*2], lane1 = new float[2][CommonModelF2.TRAJECTORY_SIZE*2], lane2 = new float[2][CommonModelF2.TRAJECTORY_SIZE*2], lane3 = new float[2][CommonModelF2.TRAJECTORY_SIZE*2];
    float[][] edge0 = new float[2][CommonModelF2.TRAJECTORY_SIZE*2], edge1 = new float[2][CommonModelF2.TRAJECTORY_SIZE*2];
    float[] lead1s = new float[6], lead2s = new float[6], lead3s = new float[6];
    final UiProjection uiProjection = new UiProjection();
    final float[] uiIntrinsics = new float[9];
    INDArray augmentRot = Nd4j.zeros(1, 3);
    INDArray augmentTrans = Nd4j.zeros(1, 3);
    int[] colorPath = {0, 162, 255};
    int[] colorLanes = {220, 220, 220};
    int[] colorEdges = {255, 0, 0};
    int[] colorLead = {196, 196, 196};
    int[] colorBorder;
    float[] colorSettingsBar = {46f/255, 46f/255, 46f/255};
    // comm params
    boolean modelAlive, controlsAlive;
    private long lastModelUpdateNanos;
    ZMQSubHandler sh;
    Definitions.ControlsState.Reader controlState;
    String modelTopic = "modelV2";
    String cameraTopic = "roadCameraState";
    String cameraBufferTopic = "roadCameraBuffer";
    String calibrationTopic = "liveCalibration";
    String carStateTopic = "carState";
    String controlsStateTopic = "controlsState";
    String deviceStateTopic = "deviceState";

    Label velocityLabel, velocityUnitLabel, alertText1, alertText2, maxCruiseSpeedLabel, dateLabel, vesrionLabel;
    Label dashcamBadge, sombraBadge;
    boolean dashcamNoticeHidden = false;
    private long uiFrameStartedNs = 0, uiLimitCheckedNs = 0;
    private int uiFpsLimit = 0;
    private long uiProfileStartNs = 0, uiProfileCount = 0;
    private final long[] uiProfileNs = new long[4];

    private void paceObservationUi() {
        long now = System.nanoTime();
        if (now - uiLimitCheckedNs >= 1_000_000_000L) {
            uiLimitCheckedNs = now;
            uiFpsLimit = 0;
            try (java.io.BufferedReader reader = new java.io.BufferedReader(new java.io.FileReader(
                    "/sdcard/Download/prexpilot/ui-fps-limit.txt"))) {
                String value = reader.readLine();
                if ("10".equals(value)) uiFpsLimit = 10;
                else if ("20".equals(value)) uiFpsLimit = 20;
            } catch (java.io.IOException ignored) { }
        }
        int effectiveLimit = appContext.launcher.modeld.isThermalPaused() ? 2 : uiFpsLimit;
        if ((appContext.isOnRoad || appContext.launcher.modeld.isThermalPaused()) && effectiveLimit > 0 && uiFrameStartedNs != 0) {
            long remaining = 1_000_000_000L / effectiveLimit - (now - uiFrameStartedNs);
            if (remaining > 0) {
                try {
                    Thread.sleep(remaining / 1_000_000L, (int)(remaining % 1_000_000L));
                } catch (InterruptedException interrupted) {
                    Thread.currentThread().interrupt();
                }
            }
        }
        uiFrameStartedNs = System.nanoTime();
    }
    Table velocityTable, maxCruiseTable, alertTable, infoTable, offRoadTable, rootTable, offRoadRootTable;
    final boolean practiceMode = new java.io.File("/sdcard/flowpilot/video.mp4").isFile();
    boolean observationMode = false, noControls = false;
    long lastControlsNanos = System.nanoTime(), lastResubscribeNanos = 0, lastCarStateNanos = 0, lastUiReportNanos = 0;
    int calPercShown = -1, calStatusShown = -1;
    final ai.flow.common.FrameRing.Viewer frameViews = new ai.flow.common.FrameRing.Viewer();
    float calYawDeg = Float.NaN, levelDeg = Float.NaN;   // Mounting aids
    final com.badlogic.gdx.graphics.g2d.GlyphLayout aimLayout = new com.badlogic.gdx.graphics.g2d.GlyphLayout();
    GhostPhoto ghost;
    /** Calibration measured on this drive (5 blocks), valid and with evidence from the last 10 minutes. */
    static boolean calibratedThisDrive() {
        long age = ai.flow.modeld.JavaCalibrator.evidenceAgeMs(System.nanoTime());
        return ai.flow.modeld.JavaCalibrator.shownStatus == 1 && ai.flow.modeld.JavaCalibrator.dSessionBlocks >= 5 && age >= 0 && age <= 600_000;
    }
    final ai.flow.common.MountTurnGuide turnGuide = new ai.flow.common.MountTurnGuide(new java.io.File("/sdcard/Download/prexpilot/giro-manual.txt"));

    /** Say which way and how far to turn the phone, not only "out of range" (limits: JavaCalibrator.YAW_LIMITS, ±6°; pitch
     * -5.2 / +8.5 deg). Sign: negative yaw = camera aimed right; negative pitch = aimed up (openpilot rot_from_euler, car
     * forward lands at y = sin(yaw), z = -sin(pitch) in the device frame). The aim is 5.4 deg: turned much further left the
     * phone can touch the mirror and a black spot shows in the image, so turn as little as needed with ~0.5 deg of margin;
     * past the limit the estimate saturates (sanityClip), so the real turn may be bigger and the text says "al menos". */
    /** Draws over the camera image with the bordered font, pushed left when it would run off the right edge. */
    /** Text in screen pixels over the whole screen. The stages' viewports (FitViewport, letterboxed and shifted with the
     * side menu) leave glViewport on a sub-rectangle, and the batch's own matrix keeps the size of the screen at creation:
     * without this, with the menu hidden the notices come out squashed and cut at the right edge. */
    final com.badlogic.gdx.math.Matrix4 screenMatrix = new com.badlogic.gdx.math.Matrix4();
    void beginScreenBatch() {
        int w = Gdx.graphics.getBackBufferWidth(), h = Gdx.graphics.getBackBufferHeight();
        Gdx.gl.glViewport(0, 0, w, h);
        screenMatrix.setToOrtho2D(0, 0, Gdx.graphics.getWidth(), Gdx.graphics.getHeight());
        batch.setProjectionMatrix(screenMatrix);
        batch.begin();
    }

    void drawFit(String text, float x, float y) {
        text = ai.flow.common.Idioma.t(text);
        // With the side menu open the view shifts right and these lines would fall off the edge; the menu itself
        // shows CAN and CALIB then.
        if (infoTable != null && infoTable.isVisible()) return;
        aimLayout.setText(appContext.fontBorde, text);
        float fx = Math.max(30, Math.min(x, Gdx.graphics.getWidth() - aimLayout.width - 30));
        appContext.fontBorde.draw(batch, text, fx, y);
    }

    static String aimText(int status, float yawDeg, float pitchDeg) {
        // Say what to do with the hands, in millimetres at the phone's ends (degrees help nobody): 158 mm long (P30
        // Pro, landscape) for a turn, 73 mm high for a tilt. Seen from the seat with the screen towards the driver:
        // aiming further left = right end towards the windscreen; aiming lower = top edge towards the driver.
        float a = Math.abs(yawDeg);
        String end = yawDeg < 0 ? "derecho" : "izquierdo";
        if (status == 2) {
            if (!Float.isFinite(yawDeg)) return "Calibracion no valida: aun sin medida de la orientacion";
            if (a > 5.9f)   // 1.36: limit ±6° (JavaCalibrator.YAW_LIMITS)
                return "Calibracion no valida: el movil mira demasiado hacia la " + (yawDeg < 0 ? "derecha" : "izquierda")
                        + "\nEn parado, empuja el lado " + end + " del movil " + mm(a - 5.4f, 158f) + " hacia el cristal";
            if (Float.isFinite(pitchDeg))
                return "Calibracion no valida: el movil mira demasiado hacia " + (pitchDeg < 0 ? "arriba" : "abajo")
                        + "\nEn parado, inclina la parte de arriba " + mm(Math.abs(pitchDeg) - 2f, 73f)
                        + (pitchDeg < 0 ? " hacia ti" : " hacia el cristal");
            return "Calibracion no valida: revisa el soporte en parado";
        }
        if (a > 5.5f)
            return "Bien colocado, pero justo en el limite: si puedes, empuja el lado " + end + " " + mm(a - 5.4f, 158f) + " hacia el cristal";
        return "Orientacion dentro del rango: no ajustes el soporte";
    }

    /** Millimetres one end moves for a turn of deg degrees on a side of lengthMm, rounded to half a millimetre, 1 mm minimum. */
    static String mm(float deg, float lengthMm) {
        float v = Math.max(1f, Math.round(2f * lengthMm * (float) Math.tan(Math.toRadians(Math.max(0f, deg)))) / 2f);
        return (v == Math.rint(v) ? String.valueOf((int) v) : String.format("%.1f", v)) + " mm";
    }

    long calibratedAtNanos = 0;
    Stack statusLabelTemp, statusLabelCan, statusLabelOnline, statusLabelSombra, maxCruise;
    String shownCanMenu, shownCalMenu, shownSombraMenu;
    static final float[] colorSombraOn = {50/255f, 168/255f, 52/255f};
    boolean ghostShown;
    ScrollPane notificationScrollPane;
    ImageButton settingsButton;
    ParsedOutputs parsed = new ParsedOutputs();
    int canErrCount = 0;
    int canErrCountPrev = 0;
    int canMisses = 0;
    float uiWidth = 1280;
    float uiHeight = 640;
    int notificationWidth = 950;
    float settingsBarWidth;
    INDArray K = Camera.fcam_intrinsics.dup();
    boolean cameraMatrixUpdated = false;
    boolean isMetric;
    boolean laneLess;
    ByteBuffer imgBuffer;
    NV12Renderer nv12Renderer;
    Definitions.FrameBuffer.Reader msgframeBuffer;
    Definitions.FrameData.Reader msgframeData;
    Animation<TextureRegion> animationNight, animationNoon, animationSunset;
    Map<String, String> offroadNotifications = new HashMap<String, String>() {{
        put("Offroad_TemperatureTooHigh", "Device temperature too high. System won't start.");
        put("Offroad_ConnectivityNeeded", "Connect to internet to check for updates. PrexPilot won't automatically start until it connects to internet to check for updates.");
        put("Offroad_InvalidTime", "Invalid date and time settings, system won't start until date time are set correctly.");
    }};
    double elapsed;

    public enum UIStatus {
        STATUS_DISENGAGED,
        STATUS_OVERRIDE,
        STATUS_ENGAGED,
        STATUS_WARNING,
        STATUS_ALERT,
    }
    UIStatus status= UIStatus.STATUS_DISENGAGED;
    Map<UIStatus, int[]> statusColors  = new HashMap<UIStatus, int[]>() {{
        put(UIStatus.STATUS_DISENGAGED, new int[] {23, 51, 73});
        put(UIStatus.STATUS_OVERRIDE, new int[] {145, 155, 149});
        put(UIStatus.STATUS_ENGAGED, new int[] {43, 143, 40});
        put(UIStatus.STATUS_WARNING, new int[] {222, 15, 15});
        put(UIStatus.STATUS_ALERT, new int[] {222, 15, 15});
    }};
    AudibleAlert[] repeatingAlerts = {AudibleAlert.PROMPT_DISTRACTED, AudibleAlert.PROMPT_REPEAT,
            AudibleAlert.WARNING_IMMEDIATE, AudibleAlert.WARNING_SOFT};
    AudibleAlert currentAudibleAlert;

    public static class StatusColors{
        public static final float[] colorStatusGood = {255/255f, 255/255f, 255/255f};
        public static final float[] colorStatusCritical = {201/255f, 34/255f, 49/255f};
        public static final float[] colorStatusWarn = {218/255f, 202/255f, 37/255f};
    }

    public void updateAugmentVectors(Definitions.LiveCalibrationData.Reader liveCalib){
        PrimitiveList.Float.Reader rpy = liveCalib.getRpyCalib();
        for (int i=0; i<3; i++)
            augmentRot.put(0, i, rpy.get(i));
    }

    public Stack getStatusLabel(String text){
        Image borderTexture = new Image(new Texture(Gdx.files.absolute(Path.internal("selfdrive/assets/icons/rounded-border.png"))));
        Image statusTexture = new Image(loadTextureMipMap("selfdrive/assets/icons/status_label.png"));
        Label textLabel = new Label(ai.flow.common.Idioma.t(text), appContext.skin, "default-font-bold", "white");
        textLabel.setAlignment(Align.center);
        return new Stack(borderTexture, statusTexture, textLabel);
    }

    public void addNotification(String text){
        Image backgroundTexture = new Image(Utils.createRoundedRectangle(notificationWidth, 50, 2, new Color(224/255f, 18/255f, 18/255f, 0.7f)));
        // green 50, 168, 52
        Label textLabel = new Label(text, appContext.skin, "default-font-20", "white");
        textLabel.setAlignment(Align.left);
        textLabel.setWrap(true);
        Container container = new Container(textLabel);
        container.left().pad(10).width(900);
        offRoadTable.add(new Stack(backgroundTexture, container)).padLeft(10).padRight(10).padTop(10);
        offRoadTable.row();
    }

    public void updateOffroadNotifications(){
        clearNotifications();
        for (String notification : offroadNotifications.keySet()){
            if (params.exists(notification)){
                addNotification(offroadNotifications.get(notification));
            }
        }
    }

    public void clearNotifications(){
        offRoadTable.clear();
    }

    public void updateStatusLabel(Stack statusLabel, float[] color){
        statusLabel.getChild(1).setColor(color[0], color[1], color[2], 0.8f);
    }

    public void updateDeviceState(){
        Definitions.DeviceState.Reader deviceState = sh.recv(deviceStateTopic).getDeviceState();
        Definitions.DeviceState.ThermalStatus thermalStatus = deviceState.getThermalStatus();
        if (thermalStatus == Definitions.DeviceState.ThermalStatus.GREEN)
            updateStatusLabel(statusLabelTemp, "TEMP\nGOOD", StatusColors.colorStatusGood);
        else if (thermalStatus == Definitions.DeviceState.ThermalStatus.YELLOW)
            updateStatusLabel(statusLabelTemp, "TEMP\nHIGH", StatusColors.colorStatusWarn);
        else if (thermalStatus == Definitions.DeviceState.ThermalStatus.RED)
            updateStatusLabel(statusLabelTemp, "TEMP\nCRITICAL", StatusColors.colorStatusCritical);
        else if (thermalStatus == Definitions.DeviceState.ThermalStatus.DANGER)
            updateStatusLabel(statusLabelTemp, "TEMP\nDANGER", StatusColors.colorStatusCritical);
    }

    public void updateStatusLabel(Stack statusLabel, String text, float[] color){
        statusLabel.getChild(1).setColor(color[0], color[1], color[2], 0.8f);
        Label label = (Label)statusLabel.getChild(2);
        label.setText(ai.flow.common.Idioma.t(text));
    }

    public Stack getMaxVelocityLabel(){
        Image bg = new Image(new Texture(Gdx.files.absolute(Path.internal("selfdrive/assets/icons/max_cruise.png"))));
        bg.setColor(0.5f, 0.5f, 0.5f, 0.8f);
        Table table = new Table();
        Label maxLabel = new Label("MAX", appContext.skin, "default-font", "white");
        maxLabel.setColor(0.8f, 0.8f, 0.8f, 1f);
        maxCruiseSpeedLabel = new Label("N/A", appContext.skin, "default-font-bold-med", "white");
        maxLabel.setAlignment(Align.top);
        maxCruiseSpeedLabel.setAlignment(Align.bottom);
        table.add(maxLabel).padTop(2);
        table.row();
        table.add(maxCruiseSpeedLabel).padBottom(2);
        return new Stack(bg, table);
    }

    @SuppressWarnings("NewApi")
    public OnRoadScreen(FlowUI appContext) {
        this.appContext = appContext;

        batch = new SpriteBatch();
        pixelMap = new Pixmap(defaultImageWidth, defaultImageHeight, Pixmap.Format.RGB888);
        pixelMap.setBlending(Pixmap.Blending.None);
        texture = new Texture(pixelMap);
        ghost = new GhostPhoto();
        // La app va siempre en horizontal, pero si arranca con el teléfono aún en vertical Gdx da 1080x2340 y la barra
        // salía el doble de ancha (banco del P30). Se usa el lado corto / el largo, gire como gire.
        settingsBarWidth = uiWidth / 3f * Math.min(Gdx.graphics.getHeight(), Gdx.graphics.getWidth())
                / Math.max(Gdx.graphics.getHeight(), Gdx.graphics.getWidth());

        rootTable = new Table();
        rootTable.setFillParent(true);
        rootTable.align(Align.left);

        infoTable = new Table();
        Utils.setTableColor(infoTable, colorSettingsBar[0], colorSettingsBar[1], colorSettingsBar[2], 1);

        rootTable.add(infoTable).expandY();

        velocityTable = new Table();
        velocityTable.setFillParent(true);
        velocityTable.align(Align.top);
        velocityTable.padTop(20);

        maxCruiseTable = new Table();
        maxCruiseTable.setFillParent(true);
        maxCruiseTable.align(Align.topLeft);
        maxCruiseTable.padTop(20);

        alertTable = new Table();
        alertTable.setFillParent(true);
        alertTable.align(Align.bottom);
        alertTable.padBottom(100);

        offRoadRootTable = new Table();
        offRoadRootTable.setFillParent(true);
        offRoadRootTable.align(Align.left);

        offRoadTable = new Table();
        offRoadTable.setBackground(Utils.createRoundedRectangle(notificationWidth, 550, 10, new Color(0.18f, 0.18f, 0.18f, 0.7f)));

        notificationScrollPane = new ScrollPane(offRoadTable);
        notificationScrollPane.setSmoothScrolling(true);
        offRoadTable.align(Align.top);

        DateTimeFormatter f = DateTimeFormatter.ofLocalizedDate(FormatStyle.FULL).withLocale(Locale.US);
        dateLabel = new Label(LocalDateTime.now().format(f),  appContext.skin, "default-font-30", "white");

        String version = "PrexPilot " + System.getProperty("prexpilot.version", "");
        vesrionLabel = new Label(version,  appContext.skin, "default-font-30", "white");
        offRoadRootTable.add(dateLabel).align(Align.topLeft).padTop(15);
        offRoadRootTable.add(vesrionLabel).padTop(15).align(Align.topRight);
        offRoadRootTable.row();
        offRoadRootTable.add(notificationScrollPane).colspan(2).align(Align.left).padTop(10);

        rootTable.add(offRoadRootTable).padLeft(20);

        cameraModel = new OrthographicCamera(defaultImageWidth, defaultImageHeight);
        cameraModel.setToOrtho(true, defaultImageWidth, defaultImageHeight);
        cameraModel.update();

        stageSettings = new Stage(new StretchViewport(uiWidth, uiHeight));

        cameraAlertBox = new OrthographicCamera(uiWidth, uiHeight);
        cameraAlertBox.setToOrtho(false, uiWidth, uiHeight);
        cameraAlertBox.translate(-settingsBarWidth, 0, 0);
        cameraAlertBox.update();

        // used to maintain aspect ratio of stream
        stageFill = new Stage(new FillViewport(defaultImageWidth, defaultImageHeight));
        // used to draw UI components with respect to screen dimensions.
        stageUI = new Stage(new FitViewport(uiWidth, uiHeight));
        // used to draw alert messages.
        stageAlert = new Stage(new ScreenViewport());

        velocityLabel = new Label("", appContext.skin, "font-borde-large", "white");
        velocityUnitLabel = new Label("", appContext.skin, "font-borde", "white");
        isMetric = params.existsAndCompare("IsMetric", true);

        if (params.exists("EndToEndToggle"))
            laneLess = params.getBool("EndToEndToggle");
        else
            laneLess = false;

        alertText1 = new Label(ai.flow.common.Idioma.t("PrexPilot no disponible"), appContext.skin, "default-font-bold-med", "white");
        alertText2 = new Label(ai.flow.common.Idioma.t("Esperando a que arranque el control"), appContext.skin, "default-font", "white");

        texImage = new Image(texture);

        maxCruise = getMaxVelocityLabel();
        maxCruiseTable.add(maxCruise).align(Align.left).padLeft(30);

        velocityTable.add(velocityLabel).align(Align.top);
        velocityTable.row();
        velocityTable.add(velocityUnitLabel).fillY().align(Align.top);

        alertTable.add(alertText1);
        alertTable.row();
        alertTable.add(alertText2).pad(15);

        settingsButton = getImageButton("selfdrive/assets/icons/button_settings.png");
        settingsButton.addListener(new ClickListener() {
            @Override
            public void clicked(InputEvent event, float x, float y) {
                appContext.setScreen(appContext.settingsScreen);
            }
        });
        settingsButton.setColor(1, 1, 1, 0.6f);
        infoTable.add(settingsButton).align(Align.top).height(uiHeight/9f).width(settingsBarWidth).padTop(50);
        infoTable.row();
        statusLabelTemp = getStatusLabel("TEMP\nGOOD");
        updateStatusLabel(statusLabelTemp, StatusColors.colorStatusGood);
        infoTable.add(statusLabelTemp).align(Align.top).height(uiHeight/8f).width(settingsBarWidth*0.8f).padTop(60);
        infoTable.row();
        statusLabelCan = getStatusLabel("CAN\nOFFLINE");
        updateStatusLabel(statusLabelCan, StatusColors.colorStatusCritical);
        infoTable.add(statusLabelCan).align(Align.top).height(uiHeight/8f).width(settingsBarWidth*0.8f).padTop(20);
        infoTable.row();
        statusLabelOnline = getStatusLabel("CALIB\n--");   // was flowpilot's FLICKS (its cloud), never updated in PrexPilot
        updateStatusLabel(statusLabelOnline, StatusColors.colorStatusWarn);
        infoTable.add(statusLabelOnline).align(Align.top).height(uiHeight/8f).width(settingsBarWidth*0.8f).padTop(20);
        infoTable.row();
        // Toca para activar o quitar la sombra de NAP (modelo siempre despierto + registro para comparar con NAP).
        // Se recuerda al reabrir la app.
        statusLabelSombra = getStatusLabel("SOMBRA\nOFF");
        updateStatusLabel(statusLabelSombra, StatusColors.colorStatusGood);
        statusLabelSombra.setTouchable(com.badlogic.gdx.scenes.scene2d.Touchable.enabled);
        statusLabelSombra.addListener(new ClickListener() {
            @Override public void clicked(InputEvent event, float x, float y) {
                ai.flow.common.nap.NapLoop.setShadow(!ai.flow.common.nap.NapLoop.shadow());
            }
        });
        // 1.56: el interruptor de la sombra está en Ajustes > Opciones; aquí solo el aviso «SOMBRA» mientras graba.
        Image logoTexture = new Image(loadTextureMipMap("selfdrive/assets/icons/circle-white.png"));
        logoTexture.setColor(1, 1, 1, 0.85f);
        infoTable.add(logoTexture).align(Align.top).size(110).padTop(35).padBottom(40);

        stageFill.addActor(texImage);
        stageUI.addActor(velocityTable);
        stageUI.addActor(maxCruiseTable);
        stageUI.addActor(alertTable);
        dashcamBadge = new Label(ai.flow.common.Idioma.t("SIN CAN"), appContext.skin, "default-font", "white");
        dashcamBadge.setFontScale(0.5f);
        dashcamBadge.setTouchable(com.badlogic.gdx.scenes.scene2d.Touchable.enabled);
        dashcamBadge.setVisible(false);
        dashcamBadge.addListener(new ClickListener() {
            @Override public void clicked(InputEvent event, float x, float y) {
                dashcamNoticeHidden = true;
                dashcamBadge.setVisible(false);
            }
        });
        Table dashcamNotice = new Table();
        dashcamNotice.setFillParent(true);
        dashcamNotice.top().right().padTop(24).padRight(30);
        dashcamNotice.add(dashcamBadge).pad(12);
        sombraBadge = new Label(ai.flow.common.Idioma.t("SOMBRA · grabando"), appContext.skin, "default-font", "white");
        sombraBadge.setFontScale(0.9f);
        sombraBadge.setColor(colorSombraOn[0], colorSombraOn[1], colorSombraOn[2], 1f);
        sombraBadge.setVisible(false);
        dashcamNotice.row();
        dashcamNotice.add(sombraBadge).pad(12).right();
        stageUI.addActor(dashcamNotice);
        stageSettings.addActor(rootTable);

        velocityTable.moveBy(settingsBarWidth/2f, 0); // TODO is this really correct ?
        alertTable.moveBy(settingsBarWidth/2f, 0);
        maxCruiseTable.moveBy(settingsBarWidth, 0);

        texImage.addListener(new ClickListener() {
            @Override
            public void clicked(InputEvent event, float x, float y) {
                if (!appContext.isOnRoad)
                    return;
                infoTable.setVisible(!infoTable.isVisible());
                if (infoTable.isVisible()) {
                    cameraAlertBox.translate(-settingsBarWidth, 0, 0);
                    velocityTable.moveBy(settingsBarWidth/2f, 0);
                    alertTable.moveBy(settingsBarWidth/2f, 0);
                    maxCruiseTable.moveBy(settingsBarWidth, 0);
                }
                else {
                    cameraAlertBox.translate(settingsBarWidth, 0, 0);
                    velocityTable.moveBy(-settingsBarWidth/2f, 0);
                    alertTable.moveBy(-settingsBarWidth/2f, 0);
                    maxCruiseTable.moveBy(-settingsBarWidth, 0);
                }
                cameraAlertBox.update();
            }
        });

        animationNoon = GifDecoder.loadGIFAnimation(Animation.PlayMode.LOOP, Gdx.files.absolute(Path.internal("selfdrive/assets/gifs/noon.gif")).read());
        animationSunset = GifDecoder.loadGIFAnimation(Animation.PlayMode.LOOP, Gdx.files.absolute(Path.internal("selfdrive/assets/gifs/sunset.gif")).read());
        animationNight = GifDecoder.loadGIFAnimation(Animation.PlayMode.LOOP, Gdx.files.absolute(Path.internal("selfdrive/assets/gifs/night.gif")).read());

        sh = new ZMQSubHandler(true);
        sh.createSubscribers(Arrays.asList(cameraTopic, cameraBufferTopic, deviceStateTopic, calibrationTopic, carStateTopic, controlsStateTopic, modelTopic));
    }

    public Animation<TextureRegion> getCurrentAnimation(){
        @SuppressWarnings("NewApi") int hour = LocalDateTime.now().getHour();
        if (hour >= 20 || hour < 7)
            return  animationNight;
        else if (hour < 19)
            return animationNoon;
        else
            return animationSunset;
    }

    public void setDefaultAlert(){
        alertText1.setText(ai.flow.common.Idioma.t("PrexPilot no disponible"));
        alertText2.setText(ai.flow.common.Idioma.t("Esperando a que arranque el control"));
    }

    @Override
    public void show() {
        InputMultiplexer inputMultiplexer = new InputMultiplexer();
        inputMultiplexer.addProcessor(stageSettings);
        inputMultiplexer.addProcessor(stageUI);
        inputMultiplexer.addProcessor(stageFill);
        Gdx.input.setInputProcessor(inputMultiplexer);
    }

    // TODO: move to common
    public boolean isIntrinsicsValid(Definitions.FrameData.Reader frameData){
        // PS: find better ways to check validity.
        if (!frameData.hasIntrinsics())
            return false;
        PrimitiveList.Float.Reader intrinsics = frameData.getIntrinsics();
        return intrinsics.get(0)!=0 & intrinsics.get(2)!=0 & intrinsics.get(4)!=0 & intrinsics.get(5)!=0 & intrinsics.get(8)!=0;
    }

    public void updateCameraMatrix(Definitions.FrameData.Reader frameData){
        if (!isIntrinsicsValid(frameData)) {
            System.out.println("got invalid intrinsics from camera manager");
            return;
        }
        PrimitiveList.Float.Reader intrinsics = frameData.getIntrinsics();
        for (int i=0; i<3; i++){
            for (int j=0; j<3; j++){
                K.put(i, j, intrinsics.get(i*3 + j));
            }
        }
        cameraMatrixUpdated = true;
    }

    public void updateCamera() {
        msgframeBuffer = sh.recv(cameraBufferTopic).getRoadCameraBuffer();
        msgframeData = sh.recv(cameraTopic).getRoadCameraState();
        long frameAddr = msgframeBuffer.getImageAddress();   // shared frame (FrameRing), no copy
        java.nio.ByteBuffer shared = frameAddr != 0 ? frameViews.get(frameAddr, msgframeBuffer.getStride() * msgframeBuffer.getYHeight() * 3 / 2) : null;
        imgBuffer = shared != null ? shared : updateImageBuffer(msgframeBuffer, imgBuffer);

        updateCameraMatrix(msgframeData);
    }

    private static final boolean BENCH_NO_CAMERA_VIEW = new java.io.File("/sdcard/flowpilot/banco-sin-vista").isFile();

    public void renderImage(boolean rgb, boolean newFrame) {
        if (BENCH_NO_CAMERA_VIEW) return;
        if(newFrame)ai.flow.common.DebugSignals.previewFrame();
        if (!rgb) {
            if (nv12Renderer==null)
                nv12Renderer = new NV12Renderer(Camera.frameSize[0], Camera.frameSize[1]);
            nv12Renderer.render(imgBuffer, newFrame);
        }
        else if (newFrame) {
            pixelMap.setPixels(imgBuffer);
            texture.draw(pixelMap, 0, 0);
        }
    }

    public void updateCarState() {
        Definitions.Event.Reader event = sh.recv(carStateTopic);
        float vel = event.getCarState().getVEgo();
        vel = isMetric ? vel * 3.6f : vel * 2.237f;
        velocityLabel.setText(Integer.toString((int)vel));
        lastCarStateNanos = System.nanoTime();
    }

    public void updateControls() {
        controlState = sh.recv(controlsStateTopic).getControlsState();
        canErrCount = controlState.getCanErrorCounter();

        if (canErrCount != canErrCountPrev) {
            canMisses++;
            if (canMisses > 20)
                updateStatusLabel(statusLabelCan, "CAN\nOFFLINE", StatusColors.colorStatusCritical);
        }
        else{
            updateStatusLabel(statusLabelCan, "CAN\nONLINE", StatusColors.colorStatusGood);
            canMisses = 0;
        }
        canErrCountPrev = canErrCount;
    }

    private ai.flow.modeld.PublishedPlanLedger.Ticket displayedPlanTicket;
    private ai.flow.modeld.PolicyDisplayBridge.Projection policyProjection;
    private final ai.flow.modeld.PolicyDisplayPath immediatePath=new ai.flow.modeld.PolicyDisplayPath();
    private final java.util.ArrayList<float[]> immediatePosition=new java.util.ArrayList<>(
            java.util.Arrays.asList(new float[33],new float[33],new float[33]));
    private final float[][] immediateStrip=new float[2][66];
    private final UiProjection immediateProjection=new UiProjection();
    private final ai.flow.modeld.PolicyDisplayAudit displayAudit=new ai.flow.modeld.PolicyDisplayAudit();

    public void updateModelOutputs(){
        Definitions.Event.Reader event = sh.recv(modelTopic);
        displayedPlanTicket = null; // Do not retain a valid ticket if parsing/projection fails.
        policyProjection = null; // Invalid model plans may still carry fresh, identified vision geometry.
        ai.flow.modeld.PolicyDisplayBridge.Projection receivedProjection =
                appContext.launcher.modeld instanceof ai.flow.modeld.ModelExecutorF2
                ? ((ai.flow.modeld.ModelExecutorF2)appContext.launcher.modeld).bindPolicyProjection(
                    event.getModelV2().getFrameId(),event.getLogMonoTime()) : null;
        ai.flow.modeld.PublishedPlanLedger.Ticket receivedPlanTicket = appContext.launcher.modeld instanceof ai.flow.modeld.ModelExecutorF2
                ? ((ai.flow.modeld.ModelExecutorF2) appContext.launcher.modeld).bindPublishedPlan(
                        event.getModelV2().getFrameId(), event.getLogMonoTime(), event.getValid()) : null;
        MsgModelDataV2.fillParsed(parsed, event.getModelV2(), !laneLess);

        // Project only display geometry in Java-owned reusable buffers. Model outputs are unchanged.
        for(int row=0;row<3;row++)for(int col=0;col<3;col++)uiIntrinsics[row*3+col]=K.getFloat(row,col);
        uiProjection.update(uiIntrinsics,-augmentRot.getFloat(0,1),-augmentRot.getFloat(0,2),-augmentRot.getFloat(0,0));
        for (int i=0;i<CommonModelF2.TRAJECTORY_SIZE;i++) {
            parsed.position.get(0)[i]=Math.max(parsed.position.get(0)[i],minZ);
            parsed.roadEdges.get(0).get(0)[i]=Math.max(parsed.roadEdges.get(0).get(0)[i],minZ);
            parsed.roadEdges.get(1).get(0)[i]=Math.max(parsed.roadEdges.get(1).get(0)[i],minZ);
        }
        UiProjection.strip(uiProjection.path,parsed.position,.9f,path);
        UiProjection.strip(uiProjection.road,parsed.laneLines.get(0),.07f,lane0);
        UiProjection.strip(uiProjection.road,parsed.laneLines.get(1),.05f,lane1);
        UiProjection.strip(uiProjection.road,parsed.laneLines.get(2),.05f,lane2);
        UiProjection.strip(uiProjection.road,parsed.laneLines.get(3),.07f,lane3);
        UiProjection.strip(uiProjection.road,parsed.roadEdges.get(0),.1f,edge0);
        UiProjection.strip(uiProjection.road,parsed.roadEdges.get(1),.1f,edge1);
        UiProjection.lead(uiProjection.road,parsed.leads.get(0).x[0],parsed.leads.get(0).y[0],leadDrawScale,lead1s);
        UiProjection.lead(uiProjection.road,parsed.leads.get(1).x[0],parsed.leads.get(1).y[0],leadDrawScale,lead2s);
        UiProjection.lead(uiProjection.road,parsed.leads.get(2).x[0],parsed.leads.get(2).y[0],leadDrawScale,lead3s);
        displayedPlanTicket = receivedPlanTicket;
        // Copy the matrix belonging to this exact received vision packet. A new
        // policy is permitted only in its same camera context; lanes/pose remain
        // bound to their original modelV2 publication and are never retagged.
        if(receivedProjection!=null)immediateProjection.update(uiIntrinsics,
                -receivedProjection.pitch,-receivedProjection.yaw,-receivedProjection.roll);
        policyProjection = receivedProjection;
        immediatePath.invalidateProjection();
    }

    public void drawAlert(Definitions.ControlsState.Reader controlState) {
        Definitions.ControlsState.AlertStatus alertStatus = null;
        Definitions.ControlsState.FlowpilotState state = null;
        if (controlState != null) {
            alertText1.setText(controlState.getAlertText1().toString());
            alertText2.setText(controlState.getAlertText2().toString());
            alertStatus = controlState.getAlertStatus();
            state = controlState.getState();
            float maxVel = controlState.getVCruise();
            // controlsState publishes vCruise in km/h; 255 means no cruise setting.
            if (!Float.isFinite(maxVel) || maxVel <= 0 || maxVel >= 255) {
                maxCruiseSpeedLabel.setText("N/A");
            } else {
                maxVel = isMetric ? maxVel : maxVel * 0.621371f;
                maxCruiseSpeedLabel.setText(Integer.toString(Math.round(maxVel)));
            }
        }

        if (alertStatus==null || controlState==null) {
            status = UIStatus.STATUS_DISENGAGED;
        }
        else if (alertStatus == Definitions.ControlsState.AlertStatus.USER_PROMPT){
            status = UIStatus.STATUS_WARNING;
        }
        else if (alertStatus == Definitions.ControlsState.AlertStatus.CRITICAL){
            status = UIStatus.STATUS_ALERT;
        }
        else if (state == Definitions.ControlsState.FlowpilotState.PRE_ENABLED || state == Definitions.ControlsState.FlowpilotState.OVERRIDING){
            status = UIStatus.STATUS_OVERRIDE;
        }
        else{
            status = controlState.getEnabled() ? UIStatus.STATUS_ENGAGED : UIStatus.STATUS_DISENGAGED;
        }

        boolean compactDashcam = controlState != null
                && alertStatus == Definitions.ControlsState.AlertStatus.NORMAL
                && "Dashcam Mode".equals(controlState.getAlertText1().toString())
                && "Car Unrecognized".equals(controlState.getAlertText2().toString());
        boolean compactStartupNoCar = controlState != null
                && ai.flow.common.ObservationAlertPolicy.compactStartupNoCar(
                    controlState.getAlertType().toString(),controlState.getAlertText1().toString(),
                    controlState.getAlertText2().toString(),controlState.getEnabled(),
                    alertStatus == Definitions.ControlsState.AlertStatus.USER_PROMPT,
                    state == Definitions.ControlsState.FlowpilotState.DISABLED);
        dashcamBadge.setText(ai.flow.common.Idioma.t(compactStartupNoCar ? "SIN COCHE" : "SIN CAN"));
        dashcamBadge.setTouchable(compactStartupNoCar ? com.badlogic.gdx.scenes.scene2d.Touchable.disabled : com.badlogic.gdx.scenes.scene2d.Touchable.enabled);
        dashcamBadge.setVisible(!practiceMode && (compactStartupNoCar || (compactDashcam && !dashcamNoticeHidden)));
        if (compactStartupNoCar) status = UIStatus.STATUS_DISENGAGED;
        if (compactDashcam || compactStartupNoCar) {
            alertText1.setText("");
            alertText2.setText("");
        }
        // Punto 4: avisos de NAP en la app (manos, calor, soltar). Mandan sobre todo lo demás.
        String[] napAlert = ai.flow.common.nap.NapLoop.alert();
        if (napAlert != null) {
            alertText1.setText(ai.flow.common.Idioma.t(napAlert[0]));
            alertText2.setText(ai.flow.common.Idioma.t(napAlert[1]));
            status = UIStatus.STATUS_WARNING;
        }
        // PrexPilot: camera covered or dirty, unless the controls already show something.
        String[] blockage = ai.flow.common.CameraBlockage.message();
        if (blockage != null && alertText1.getText().length() == 0) {
            alertText1.setText(ai.flow.common.Idioma.t(blockage[0]));
            alertText2.setText(ai.flow.common.Idioma.t(blockage[1]));
            status = UIStatus.STATUS_WARNING;
        }
        stageAlert.getViewport().apply();
        Gdx.gl.glEnable(GL20.GL_BLEND);
        Gdx.gl.glBlendFunc(GL20.GL_SRC_ALPHA, GL20.GL_ONE_MINUS_SRC_ALPHA);
        float borderShift = 0;
        if (infoTable.isVisible())
            borderShift = settingsBarWidth;
        appContext.shapeRenderer.setProjectionMatrix(cameraAlertBox.combined);
        appContext.shapeRenderer.begin(ShapeRenderer.ShapeType.Filled);
        colorBorder = statusColors.get(status);
        appContext.shapeRenderer.setColor(colorBorder[0] / 255f, colorBorder[1] / 255f, colorBorder[2] / 255f, 0.9f);

        // PrexPilot observation mode: without a panda the car is never recognised and that banner would
        // cover the planned path for the whole trip. Hide it (a small corner note says why); other alerts,
        // such as calibration, still show.
        observationMode = compactDashcam || compactStartupNoCar;
        noControls = controlState == null;   // Termux side (r.sh) not running: same, a corner note is enough
        if (noControls || ((practiceMode || observationMode)
                && alertStatus == Definitions.ControlsState.AlertStatus.NORMAL)) {
            // Informational overlays may be hidden; warnings and critical alerts stay visible.
            alertText1.setText("");
            alertText2.setText("");
        }
        // PrexPilot: no permanent status frame; it was also shifted from the wrong side and cut a
        // vertical line through the picture. Only a warning or a critical alert draws a frame, around
        // the picture area (right of the side panel).
        if (status == UIStatus.STATUS_WARNING || status == UIStatus.STATUS_ALERT) {
            float x0 = borderShift, x1 = uiWidth;
            boolean noText = alertText1.getText().toString().equals("") && alertText2.getText().toString().equals("");
            appContext.shapeRenderer.rectLine(x0, 0, x1, 0, noText ? borderWidth : expandedBorderWidth);
            appContext.shapeRenderer.rectLine(x1, 0, x1, uiHeight, borderWidth);
            appContext.shapeRenderer.rectLine(x1, uiHeight, x0, uiHeight, borderWidth);
            appContext.shapeRenderer.rectLine(x0, uiHeight, x0, 0, borderWidth);
        }
        appContext.shapeRenderer.end();
        Gdx.gl.glDisable(GL20.GL_BLEND);
    }


    static float edgeAlpha(float std) {
        return Float.isFinite(std) ? Math.max(0f, Math.min(0.9f, 1f - std)) : 0f;
    }

    public void drawStrip(float[][] strip, int[] color, float alpha, int drawLength, int res, int startOffset) {
        for (int i = startOffset; i < drawLength; i += res) {
            appContext.shapeRenderer.setColor(color[0] / 255f, color[1] / 255f, color[2] / 255f, alpha);
            appContext.shapeRenderer.triangle(strip[0][2*(i)+0], strip[0][2*(i)+1],
                    strip[1][2*(i)+0], strip[1][2*(i)+1],
                    strip[0][2*(i + res)+0], strip[0][2*(i + res)+1]);
            appContext.shapeRenderer.triangle(strip[0][2*(i + res)+0], strip[0][2*(i + res)+1],
                    strip[1][2*(i)+0], strip[1][2*(i)+1],
                    strip[1][2*(i + res)+0], strip[1][2*(i + res)+1]);
            alpha -= fadeStrength;
        }
    }

    public void drawLeadTriangle(float[] leadTriangle, int[] color, float alpha){
        appContext.shapeRenderer.setColor(color[0] / 255f, color[1] / 255f, color[2] / 255f, alpha);
        appContext.shapeRenderer.triangle(leadTriangle[0], leadTriangle[1],
                leadTriangle[2], leadTriangle[3],
                leadTriangle[4], leadTriangle[5]);
    }

    public void drawModelOutputs() {
        appContext.shapeRenderer.begin(ShapeRenderer.ShapeType.Filled);
        appContext.shapeRenderer.setProjectionMatrix(cameraModel.combined);
        Gdx.gl.glEnable(Gdx.gl.GL_BLEND);
        Gdx.gl.glBlendFunc(Gdx.gl.GL_SRC_ALPHA, Gdx.gl.GL_ONE_MINUS_SRC_ALPHA);
        ai.flow.modeld.ModelExecutorF2 localModel=appContext.launcher.modeld instanceof ai.flow.modeld.ModelExecutorF2
                ? (ai.flow.modeld.ModelExecutorF2)appContext.launcher.modeld : null;
        boolean pathSubmitted=false;
        long pathCheckedNs=0;
        boolean displayAuditOn=localModel!=null && localModel.auditsPolicyUi();
        boolean immediate=localModel!=null && localModel.usesImmediatePolicyUi();
        if(immediate) {
            ai.flow.modeld.PolicyDisplayBridge bridge=localModel.policyDisplayBridge();
            long uiBudgetNs=localModel.policyDisplayBudgetNs();
            int update=immediatePath.refresh(bridge,policyProjection,System.nanoTime(),uiBudgetNs);
            if(update==ai.flow.modeld.PolicyDisplayPath.CHANGED) {
                immediatePath.copyPosition(immediatePosition,minZ);
                UiProjection.strip(immediateProjection.path,immediatePosition,.9f,immediateStrip);
            }
            // Recheck after copying/projection, immediately before drawing.
            pathCheckedNs=System.nanoTime();
            if(immediatePath.usable(bridge,policyProjection,pathCheckedNs,uiBudgetNs)) {
                drawStrip(immediateStrip,colorPath,0.7f,defaultDrawLength,drawResolution,0);
                pathSubmitted=true;
            }
        } else {
            if(displayAuditOn)pathCheckedNs=System.nanoTime();
            if(localModel==null || localModel.hasPublishedPlan(displayedPlanTicket)) {
                drawStrip(path, colorPath, 0.7f, defaultDrawLength, drawResolution, 0);
                pathSubmitted=true;
            }
        }
        if(displayAuditOn) {
            long returnedNs=System.nanoTime();
            String record=displayAudit.sample(immediate,pathSubmitted,pathCheckedNs,returnedNs,
                    policyProjection,immediate?immediatePath.ticket():null,immediate?null:displayedPlanTicket,
                    localModel.latestPolicySnapshot());
            if(record!=null)System.out.println("PREXDISPLAY "+record);
        }
        if (!laneLess) {
            drawStrip(lane0, colorLanes, parsed.laneLineProbs[0], defaultDrawLength, drawResolution, 2);
            drawStrip(lane1, colorLanes, parsed.laneLineProbs[1], defaultDrawLength, drawResolution, 2);
            drawStrip(lane2, colorLanes, parsed.laneLineProbs[2], defaultDrawLength, drawResolution, 2);
            drawStrip(lane3, colorLanes, parsed.laneLineProbs[3], defaultDrawLength, drawResolution, 2);
            // Road edges fade with their uncertainty, as openpilot's UI does (alpha = 1 - std): in roundabouts
            // the model is unsure and the edges jumped around at full strength.
            drawStrip(edge0, colorEdges, edgeAlpha(parsed.roadEdgeStds[0]), defaultDrawLength, drawResolution, 2);
            drawStrip(edge1, colorEdges, edgeAlpha(parsed.roadEdgeStds[1]), defaultDrawLength, drawResolution, 2);
        }

        if (parsed.leads.get(0).prob > minLeadProb)
            drawLeadTriangle(lead1s, colorLead, parsed.leads.get(0).prob);
        appContext.shapeRenderer.end();

        Gdx.gl.glDisable(Gdx.gl.GL_BLEND);
    }

    public void setUnits(){
        if (!controlsAlive)
            velocityUnitLabel.setText("");
        else if (isMetric)
            velocityUnitLabel.setText("Km/h");
        else
            velocityUnitLabel.setText("mi/h");
    }

    @Override
    public void resize(int width, int height) {
        stageUI.getViewport().update(width, height);
        stageFill.getViewport().update(width, height);
        stageAlert.getViewport().update(width, height);
        stageSettings.getViewport().update(width, height);
    }

    @Override
    public void render(float delta) {
        paceObservationUi();
        final long renderStartedNs = System.nanoTime();
        Gdx.gl.glClearColor(0f, 0f, 0f, 1);
        Gdx.gl.glClear(GL20.GL_COLOR_BUFFER_BIT | GL20.GL_DEPTH_BUFFER_BIT | (Gdx.graphics.getBufferFormat().coverageSampling?GL20.GL_COVERAGE_BUFFER_BIT_NV:0));
        elapsed += Gdx.graphics.getDeltaTime();

        if (appContext.isOnRoad) {
            offRoadRootTable.setVisible(false);

            stageFill.getViewport().apply();
            stageFill.act(delta);
            stageFill.draw();

            boolean newFrame = false;
            if (sh.updated(cameraTopic)) {
                updateCamera();
                newFrame = true;
            }

            long imageStartedNs = System.nanoTime();
            if (msgframeBuffer != null)
                renderImage(msgframeBuffer.getEncoding() == Definitions.FrameBuffer.Encoding.RGB, newFrame);
            // 1.30: reference photo of the last good mount (GhostPhoto), parked before driving.
            float vGhost = ai.flow.common.CarSpeed.mps();
            if (msgframeBuffer != null && newFrame && msgframeBuffer.getEncoding() != Definitions.FrameBuffer.Encoding.RGB && !BENCH_NO_CAMERA_VIEW)
                ghost.update(vGhost, calibratedThisDrive(), imgBuffer, msgframeBuffer.getStride(), Camera.frameSize[0], msgframeBuffer.getYHeight());
            ghostShown = ghost.visible(vGhost);
            if (ghostShown) { stageFill.getViewport().apply(); ghost.draw(batch); }
            uiProfileNs[0] += System.nanoTime() - imageStartedNs;

            long overlayStartedNs = System.nanoTime();
            // Colocando el móvil con NAP dormido no se dibuja el plan (parecía SOMBRA, KC).
            boolean placingAsleep = ai.flow.common.DebugSignals.placing && ai.flow.common.DebugSignals.napAsleep;
            if (modelAlive && !placingAsleep && !appContext.launcher.modeld.isThermalPaused()
                    && System.nanoTime() - lastModelUpdateNanos < 2000000000L)
                drawModelOutputs();
            else if(appContext.launcher.modeld instanceof ai.flow.modeld.ModelExecutorF2) {
                ai.flow.modeld.ModelExecutorF2 m=(ai.flow.modeld.ModelExecutorF2)appContext.launcher.modeld;
                if(m.auditsPolicyUi()) {
                    long now=System.nanoTime();
                    String record=displayAudit.sample(m.usesImmediatePolicyUi(),false,now,now,
                            policyProjection,null,null,m.latestPolicySnapshot());
                    if(record!=null)System.out.println("PREXDISPLAY "+record);
                }
            }
            uiProfileNs[1] += System.nanoTime() - overlayStartedNs;

            setUnits();

            if (sh.updated(carStateTopic))
                updateCarState();
            // The phone's own GPS speed, always: the simulated car can keep a stale speed after a GPS
            // glitch and vanishes during thermal pauses. "--" without a recent fix.
            velocityLabel.setText(ai.flow.common.PhoneSpeed.text(isMetric));
            // 1.19: whether the CAN recorder is getting frames, under the speed («CAN ok» / «CAN --»), only when it is on.
            // 1.36: the reason, not only «--» (and «apagado» instead of nothing when the recorder is off).
            String can = ai.flow.common.Idioma.t(ai.flow.common.CanStatus.shortText());
            velocityUnitLabel.setText((isMetric ? "Km/h" : "mi/h") + "  CAN " + can);
            // The side menu shows the same, readable at a glance. controlsd's error counter is no use for it: it
            // does not run without control.
            String canMenu = "CAN\n" + can.toUpperCase(java.util.Locale.ROOT);
            if (canMenu != null && !canMenu.equals(shownCanMenu)) {
                updateStatusLabel(statusLabelCan, canMenu, canMenu.endsWith("OK") ? StatusColors.colorStatusGood : StatusColors.colorStatusCritical);
                shownCanMenu = canMenu;
            }
            String calMenu = calStatusShown == 1 ? "CALIB\nOK" : calStatusShown == 2 ? "CALIB\nNO VALIDA"
                    : calPercShown >= 0 ? "CALIB\n" + calPercShown + " %" : "CALIB\n--";
            if (!calMenu.equals(shownCalMenu)) {
                updateStatusLabel(statusLabelOnline, calMenu, calStatusShown == 1 ? StatusColors.colorStatusGood
                        : calStatusShown == 2 ? StatusColors.colorStatusCritical : StatusColors.colorStatusWarn);
                shownCalMenu = calMenu;
            }

            boolean sombraWant = ai.flow.common.nap.NapLoop.shadow(), sombraNow = ai.flow.common.nap.NapLoop.shadowActive();
            String sombraMenu = sombraWant == sombraNow ? (sombraNow ? "SOMBRA\nON" : "SOMBRA\nOFF") : "SOMBRA\nESPERA";
            String cruceroTxt = ai.flow.common.nap.NapLoop.cruceroTexto();
            String sombraTxt = ai.flow.common.ModeloElegido.SCARAB ? "SCARAB" + (sombraNow ? " · grabando" : "") : sombraNow ? "SOMBRA · grabando" : "";
            sombraBadge.setText(ai.flow.common.Idioma.t(cruceroTxt == null ? sombraTxt : sombraTxt.isEmpty() ? cruceroTxt : sombraTxt + "\n" + cruceroTxt));
            sombraBadge.setVisible(cruceroTxt != null || !sombraTxt.isEmpty());
            if (!sombraMenu.equals(shownSombraMenu)) {
                updateStatusLabel(statusLabelSombra, sombraMenu, sombraNow ? colorSombraOn : sombraWant != sombraNow ? StatusColors.colorStatusWarn : StatusColors.colorStatusGood);
                shownSombraMenu = sombraMenu;
            }
            drawAlert(controlState);

            stageUI.getViewport().apply();
            stageUI.draw();

            beginScreenBatch();
            // PrexPilot: real model rate (what matters, target 20) plus the mean work time per cycle.
            if (appContext.launcher.modeld.isThermalPaused()) {
                appContext.fontBorde.setColor(Color.YELLOW);
                drawFit(ai.flow.common.PauseStatusText.message(ai.flow.common.DebugSignals.heatPaused, ai.flow.common.DebugSignals.parkedPaused, ai.flow.common.DebugSignals.napAsleep), 600, 800);
            }
            if (BENCH_NO_CAMERA_VIEW) {
                appContext.fontBorde.setColor(Color.YELLOW);
                drawFit("BANCO: imagen de camara oculta", 80, Gdx.graphics.getHeight() - 120);
            }
            float fps = appContext.launcher.modeld.getFps();
            if (appContext.launcher.modeld.isThermalPaused())
                appContext.fontBorde.setColor(Color.YELLOW);
            else if (fps > 0 && fps < 15)
                appContext.fontBorde.setColor(1, 0, 0, 1);
            else if (fps > 0 && fps < 18.5f)
                appContext.fontBorde.setColor(1, 0.8f, 0, 1);
            else
                appContext.fontBorde.setColor(0, 1, 0, 1);
            drawFit(appContext.launcher.modeld.isThermalPaused() ? "Modelo en pausa" : String.format("%.1f fps | %d ms", fps, appContext.launcher.modeld.getIterationRate()),
                    Gdx.graphics.getWidth() - 420,
                    Gdx.graphics.getHeight() - 200);
            // PrexPilot: calibration progress, so the driver knows when the lines can be trusted. The app's
            // own calibrator wins over Termux's liveCalibration once it has started.
            if (ai.flow.modeld.JavaCalibrator.shownPct >= 0) {
                int st = ai.flow.modeld.JavaCalibrator.shownStatus;
                if (st == 1 && calStatusShown != 1) calibratedAtNanos = System.nanoTime();
                calPercShown = ai.flow.modeld.JavaCalibrator.shownPct; calStatusShown = st;
                calYawDeg = ai.flow.modeld.JavaCalibrator.shownYawDeg;
                double[] jr = ai.flow.modeld.JavaCalibrator.shownRpy;
                if (jr != null) for (int i = 0; i < 3; i++) augmentRot.put(0, i, jr[i]);
            }
            String calText = null;
            long calEvidenceAge = ai.flow.modeld.JavaCalibrator.evidenceAgeMs(System.nanoTime());
            if (calStatusShown == 1) {
                if (calEvidenceAge < 0) calText = "Calibracion guardada: pendiente de verificar";
                else if (calEvidenceAge > 10_000) calText = "Calibracion: sin mediciones recientes";
                else if (System.nanoTime() - calibratedAtNanos < 10_000_000_000L) calText = "Calibrado \u2713";
            } else if (calStatusShown == 2) {
                // «revisa el soporte» did not help. Say which way and how far, on this one line.
                calText = aimText(2, calYawDeg, ai.flow.modeld.JavaCalibrator.shownPitchDeg);
            } else if (calPercShown >= 0) {
                calText = "Calibrando " + calPercShown + " % \u00b7 conduce recto a mas de 25 km/h";
            }
            // 1.29: live turn counter while parked (MountTurnGuide), and no repeated request while driving after a turn.
            float vNow = ai.flow.common.CarSpeed.mps();
            String guideText = turnGuide.update(Float.isFinite(vNow) && vNow <= 1f, calYawDeg, calStatusShown,
                    ai.flow.modeld.JavaCalibrator.dSessionBlocks, ai.flow.common.PhoneImu.yawLeftDeg());
            if (guideText != null) calText = guideText;
            else if (turnGuide.pending() && calStatusShown >= 1)
                calText = "Soporte ajustado: lo estoy midiendo, conduce recto unos minutos";
            if (calText != null) {
                appContext.fontBorde.setColor(guideText != null ? (turnGuide.done ? Color.GREEN : Color.YELLOW)
                        : calStatusShown == 1 && calEvidenceAge >= 0 && calEvidenceAge <= 10_000 ? Color.GREEN : Color.YELLOW);
                drawFit(calText, Gdx.graphics.getWidth(), Gdx.graphics.getHeight() - 530);
            }
            // PrexPilot: mounting aids. Level from the accelerometer, only when stopped: in landscape the phone's y axis lies across
            // the car, so cornering would read as tilt. Left-right aim from the calibration estimate (openpilot rpyCalib: negative
            // yaw = camera aimed right, checked with JavaCalibrator), as soon as calibration has one block; openpilot rejects more
            // than about 4 degrees.
            String mountText = null;
            float v = ai.flow.common.CarSpeed.mps();
            if (Float.isFinite(v) && v <= 1f) {
                float ax = Gdx.input.getAccelerometerX(), ay = Gdx.input.getAccelerometerY();
                if (Gdx.input.getRotation() == 270) { ax = -ax; ay = -ay; }
                float roll = (float) Math.toDegrees(Math.atan2(ay, ax));   // > 0: left end (as seen from the seat) higher
                levelDeg = Float.isNaN(levelDeg) ? roll : levelDeg * 0.9f + roll * 0.1f;
                if (Math.abs(levelDeg) >= 1f)
                    mountText = String.format("Nivel: lado %s %.1f\u00b0 mas alto", levelDeg > 0 ? "izquierdo" : "derecho", Math.abs(levelDeg));
                else
                    mountText = "Nivel: recto \u2713";
            } else levelDeg = Float.NaN;
            if (guideText == null && !turnGuide.pending() && Float.isFinite(calYawDeg) && calStatusShown != 2 && (calPercShown > 0 || calStatusShown == 1)) {   // status 2: already in calText
                long evidenceAge = ai.flow.modeld.JavaCalibrator.evidenceAgeMs(System.nanoTime());
                String aim;
                if (evidenceAge < 0) aim = "Orientacion guardada: pendiente de verificar";
                else if (evidenceAge > 10_000) aim = "Orientacion: sin mediciones recientes";
                else if (calStatusShown == 1 || calStatusShown == 2)
                    aim = aimText(calStatusShown, calYawDeg, ai.flow.modeld.JavaCalibrator.shownPitchDeg);
                else aim = "Orientacion: midiendo, no muevas el soporte";
                // Own line below the level text, flush right (the turn instructions are long).
                appContext.fontBorde.setColor(aim.contains("dentro del rango") && !aim.contains("cerca del limite") ? Color.GREEN : Color.YELLOW);
                drawFit(aim, Gdx.graphics.getWidth(), Gdx.graphics.getHeight() - 590);
            }
            if (mountText != null) {
                appContext.fontBorde.setColor(mountText.contains("mas alto") ? Color.YELLOW : Color.GREEN);
                drawFit(mountText, Gdx.graphics.getWidth(), Gdx.graphics.getHeight() - 650);   // below the calibration (two lines when not valid)
            }
            if (ghostShown) {
                appContext.fontBorde.setColor(0.4f, 1f, 1f, 1f);
                drawFit("Azul: ultima posicion buena. Mueve el movil hasta que encaje",
                        Gdx.graphics.getWidth(), Gdx.graphics.getHeight() - 710);
            }
            if (ai.flow.common.DebugSignals.noCharge) {
                appContext.fontBorde.setColor(1, 0.3f, 0.3f, 1);
                drawFit("Movil sin carga: reconecta el cable al parar", Gdx.graphics.getWidth(), Gdx.graphics.getHeight() - 770);
            }
            if (ai.flow.common.DebugSignals.placing && ai.flow.common.DebugSignals.napAsleep) {
                appContext.fontBorde.setColor(1, 0.8f, 0, 1);
                drawFit("Colocando el movil \u00b7 NAP dormido (doble tiron para despertar)",
                        Gdx.graphics.getWidth(), Gdx.graphics.getHeight() - 470);
            } else if ((observationMode || noControls) && !practiceMode) {
                appContext.fontBorde.setColor(1, 0.8f, 0, 1);
                drawFit(noControls ? (appContext.launcher.modeld.isThermalPaused() ? ai.flow.common.PauseStatusText.message(ai.flow.common.DebugSignals.heatPaused, ai.flow.common.DebugSignals.parkedPaused, ai.flow.common.DebugSignals.napAsleep) : "Control arrancando...") : "Sin coche: solo observacion",
                        Gdx.graphics.getWidth(), Gdx.graphics.getHeight() - 470);
            }
            batch.end();
        }
        else{
            modelAlive = false;
            controlsAlive = false;
            setDefaultAlert();
            controlState = null;

            batch.begin();   // unchanged: off-road animation
            batch.setColor(1, 1, 1, 0.6f);
            batch.draw(getCurrentAnimation().getKeyFrame((float)elapsed), 0, 0, Gdx.graphics.getWidth(), Gdx.graphics.getHeight());
            batch.end();

            offRoadRootTable.setVisible(true);

            if (!infoTable.isVisible())
                infoTable.setVisible(true);

            // update offroad notifications
            if (Gdx.graphics.getFrameId()%10 == 0)
                updateOffroadNotifications();
        }

        stageSettings.getViewport().apply();
        stageSettings.act(delta);
        stageSettings.draw();
        if (!appContext.isOnRoad && appContext.launcher.modeld.isThermalPaused()) {
            beginScreenBatch();
            appContext.fontBorde.setColor(Color.YELLOW);
            appContext.fontBorde.draw(batch, ai.flow.common.Idioma.t(ai.flow.common.PauseStatusText.message(ai.flow.common.DebugSignals.heatPaused, ai.flow.common.DebugSignals.parkedPaused, ai.flow.common.DebugSignals.napAsleep)), 500, Gdx.graphics.getHeight() - 150);   // off road the menu is always open
            batch.end();
        }

        if (sh.updated(calibrationTopic)) {
            Definitions.LiveCalibrationData.Reader liveCalib = sh.recv(calibrationTopic).getLiveCalibration();
            if (ai.flow.modeld.JavaCalibrator.shownRpy == null) updateAugmentVectors(liveCalib);
            int pct = liveCalib.getCalPerc(), st = liveCalib.getCalStatus();
            if (liveCalib.getRpyCalib().size() == 3) calYawDeg = (float) Math.toDegrees(liveCalib.getRpyCalib().get(2));
            if (st == 1 && calStatusShown != 1) calibratedAtNanos = System.nanoTime();
            calPercShown = pct; calStatusShown = st;
        }

        if (sh.updated(modelTopic)) {
            long projectionStartedNs = System.nanoTime();
            updateModelOutputs();
            uiProfileNs[2] += System.nanoTime() - projectionStartedNs;
            modelAlive = true;
            lastModelUpdateNanos = System.nanoTime();
        }

        if (sh.updated(controlsStateTopic)) {
            updateControls();
            controlsAlive = true;
            lastControlsNanos = System.nanoTime();
        }
        if (System.nanoTime() - lastUiReportNanos > 10_000_000_000L) {
            lastUiReportNanos = System.nanoTime();
            System.out.println(String.format(java.util.Locale.ROOT, "PREXPILOT UI enlace: onroad=%b controlsState hace %.1f s, carState hace %.1f s, controlState=%s",
                    appContext.isOnRoad, (lastUiReportNanos - lastControlsNanos) / 1e9, (lastUiReportNanos - lastCarStateNanos) / 1e9,
                    controlState == null ? "null" : "ok"));
        }

        if (sh.updated(deviceStateTopic)) {
            updateDeviceState();
        }
        if (appContext.isOnRoad) {
            long doneNs = System.nanoTime();
            uiProfileNs[3] += doneNs - renderStartedNs;
            uiProfileCount++;
            if (uiProfileStartNs == 0) uiProfileStartNs = renderStartedNs;
            if (doneNs - uiProfileStartNs >= 5_000_000_000L) {
                System.out.println(String.format(java.util.Locale.ROOT,
                        "PREXPILOT UI: sin_vista=" + BENCH_NO_CAMERA_VIEW + " render_hz=%.2f image=%.2f overlay=%.2f projection=%.2f total=%.2f ms n=%d",
                        uiProfileCount * 1e9 / (doneNs - uiProfileStartNs),
                        uiProfileNs[0] / 1e6 / uiProfileCount, uiProfileNs[1] / 1e6 / uiProfileCount,
                        uiProfileNs[2] / 1e6 / uiProfileCount, uiProfileNs[3] / 1e6 / uiProfileCount, uiProfileCount));
                java.util.Arrays.fill(uiProfileNs, 0);
                uiProfileCount = 0;
                uiProfileStartNs = doneNs;
            }
        }
    }

    @Override
    public void hide() {
        Gdx.input.setInputProcessor(null);
    }

    @Override
    public void dispose() {
        Gdx.input.setInputProcessor(null);
        stageFill.dispose();
        stageUI.dispose();
        sh.releaseAll();
    }
}
