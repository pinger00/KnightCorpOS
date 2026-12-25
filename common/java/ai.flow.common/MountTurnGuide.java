package ai.flow.common;

import java.io.File;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.Locale;

/** Live help to turn the phone left or right on its mount, while parked (like the level, a number that changes as it moves).
 *  The calibrator only measures while driving, so with the car stopped the turn is counted with the gyroscope
 *  (PhoneImu.yawLeftDeg) from the moment the car stopped, against what the calibration asks for: down to 5.4 deg (1.36; was
 *  3.4), half a degree inside the yaw limit, because further left the phone touches the mirror.
 *
 *  A turn made at one stop is remembered (also in a file, across app restarts) until the calibrator has measured
 *  the new position: 5 blocks of driving, when JavaCalibrator drops the blocks of the old mount. Without that, the
 *  next stop would ask for the same turn again from the old estimate and push the phone into the mirror. */
public final class MountTurnGuide {
    // 1.36: yaw limit ±6° (was 3.96), so the aim is 5.4° and nothing is asked below 5.5°.
    static final float TARGET_DEG = 5.4f, NEAR_LIMIT_DEG = 5.5f, DONE_TOL_DEG = 0.05f, MOVED_DEG = 0.1f;
    static final int BLOCKS_TO_REMEASURE = 5;

    private final File file;
    private boolean parked;
    private double ref;              // PhoneImu.yawLeftDeg() when the car stopped
    private float carried;           // turn already made at earlier stops, towards the side asked for
    private int blocksAtAdjust = -1; // calibrator session blocks when it was made; -1: none pending
    public boolean done;             // last text says the turn is enough

    public MountTurnGuide(File file) {
        this.file = file;
        try {
            if (file != null && file.exists()) {
                String[] p = new String(Files.readAllBytes(file.toPath()), StandardCharsets.UTF_8).trim().split("\\s+");
                carried = Float.parseFloat(p[0]);
                blocksAtAdjust = 0;   // made in an earlier run: this run's blocks count from 0
            }
        } catch (Exception e) { carried = 0; blocksAtAdjust = -1; }
    }

    /** A turn made while parked that the calibrator has not measured yet. */
    public boolean pending() { return blocksAtAdjust >= 0 && carried != 0; }

    /** Text to show, or null. stopped: phone speed under ~4 km/h. yawLeftTotalDeg: PhoneImu.yawLeftDeg(). */
    public String update(boolean stopped, float calYawDeg, int calStatus, int sessionBlocks, double yawLeftTotalDeg) {
        if (blocksAtAdjust >= 0 && sessionBlocks - blocksAtAdjust >= BLOCKS_TO_REMEASURE) {
            carried = 0; blocksAtAdjust = -1; save();
        }
        done = false;
        float dir = calYawDeg < 0 ? 1f : -1f;   // aimed right (negative yaw): the turn asked for is to the left (+)
        if (!stopped || !Float.isFinite(calYawDeg) || calStatus < 1) {
            if (parked) {
                float now = (float) (yawLeftTotalDeg - ref) * dir;
                if (Float.isFinite(now) && Math.abs(now) > MOVED_DEG) { carried += now; blocksAtAdjust = sessionBlocks; save(); }
                parked = false;
            }
            return null;
        }
        float a = Math.abs(calYawDeg);
        if (a <= NEAR_LIMIT_DEG && carried == 0) { parked = false; return null; }
        if (!parked) { parked = true; ref = yawLeftTotalDeg; }
        float turned = carried + (float) (yawLeftTotalDeg - ref) * dir;
        float need = Math.max(0f, a - TARGET_DEG);
        String side = calYawDeg < 0 ? "izquierda" : "derecha", other = calYawDeg < 0 ? "derecha" : "izquierda";
        if (turned < -MOVED_DEG)
            return String.format("Al reves: llevas %.1f° hacia la %s. Gira el movil hacia la %s", -turned, other, side);
        if (turned > need + 0.6f)
            return String.format("Te has pasado: llevas %.1f\u00b0 y basta con %.1f\u00b0. Vuelve un poco hacia la %s", turned, need, other);
        if (turned >= need - DONE_TOL_DEG) {
            done = true;
            return String.format("Giro hecho: %.1f° hacia la %s ✓  Se comprobara al conducir", turned, side);
        }
        return String.format("Gira el movil hacia la %s: llevas %.1f° de %.1f°", side, Math.max(0f, turned), need);
    }

    private void save() {
        try {
            if (file == null) return;
            if (blocksAtAdjust < 0 || carried == 0) { file.delete(); return; }
            Files.write(file.toPath(), String.format(Locale.ROOT, "%.3f\n", carried).getBytes(StandardCharsets.UTF_8));
        } catch (Exception ignored) { }
    }
}
