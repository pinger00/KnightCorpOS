package ai.flow.app;

import com.badlogic.gdx.Gdx;
import com.badlogic.gdx.files.FileHandle;
import com.badlogic.gdx.graphics.Pixmap;
import com.badlogic.gdx.graphics.PixmapIO;
import com.badlogic.gdx.graphics.Texture;
import com.badlogic.gdx.graphics.g2d.SpriteBatch;
import com.badlogic.gdx.math.Matrix4;

import java.nio.ByteBuffer;

/** «Foto fantasma». When the car stops with a calibration measured on this drive and inside the range, the camera
 *  image is kept (grey, 320x180). Next time the app starts parked, before driving, it is laid half-transparent
 *  (cyan) over the live image: put the phone back so both match and the mount points where the calibration was
 *  good. Usually the last stop is home, so the background matches too; away from home only the fixed parts of the
 *  car (bonnet, wipers, pillars) help. Nothing leaves the phone. */
final class GhostPhoto {
    static final String FILE = "/sdcard/Download/prexpilot/foto-fantasma.png";
    static final int W = 320, H = 180;
    static final long STOPPED_BEFORE_CAPTURE_NS = 2_000_000_000L;

    private Texture texture;
    private boolean drovenThisRun, capturedThisStop;
    private long stoppedSinceNs;
    private final Matrix4 unit = new Matrix4().setToOrtho2D(0, 0, 1, 1);

    GhostPhoto() {
        try {
            FileHandle f = Gdx.files.absolute(FILE);
            if (f.exists()) { Pixmap p = new Pixmap(f); texture = new Texture(p); p.dispose(); }
        } catch (Exception e) { System.out.println("PREXPILOT foto fantasma: no se pudo leer: " + e); }
    }

    /** Every frame. speedMps NaN without GPS. calibratedHere: status 1, at least 5 blocks measured on this drive,
     *  recent evidence. y: NV12 luma (stride bytes per row, width x height). */
    void update(float speedMps, boolean calibratedHere, ByteBuffer y, int stride, int width, int height) {
        long now = System.nanoTime();
        boolean stopped = Float.isFinite(speedMps) && speedMps <= 0.5f;
        if (Float.isFinite(speedMps) && speedMps > 3f) drovenThisRun = true;
        if (!stopped) { stoppedSinceNs = 0; capturedThisStop = false; return; }
        if (stoppedSinceNs == 0) stoppedSinceNs = now;
        if (!capturedThisStop && calibratedHere && y != null && now - stoppedSinceNs > STOPPED_BEFORE_CAPTURE_NS) {
            capturedThisStop = true;
            capture(y, stride, width, height);
        }
    }

    /** Shown only parked and before the first metres of this run. */
    boolean visible(float speedMps) {
        return texture != null && !drovenThisRun && Float.isFinite(speedMps) && speedMps <= 1f;
    }

    /** Draws over the camera image; call with the camera stage's viewport applied (the image fills it). */
    void draw(SpriteBatch batch) {
        batch.setProjectionMatrix(unit);
        batch.begin();
        batch.setColor(0.35f, 1f, 1f, 0.45f);
        batch.draw(texture, 0, 0, 1, 1);
        batch.setColor(1, 1, 1, 1);
        batch.end();
    }

    private void capture(ByteBuffer y, int stride, int width, int height) {
        // 1.36: only the 320x180 samples are read here (render thread); the PNG is built and written on its own
        // thread (it stalled the screen at every stop).
        final byte[] luma = new byte[W * H];
        try {
            for (int j = 0; j < H; j++) {
                int row = (int) ((j + 0.5f) * height / H) * stride;
                for (int i = 0; i < W; i++) luma[j * W + i] = y.get(row + (int) ((i + 0.5f) * width / W));
            }
        } catch (Exception e) { System.out.println("PREXPILOT foto fantasma: no se pudo leer: " + e); return; }
        Thread t = new Thread(() -> {
            try {
                Pixmap p = new Pixmap(W, H, Pixmap.Format.RGBA8888);
                for (int k = 0; k < W * H; k++) { int v = luma[k] & 0xff; p.drawPixel(k % W, k / W, (v << 24) | (v << 16) | (v << 8) | 0xff); }
                PixmapIO.writePNG(Gdx.files.absolute(FILE), p);   // the texture shown keeps this run's start photo
                p.dispose();
                System.out.println("PREXPILOT foto fantasma guardada");
            } catch (Exception e) { System.out.println("PREXPILOT foto fantasma: no se pudo guardar: " + e); }
        }, "prex-foto-fantasma");
        t.setDaemon(true); t.setPriority(Thread.MIN_PRIORITY); t.start();
    }
}
