package ai.flow.app;

import ai.flow.common.Path;
import com.badlogic.gdx.Gdx;
import com.badlogic.gdx.ScreenAdapter;
import com.badlogic.gdx.graphics.GL20;
import com.badlogic.gdx.graphics.Pixmap;
import com.badlogic.gdx.graphics.Texture;
import com.badlogic.gdx.scenes.scene2d.Stage;
import com.badlogic.gdx.scenes.scene2d.ui.Image;
import com.badlogic.gdx.utils.viewport.FillViewport;
import org.opencv.core.Core;
import org.opencv.core.CvType;
import org.opencv.core.Mat;
import org.opencv.imgproc.Imgproc;
import org.opencv.videoio.VideoCapture;
import org.opencv.videoio.Videoio;

import java.nio.ByteBuffer;

public class IntroScreen extends ScreenAdapter {
    public Mat imgBGR888;
    public String videoName = "intro.avi";
    public VideoCapture capture;
    FlowUI appContext;
    ByteBuffer imgBuffer;
    Pixmap pixelMap;
    Texture texture;
    int vidWidth;
    int vidHeight;
    boolean ret;
    int count = 0;
    int frameCount;
    float alpha = 1.0f;
    Stage stage;
    private final com.badlogic.gdx.graphics.g2d.SpriteBatch waitBatch=new com.badlogic.gdx.graphics.g2d.SpriteBatch();
    Image texImage;
    private final boolean sinVideo;

    public IntroScreen(FlowUI appContext) {
        long introStart = ai.flow.common.StartupTrace.begin("ui.intro_open");
        this.appContext = appContext;
        System.loadLibrary(Core.NATIVE_LIBRARY_NAME);
        capture = new VideoCapture(Path.internal("selfdrive/assets/videos/" + videoName));
        frameCount = (int) capture.get(Videoio.CAP_PROP_FRAME_COUNT);
        vidWidth = (int) capture.get(Videoio.CAP_PROP_FRAME_WIDTH);
        vidHeight = (int) capture.get(Videoio.CAP_PROP_FRAME_HEIGHT);
        sinVideo = !capture.isOpened() || vidWidth <= 0 || vidHeight <= 0;
        if (sinVideo) { vidWidth = 1280; vidHeight = 720; }   // el vídeo es solo adorno: sin él se espera con un texto
        if (imgBuffer == null)
            imgBuffer = ByteBuffer.allocateDirect(vidWidth * vidHeight * 3);
        imgBGR888 = new Mat(vidHeight, vidWidth, CvType.CV_8UC3, imgBuffer);
        pixelMap = new Pixmap(vidWidth, vidHeight, Pixmap.Format.RGB888);
        pixelMap.setBlending(Pixmap.Blending.None);
        texture = new Texture(pixelMap);
        texImage = new Image(texture);

        stage = new Stage(new FillViewport(vidWidth, vidHeight));
        stage.addActor(texImage);
        ai.flow.common.StartupTrace.end("ui.intro_open", introStart);
    }

    @Override
    public void show() {
    }

    @Override
    public void render(float delta) {
        Gdx.gl.glClearColor(0, 0, 0, 1);
        Gdx.gl.glClear(GL20.GL_COLOR_BUFFER_BIT);

        if(appContext.modelExecutor.isThermalPaused()){
            // A warm startup can wait for the FIRST frame for minutes: do not decode/upload
            // the intro at full speed while the camera is intentionally paused.
            waitBatch.begin();appContext.font.setColor(com.badlogic.gdx.graphics.Color.YELLOW);
            appContext.font.draw(waitBatch,ai.flow.common.Idioma.t(ai.flow.common.PauseStatusText.message(ai.flow.common.DebugSignals.heatPaused, ai.flow.common.DebugSignals.parkedPaused, ai.flow.common.DebugSignals.napAsleep)),40,Gdx.graphics.getHeight()/2f);
            appContext.font.setColor(com.badlogic.gdx.graphics.Color.WHITE);
            appContext.font.draw(waitBatch,ai.flow.common.Idioma.t("Velocidad (GPS): "+ai.flow.common.PhoneSpeed.text(true)+" Km/h"),40,Gdx.graphics.getHeight()/2f-80);
            // 1.52: el botón SOMBRA también aquí (la app abre dormida en esta pantalla, sin el menú lateral).
            if (ai.flow.common.nap.NapLoop.ENABLED) {
                float by = Gdx.graphics.getHeight()/2f-200;
                boolean want = ai.flow.common.nap.NapLoop.shadow(), now = ai.flow.common.nap.NapLoop.shadowActive();
                appContext.font.setColor(now ? com.badlogic.gdx.graphics.Color.GREEN : want ? com.badlogic.gdx.graphics.Color.YELLOW : com.badlogic.gdx.graphics.Color.WHITE);
                appContext.font.draw(waitBatch,ai.flow.common.Idioma.t("[ SOMBRA: " + (want == now ? (now ? "ON" : "OFF") : "ESPERA") + " ]  toca para cambiar"),40,by);
                appContext.font.setColor(com.badlogic.gdx.graphics.Color.WHITE);
                if (Gdx.input.justTouched()) {
                    float ty = Gdx.graphics.getHeight() - Gdx.input.getY();
                    if (ty < by + 40 && ty > by - 90 && Gdx.input.getX() < Gdx.graphics.getWidth() * 0.6f)
                        ai.flow.common.nap.NapLoop.setShadow(!want);
                }
            }
            waitBatch.end();
            try{Thread.sleep(500);}catch(InterruptedException e){Thread.currentThread().interrupt();}
            return;
        }
        if (count == frameCount) {
            capture.set(Videoio.CAP_PROP_POS_FRAMES, 0);
            count = 0;
        }

        if (sinVideo) {
            if (appContext.modelExecutor.isInitialized()) {
                ai.flow.common.StartupTrace.mark("ui.onroad_enter");
                appContext.setScreen(appContext.onRoadScreen);
                return;
            }
            waitBatch.begin();
            appContext.font.setColor(com.badlogic.gdx.graphics.Color.WHITE);
            appContext.font.draw(waitBatch, ai.flow.common.Idioma.t("Cargando los modelos..."), 40, Gdx.graphics.getHeight()/2f);
            waitBatch.end();
            return;
        }

        ret = capture.read(imgBGR888);
        Imgproc.cvtColor(imgBGR888, imgBGR888, Imgproc.COLOR_BGR2RGB);

        pixelMap.setPixels(imgBuffer);
        texture.draw(pixelMap, 0, 0);

        texImage.setColor(1.0f, 1.0f, 1.0f, alpha);
        stage.act(Gdx.graphics.getDeltaTime());
        stage.draw();
        count++;

        if (appContext.modelExecutor.isInitialized())
            alpha -= 0.05;

        if (alpha < 0.0f) {
            ai.flow.common.StartupTrace.mark("ui.onroad_enter");
            appContext.setScreen(appContext.onRoadScreen);
        }
    }

    @Override
    public void hide() {
        Gdx.input.setInputProcessor(null);
        capture.release();
        texture.dispose();
        pixelMap.dispose();
        imgBGR888.release();
        stage.dispose();
        waitBatch.dispose();
    }
}
