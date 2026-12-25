package ai.flow.modeld;

import ai.flow.common.transformations.YUV2RGB;
import org.nd4j.linalg.api.buffer.DataType;
import org.nd4j.linalg.api.ndarray.INDArray;
import org.nd4j.linalg.factory.Nd4j;
import org.nd4j.linalg.indexing.INDArrayIndex;
import org.nd4j.linalg.indexing.NDArrayIndex;
import org.nd4j.linalg.inverse.InvertMatrix;
import org.opencv.core.Core;
import org.opencv.core.CvType;
import org.opencv.core.Scalar;
import org.opencv.core.Mat;
import org.opencv.core.Size;
import org.opencv.imgproc.Imgproc;

import java.nio.ByteBuffer;

import static ai.flow.modeld.CommonModelF2.MODEL_HEIGHT;
import static ai.flow.modeld.CommonModelF2.MODEL_WIDTH;

public class ImagePrepareCPU implements ImagePrepare{
    public int H;
    public int W;
    public Mat transformed, transformedYUV;
    public final INDArray transformedYUVNDArr = Nd4j.zeros(DataType.UINT8, MODEL_HEIGHT*3/2, MODEL_WIDTH, 1);
    public final INDArray netInputBuff = Nd4j.zeros(1, 12, MODEL_HEIGHT/2, MODEL_WIDTH/2);
    final Size outputSize = new Size(MODEL_WIDTH, MODEL_HEIGHT);
    public final INDArrayIndex[] imgTensor0Slices = new INDArrayIndex[]{NDArrayIndex.point(0), NDArrayIndex.interval(0,6),
            NDArrayIndex.all(), NDArrayIndex.all()};
    public final INDArrayIndex[] imgTensor1Slices = new INDArrayIndex[]{NDArrayIndex.point(0), NDArrayIndex.interval(6,12),
            NDArrayIndex.all(), NDArrayIndex.all()};
    YUV2RGB yuv2RGB = null;
    boolean rgb;
    // Keep the original inverse/float/warp path; calibration is usually unchanged.
    private final Mat inverseTransform = new Mat(3, 3, CvType.CV_32F);
    private final double[] cachedTransform = new double[9];
    private final double[] currentTransform = new double[9];
    private boolean hasCachedTransform;

    private void transformImage(Mat image, INDArray transform) {
        boolean changed = !hasCachedTransform;
        for (int i = 0; i < 9; i++) {
            double value = transform.getDouble(i / 3, i % 3);
            currentTransform[i] = value;
            changed |= Double.doubleToLongBits(value) != Double.doubleToLongBits(cachedTransform[i]);
        }
        if (changed) {
            INDArray inverse = InvertMatrix.invert(transform, false);
            try {
                inverseTransform.put(0, 0, inverse.data().asFloat());
            } finally {
                inverse.close();
            }
            System.arraycopy(currentTransform, 0, cachedTransform, 0, 9);
            hasCachedTransform = true;
        }
        Imgproc.warpPerspective(image, transformed, inverseTransform, outputSize);
    }

    public ImagePrepareCPU(int W, int H, boolean rgb, int y_width, int y_height, int y_px_stride, int uv_width,
                           int uv_height, int uv_px_stride, int u_offset, int v_offset, int stride){
        this.H = H;
        this.W = W;
        this.rgb = rgb;

        if (!rgb)
            yuv2RGB = new YUV2RGB(W, H, stride, uv_px_stride);

        transformed = new Mat(MODEL_HEIGHT, MODEL_WIDTH, CvType.CV_8UC3);
        transformedYUV = new Mat(MODEL_HEIGHT*3/2, MODEL_WIDTH, CvType.CV_8UC1, transformedYUVNDArr.data().asNio());
    }

    // PrexPilot: warp NV21 directly in YUV, as openpilot does, instead of NV21 -> RGB at 1280x720 ->
    // warp -> I420. Same matrix and interpolation; chroma is warped at half resolution with the matrix
    // scaled accordingly. The old path stays behind /sdcard/flowpilot/prep-rgb for A/B comparisons.
    final boolean directYuv = !new java.io.File("/sdcard/flowpilot/prep-rgb").exists();
    private final Mat transformF = new Mat(3, 3, CvType.CV_32F), transformHalf = new Mat(3, 3, CvType.CV_32F);
    private final Mat uvWarped = new Mat(MODEL_HEIGHT / 2, MODEL_WIDTH / 2, CvType.CV_8UC2);
    private final java.util.List<Mat> vu = new java.util.ArrayList<>();

    private long profileStartNs = 0, profileCount = 0;
    private final long[] profileNs = new long[4];

