package ai.flow.common;

import java.util.Locale;

/** The phone's own motion sensors for each output row (1.06): rotation integrated over the window since the
 *  previous row, gravity and linear acceleration. An independent reference for the plan's turn: cal_diag.giro_dps
 *  is the model's own pose, not a gyro. Android axes; nothing leaves the phone. */
public final class PhoneImu {
    static final long GAP_NS = 200_000_000L;        // a longer silence between gyro samples is not integrated
    static final long GRAVITY_MAX_AGE_NS = 1_000_000_000L;
    static final double MIN_WINDOW_S = 0.05;

    private static final Object lock = new Object();
    private static double wx, wy, wz, wSeconds;      // integral of rad/s over the window
    private static long lastGyroNs;
    private static double ax, ay, az; private static int aCount;
    private static float gx = Float.NaN, gy = Float.NaN, gz = Float.NaN; private static long gravityNs;
    // 1.29: running turn about the vertical, left positive, for MountTurnGuide. Rates under DEADBAND_DPS (after
    // removing the bias learned at rest) are not counted, so a parked minute does not drift a quarter degree.
    static final double DEADBAND_DPS = 0.15;
    private static double yawLeftDeg, biasDps;
    // (NapParams = paramsd): rotation about the vertical for NAP's livePose yaw rate, integrated since the last
    // takeYawLeftRad (the 50 ms between livePose messages). Raw: the bias is removed by the caller (learned at standstill).
    private static double pYawRad, pSeconds;

    /** Gyroscope sample (rad/s, counter-clockwise positive), sensor timestamp in ns. */
    public static void gyro(float x, float y, float z, long tNs) {
        synchronized (lock) {
            long dt = tNs - lastGyroNs;
            if (lastGyroNs != 0 && dt > 0 && dt < GAP_NS) {
                double s = dt / 1e9;
                wx += x * s; wy += y * s; wz += z * s; wSeconds += s;
                if (Float.isFinite(gx)) {
                    double norm = Math.sqrt(gx * gx + gy * gy + gz * gz);
                    if (norm > 5) {
                        double up = (x * gx + y * gy + z * gz) / norm;
                        pYawRad += up * s; pSeconds += s;
                        double v = Math.toDegrees(up) - biasDps;
                        if (Math.abs(v) < DEADBAND_DPS) biasDps += 0.002 * v;
                        else yawLeftDeg += v * s;
                    }
                }
            }
            lastGyroNs = tNs;
        }
    }

    // El mismo giro sin la calibración de Android (TYPE_GYROSCOPE_UNCALIBRATED) y el sesgo que Android estima,
    // proyectados en la vertical. Para ver si los saltos del giro tras maniobras lentas (13, 14 y) son Android
    // «calibrando» un giro constante como si fuera sesgo.
    private static double uYawRad, uSeconds; private static long lastUncalNs;
    private static double androidBiasUp = Double.NaN;

    /** Giroscopio sin calibrar (rad/s) y el sesgo que estima Android (rad/s), timestamp del sensor en ns. */
    public static void gyroUncal(float x, float y, float z, float bx, float by, float bz, long tNs) {
        synchronized (lock) {
            long dt = tNs - lastUncalNs;
            if (Float.isFinite(gx)) {
                double norm = Math.sqrt(gx * gx + gy * gy + gz * gz);
                if (norm > 5) {
                    androidBiasUp = (bx * gx + by * gy + bz * gz) / norm;
                    if (lastUncalNs != 0 && dt > 0 && dt < GAP_NS) {
                        double s = dt / 1e9;
                        uYawRad += (x * gx + y * gy + z * gz) / norm * s; uSeconds += s;
                    }
                }
            }
            lastUncalNs = tNs;
        }
    }
    /** Como takeYawLeftRad, con el giro sin calibrar (lleva el sesgo del sensor dentro). NaN si no hay. */
    public static double takeYawUncalLeftRad() {
        synchronized (lock) {
            double r = uSeconds >= 0.02 ? uYawRad / uSeconds : Double.NaN;
            uYawRad = uSeconds = 0;
            return r;
        }
    }
    /** Sesgo de Android en la vertical (rad/s, izquierda positiva), NaN si no hay giro sin calibrar. */
    public static double androidBiasLeftRad() { synchronized (lock) { return androidBiasUp; } }

