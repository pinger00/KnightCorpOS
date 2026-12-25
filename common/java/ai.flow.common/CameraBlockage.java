package ai.flow.common;

import java.nio.ByteBuffer;
import java.util.Arrays;

/**
 * «Camera covered or dirty». The road band of the image (35–75 % of the height: not the sky, which can stay
 * uniform, nor the dashboard, which never changes) is split into cells. While the scene moves (most cells
 * change: the car is driving), cells that stay still are covered by something: dirt, a sticker, the mount.
 * Also a fully dark, featureless picture (lens covered). Only reads the luminance; nothing is stored or
 * sent.
 * */
public final class CameraBlockage {
    static final int COLS = 16, ROWS = 6;
    static final float TOP = 0.35f, BOTTOM = 0.75f;
    static final float ALPHA = 0.05f;            // activity average over ~20 samples (≈5 s at 4 per second)
    static final float MOVING = 2.5f;            // median cell change (grey levels) meaning «the scene moves»
    static final float STILL_RATIO = 0.15f;      // a cell this much quieter than the median is covered
    static final float BLOCKED_SHARE = 0.20f;    // warn when a fifth of the road band is covered...
    static final int ON_SAMPLES = 60, OFF_SAMPLES = 40;   // ...for ~15 s; clear after ~10 s without it
    static final int DARK_SAMPLES = 20;

    private static final CameraBlockage INSTANCE = new CameraBlockage();
    private int frame = 0;

    final float[] prev = new float[COLS * ROWS];
    final float[] activity = new float[COLS * ROWS];
    boolean primed = false;
    int blockedRun = 0, clearRun = 0, darkRun = 0;
    volatile boolean blocked = false, dark = false;

    /** Called for every camera frame; samples one in five. */
    public static void feed(ByteBuffer y, int width, int height, int rowStride, int pixelStride) {
        CameraBlockage d = INSTANCE;
        if (y == null || width <= 0 || height <= 0 || (d.frame++ % 5) != 0) return;
        try {
            d.update(cellMeans(y, width, height, rowStride, pixelStride), frameStats(y, width, height, rowStride, pixelStride));
        } catch (IndexOutOfBoundsException e) {
            // A frame of another size while the camera restarts: skip it.
        }
    }

    /** Text for the screen, or null. */
    public static String[] message() {
        CameraBlockage d = INSTANCE;
        if (d.dark) return new String[]{"Cámara tapada", "La imagen está a oscuras: despeja el objetivo"};
        if (d.blocked) return new String[]{"Cámara tapada o sucia", "Parte de la carretera no cambia: limpia el cristal o el objetivo"};
        return null;
    }

    static float[] cellMeans(ByteBuffer y, int w, int h, int rowStride, int px) {
        float[] out = new float[COLS * ROWS];
        int y0 = (int) (h * TOP), y1 = (int) (h * BOTTOM);
        for (int r = 0; r < ROWS; r++) {
            int ra = y0 + (y1 - y0) * r / ROWS, rb = y0 + (y1 - y0) * (r + 1) / ROWS;
            for (int c = 0; c < COLS; c++) {
                int ca = w * c / COLS, cb = w * (c + 1) / COLS;
                long sum = 0; int n = 0;
                for (int yy = ra; yy < rb; yy += 6)
                    for (int xx = ca; xx < cb; xx += 6) { sum += y.get(yy * rowStride + xx * px) & 0xff; n++; }
                out[r * COLS + c] = n == 0 ? 0 : (float) sum / n;
            }
        }
        return out;
    }

    /** {mean, spatial standard deviation} of the whole picture, coarsely sampled. */
    static float[] frameStats(ByteBuffer y, int w, int h, int rowStride, int px) {
        double sum = 0, sq = 0; int n = 0;
        for (int yy = 0; yy < h; yy += 16)
            for (int xx = 0; xx < w; xx += 16) { int v = y.get(yy * rowStride + xx * px) & 0xff; sum += v; sq += v * v; n++; }
        double mean = sum / n;
        return new float[]{(float) mean, (float) Math.sqrt(Math.max(0, sq / n - mean * mean))};
    }

    void update(float[] means, float[] stats) {
        darkRun = (stats[0] < 8 && stats[1] < 3) ? darkRun + 1 : 0;
        dark = darkRun >= DARK_SAMPLES;
        if (primed) {
            for (int i = 0; i < means.length; i++)
                activity[i] = activity[i] * (1 - ALPHA) + Math.abs(means[i] - prev[i]) * ALPHA;
        }
        System.arraycopy(means, 0, prev, 0, means.length);
        primed = true;
        float[] sorted = activity.clone();
        Arrays.sort(sorted);
        float median = sorted[sorted.length / 2];
        if (median < MOVING) return;   // parked or a still scene: no verdict either way
        int still = 0;
        for (float a : activity) if (a < median * STILL_RATIO) still++;
        boolean now = still >= BLOCKED_SHARE * activity.length;
        if (now) { blockedRun++; clearRun = 0; } else { clearRun++; blockedRun = 0; }
        if (!blocked && blockedRun >= ON_SAMPLES) blocked = true;
        if (blocked && clearRun >= OFF_SAMPLES) blocked = false;
    }
}