    private INDArray prepareYuv(ByteBuffer imgBuffer, INDArray transform) {
        long profile0 = System.nanoTime();
        float[] t = new float[9];
        for (int i = 0; i < 9; i++) t[i] = (float) transform.getDouble(i / 3, i % 3);
        transformF.put(0, 0, t);
        // Half resolution: S*T*S^-1 with S = diag(1)
        transformHalf.put(0, 0, new float[]{t[0], t[1], t[2] / 2, t[3], t[4], t[5] / 2, 2 * t[6], 2 * t[7], t[8]});

        ByteBuffer src = imgBuffer.duplicate();
        src.position(0);
        Mat yIn = new Mat(H, W, CvType.CV_8UC1, src.slice());
        src.position(W * H);
        Mat uvIn = new Mat(H / 2, W / 2, CvType.CV_8UC2, src.slice());

        netInputBuff.put(imgTensor0Slices, netInputBuff.get(imgTensor1Slices));

        long profile1 = System.nanoTime();
        ByteBuffer dst = transformedYUVNDArr.data().asNio().duplicate();
        Mat yOut = transformedYUV.submat(0, MODEL_HEIGHT, 0, MODEL_WIDTH);
        Imgproc.warpPerspective(yIn, yOut, transformF, outputSize,
                Imgproc.INTER_LINEAR | Imgproc.WARP_INVERSE_MAP, Core.BORDER_CONSTANT, new Scalar(0));
        Imgproc.warpPerspective(uvIn, uvWarped, transformHalf, new Size(MODEL_WIDTH / 2, MODEL_HEIGHT / 2),
                Imgproc.INTER_LINEAR | Imgproc.WARP_INVERSE_MAP, Core.BORDER_CONSTANT, new Scalar(128, 128));
        long profile2 = System.nanoTime();
        vu.clear();
        Core.split(uvWarped, vu);   // NV21: V first, then U
        int plane = (MODEL_WIDTH / 2) * (MODEL_HEIGHT / 2);
        dst.position(MODEL_WIDTH * MODEL_HEIGHT);
        Mat uOut = new Mat(MODEL_HEIGHT / 2, MODEL_WIDTH / 2, CvType.CV_8UC1, dst.slice());
        dst.position(MODEL_WIDTH * MODEL_HEIGHT + plane);
        Mat vOut = new Mat(MODEL_HEIGHT / 2, MODEL_WIDTH / 2, CvType.CV_8UC1, dst.slice());
        vu.get(1).copyTo(uOut);
        vu.get(0).copyTo(vOut);
        long profile3 = System.nanoTime();
        Preprocess.YUV420toTensor(transformedYUVNDArr, netInputBuff, 1);
        long profile4 = System.nanoTime();
        profileNs[0] += profile1 - profile0;
        profileNs[1] += profile2 - profile1;
        profileNs[2] += profile3 - profile2;
        profileNs[3] += profile4 - profile3;
        profileCount++;
        if (profileStartNs == 0) profileStartNs = profile0;
        if (profile4 - profileStartNs >= 5_000_000_000L) {
            System.out.println(String.format(java.util.Locale.ROOT,
                    "PREXPILOT prep: shift_setup=%.2f warp=%.2f chroma=%.2f tensor=%.2f ms n=%d",
                    profileNs[0] / 1e6 / profileCount, profileNs[1] / 1e6 / profileCount,
                    profileNs[2] / 1e6 / profileCount, profileNs[3] / 1e6 / profileCount, profileCount));
            java.util.Arrays.fill(profileNs, 0);
            profileCount = 0;
            profileStartNs = profile4;
        }
        for (Mat m : vu) m.release();
        yIn.release(); uvIn.release(); yOut.release(); uOut.release(); vOut.release();
        return netInputBuff;
    }

    public INDArray prepare(ByteBuffer imgBuffer, INDArray transform){
        if (directYuv && !rgb)
            return prepareYuv(imgBuffer, transform);
        Mat imageCurr;
        if (!rgb)
            imageCurr = yuv2RGB.run(imgBuffer);
        else
            imageCurr = new Mat(H, W, CvType.CV_8UC3, imgBuffer);

        // shift current image to previous slot and process new image for current slot.
        netInputBuff.put(imgTensor0Slices, netInputBuff.get(imgTensor1Slices));

        transformImage(imageCurr, transform);
        Preprocess.RGB888toYUV420(transformed, transformedYUV);
        Preprocess.YUV420toTensor(transformedYUVNDArr, netInputBuff, 1);

        if (rgb)
            imageCurr.release();

        return netInputBuff;
    }

    public void dispose(){
        transformedYUVNDArr.close();
        netInputBuff.close();
        inverseTransform.release();
        transformF.release();
        transformHalf.release();
        uvWarped.release();
        transformed.release();
        transformedYUV.release();
        if (yuv2RGB != null)
            yuv2RGB.dispose();
    }
}