    /** Gravity (m/s²; at rest it reads like the accelerometer, so it points up). receivedNs is System.nanoTime()
     *  on arrival: sensor timestamps follow elapsedRealtime, which is not the clock takeJson is called with. */
    public static void gravity(float x, float y, float z, long receivedNs) {
        synchronized (lock) { gx = x; gy = y; gz = z; gravityNs = receivedNs; }
    }

    /** Mean yaw rate about the vertical (rad/s, left positive, raw) since the previous call, NaN with under 20 ms of
     *  gyro with gravity known; starts a new window. For NapParams (paramsd's livePose yaw rate). */
    public static double takeYawLeftRad() {
        synchronized (lock) {
            double r = pSeconds >= 0.02 ? pYawRad / pSeconds : Double.NaN;
            pYawRad = pSeconds = 0;
            return r;
        }
    }

    /** Turn about the vertical since start, degrees, left positive (see DEADBAND_DPS). */
    public static double yawLeftDeg() { synchronized (lock) { return yawLeftDeg; } }

    /** 2.13: la última gravedad de Android (m/s², ejes del móvil) o null si tiene más de GRAVITY_MAX_AGE_NS. */
    public static float[] gravityNow() {
        synchronized (lock) {
            return Float.isFinite(gx) && System.nanoTime() - gravityNs < GRAVITY_MAX_AGE_NS ? new float[]{gx, gy, gz} : null;
        }
    }
    /** Acceleration without gravity (m/s²). */
    public static void linear(float x, float y, float z) {
        synchronized (lock) { ax += x; ay += y; az += z; aCount++; }
    }

    /** nowNs: System.nanoTime(). The window since the previous call as a JSON object, or "null" with under 50 ms of gyro; starts a new window.
     *  giro_vertical_dps is the rotation about the vertical, positive to the left like openpilot's yaw. */
    public static String takeJson(long nowNs) {
        synchronized (lock) {
            String out;
            if (wSeconds < MIN_WINDOW_S) out = "null";
            else {
                double mx = Math.toDegrees(wx / wSeconds), my = Math.toDegrees(wy / wSeconds), mz = Math.toDegrees(wz / wSeconds);
                boolean gravityOk = Float.isFinite(gx) && nowNs - gravityNs < GRAVITY_MAX_AGE_NS;
                double norm = gravityOk ? Math.sqrt(gx * gx + gy * gy + gz * gz) : 0;
                String vertical = norm > 5 ? num((mx * gx + my * gy + mz * gz) / norm) : "null";
                String g = gravityOk ? String.format(Locale.ROOT, "[%.3f,%.3f,%.3f]", gx, gy, gz) : "null";
                String a = aCount > 0 ? String.format(Locale.ROOT, "[%.3f,%.3f,%.3f]", ax / aCount, ay / aCount, az / aCount) : "null";
                out = String.format(Locale.ROOT, "{\"giro_vertical_dps\":%s,\"w_dps\":[%s,%s,%s],\"g\":%s,\"a\":%s,\"ventana_ms\":%d}",
                        vertical, num(mx), num(my), num(mz), g, a, Math.round(wSeconds * 1000));
            }
            wx = wy = wz = wSeconds = 0; ax = ay = az = 0; aCount = 0;
            return out;
        }
    }

    private static String num(double v) { return String.format(Locale.ROOT, "%.3f", v); }

    /** Tests only. */
    static void reset() {
        synchronized (lock) {
            wx = wy = wz = wSeconds = 0; lastGyroNs = 0; ax = ay = az = 0; aCount = 0;
            gx = gy = gz = Float.NaN; gravityNs = 0; yawLeftDeg = biasDps = 0;
        }
    }
}
