package ai.flow.app;

import ai.flow.modeld.CommonModelF2;
import ai.flow.modeld.LeadDataV3;
import org.nd4j.linalg.api.ndarray.INDArray;
import org.nd4j.linalg.factory.Nd4j;
import org.nd4j.linalg.indexing.NDArrayIndex;

import java.util.ArrayList;

public class Draw {
    /**
     * Scale to convert raw net outputs to meters.
     */
    public static final float LEAD_X_SCALE = 10f;
    public static final float LEAD_Y_SCALE = 10f;

    public static INDArray[] getLaneCameraFrame(ArrayList<float[]> lane, INDArray K, INDArray Rt, float width) {
        // Camera assumes x left, y up, z forward; preserve the original strip width.
        float[] projection = projectionMatrix(K, Rt);
        int count = CommonModelF2.TRAJECTORY_SIZE;
        float[][] left = new float[count][2], right = new float[count][2];
        for (int i = 0; i < count; i++) {
            float x = lane.get(1)[i], y = lane.get(2)[i], z = lane.get(0)[i];
            projectPoint(projection, (float)(x - width / 2.0), y, z, 1, left[i]);
            projectPoint(projection, (float)(x + width / 2.0), y, z, 1, right[i]);
        }
        return new INDArray[]{Nd4j.createFromArray(left), Nd4j.createFromArray(right)};
    }

    private static float[] projectionMatrix(INDArray K, INDArray Rt) {
        float[] projection = new float[12];
        for (int row = 0; row < 3; row++) {
            for (int col = 0; col < 4; col++) {
                float value = 0;
                for (int inner = 0; inner < 3; inner++)
                    value += K.getFloat(row, inner) * Rt.getFloat(inner, col);
                projection[row * 4 + col] = value;
            }
        }
        return projection;
    }

    private static void projectPoint(float[] p, float x, float y, float z, float w, float[] pixel) {
        float a = 0, b = 0, depth = 0;
        float[] world = {x, y, z, w};
        for (int col = 0; col < 4; col++) {
            a += p[col] * world[col];
            b += p[4 + col] * world[col];
            depth += p[8 + col] * world[col];
        }
        pixel[0] = a / depth;
        pixel[1] = b / depth;
    }

    public static INDArray projectToCamera(INDArray worldCoords, INDArray K, INDArray Rt){
        float[] projection = projectionMatrix(K, Rt);
        int count = (int)worldCoords.size(1);
        float[][] pixels = new float[count][2];
        for (int point = 0; point < count; point++)
            projectPoint(projection, worldCoords.getFloat(0, point), worldCoords.getFloat(1, point),
                    worldCoords.getFloat(2, point), worldCoords.getFloat(3, point), pixels[point]);
        return Nd4j.createFromArray(pixels);
    }

    public static INDArray getTriangleCameraFrame(LeadDataV3 lead, INDArray K, INDArray Rt, float scale) {
        float[][] lead_pos_buffer = {{lead.y[0] * LEAD_Y_SCALE, 1.32f, lead.x[0] * LEAD_X_SCALE, 1f},
                {lead.y[0] * LEAD_Y_SCALE - scale, 1.32f + scale, lead.x[0] * LEAD_X_SCALE, 1f},
                {lead.y[0] * LEAD_Y_SCALE + scale, 1.32f + scale, lead.x[0] * LEAD_X_SCALE, 1f}};
        float[] projection = projectionMatrix(K, Rt);
        float[][] pixels = new float[3][2];
        for (int i = 0; i < 3; i++) {
            float[] v = lead_pos_buffer[i];
            projectPoint(projection, v[0], v[1], v[2], v[3], pixels[i]);
        }
        return Nd4j.createFromArray(pixels);
    }
}
