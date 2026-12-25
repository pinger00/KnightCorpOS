package ai.flow.modeld;

import org.nd4j.linalg.api.ndarray.INDArray;
import org.opencv.core.Core;
import org.opencv.core.CvType;
import org.opencv.core.Mat;
import org.opencv.core.Scalar;
import org.opencv.core.Size;
import org.opencv.imgproc.Imgproc;

import java.nio.ByteBuffer;

/**
 * Lean image preparation for openpilot 0.11.1 (PrexPilot): warps the NV21 camera frame to one 512x256
 * field of view (as ImagePrepareCPU does, same matrices and interpolation) and packs it straight into the
 * model's six planes, as floats, with plain loops. The F2 path packed through ND4J (~13 ms per frame plus
 * copies), twice per frame for the two fields of view, and saturated the CPU. Not thread-safe: one
 * instance per field of view.
 * */
final class V11Prepare {
    static final int MW = 512, MH = 256, PLANE = (MW / 2) * (MH / 2);
    private final int w, h;
    private final PerspectiveMapCache mapCache;
    String warpReport(){return mapCache==null?"original":mapCache.report();}
    private final Mat tF = new Mat(3, 3, CvType.CV_32F), tHalf = new Mat(3, 3, CvType.CV_32F);
    private final Mat yOut = new Mat(MH, MW, CvType.CV_8UC1), uvOut = new Mat(MH / 2, MW / 2, CvType.CV_8UC2);
    private final byte[] yb = new byte[MW * MH], uvb = new byte[PLANE * 2];
    private final Size ySize = new Size(MW, MH), uvSize = new Size(MW / 2, MH / 2);

    // Prepared frames are 786 KB each, two per camera frame: allocating them anew churned ~30 MB/s through the
    // large-object heap and the GC stalls froze the model for seconds. Frames leaving the 5-frame history come
    // back here and are reused.
    private final java.util.concurrent.ConcurrentLinkedQueue<float[]> spare = new java.util.concurrent.ConcurrentLinkedQueue<>();

    void recycle(float[] frame) {
        if (frame != null && frame.length == 6 * PLANE && spare.size() < 4) spare.offer(frame);
    }

    /** A frame-sized array from the recycled ones, or a new one; the caller overwrites every element. */
    float[] obtain() {
        float[] out = spare.poll();
        return out != null ? out : new float[6 * PLANE];
    }

    V11Prepare(int frameWidth, int frameHeight, String camera) {
        w = frameWidth; h = frameHeight;
        boolean enabled = WarpCacheSelection.enabled(camera,
                flag("warp-map-cache-prueba"), flag("warp-map-cache-main-prueba"), flag("warp-map-cache-wide-prueba"));
        mapCache = enabled ? new PerspectiveMapCache() : null;
    }
    private static boolean flag(String name) { return new java.io.File("/sdcard/flowpilot/" + name).isFile(); }

    /** Saves the last warped luma (what the model saw) as a small JPEG, for the trip review. */
    void saveLuma(String path) {
        org.opencv.imgcodecs.Imgcodecs.imwrite(path, yOut, new org.opencv.core.MatOfInt(org.opencv.imgcodecs.Imgcodecs.IMWRITE_JPEG_QUALITY, 70));
    }

    /** The current frame's six planes [y00, y10, y01, y11, U, V] as floats (6 x 128 x 256). */
    float[] prepare(ByteBuffer nv21, INDArray transform) {
        float[] t = new float[9];
        for (int i = 0; i < 9; i++) t[i] = (float) transform.getDouble(i / 3, i % 3);
        tF.put(0, 0, t);
        tHalf.put(0, 0, new float[]{t[0], t[1], t[2] / 2, t[3], t[4], t[5] / 2, 2 * t[6], 2 * t[7], t[8]});
        ByteBuffer src = nv21.duplicate();
        src.position(0);
        Mat yIn = new Mat(h, w, CvType.CV_8UC1, src.slice());
        src.position(w * h);
        Mat uvIn = new Mat(h / 2, w / 2, CvType.CV_8UC2, src.slice());
        if(mapCache==null || !mapCache.apply(yIn,uvIn,yOut,uvOut,t,tF,tHalf)){
        Imgproc.warpPerspective(yIn, yOut, tF, ySize, Imgproc.INTER_LINEAR | Imgproc.WARP_INVERSE_MAP, Core.BORDER_CONSTANT, new Scalar(0));
        Imgproc.warpPerspective(uvIn, uvOut, tHalf, uvSize, Imgproc.INTER_LINEAR | Imgproc.WARP_INVERSE_MAP, Core.BORDER_CONSTANT, new Scalar(128, 128));
        }
        yIn.release(); uvIn.release();
        yOut.get(0, 0, yb);
        uvOut.get(0, 0, uvb);
        float[] out = obtain();   // every element is overwritten below
        int hw = MW / 2;
        for (int r = 0; r < MH / 2; r++) {
            int even = (2 * r) * MW, odd = even + MW, o = r * hw;
            for (int c = 0; c < hw; c++) {
                int x = 2 * c, k = o + c;
                out[k] = yb[even + x] & 0xff;                 // rows even, cols even
                out[PLANE + k] = yb[odd + x] & 0xff;          // rows odd,  cols even
                out[2 * PLANE + k] = yb[even + x + 1] & 0xff; // rows even, cols odd
                out[3 * PLANE + k] = yb[odd + x + 1] & 0xff;  // rows odd,  cols odd
                out[4 * PLANE + k] = uvb[2 * k + 1] & 0xff;   // U (NV21 stores V first)
                out[5 * PLANE + k] = uvb[2 * k] & 0xff;       // V
            }
        }
        return out;
    }
}
