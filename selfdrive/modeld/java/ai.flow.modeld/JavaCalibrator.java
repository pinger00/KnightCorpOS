package ai.flow.modeld;

import java.io.File;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;

/**
 * Openpilot's calibrationd (selfdrive/locationd/calibrationd.py) inside the app, without a separate Python
 * process. The speed is the phone's GPS and the motion is the 0.11.1 vision pose of each frame; same
 * filters, blocks and limits as openpilot. Learned blocks are saved, so the next trip starts calibrated if
 * the phone mount did not move. Not thread-safe: update() from the model thread only; the static fields are
 * for the screen.
 * */
public final class JavaCalibrator {
    static final float MIN_SPEED = 15 * 0.44704f;                       // 15 mph in m/s
    static final double MAX_VEL_ANGLE_STD = Math.toRadians(0.25), MAX_YAW_RATE = Math.toRadians(2);
    static final int BLOCK_SIZE = 100, INPUTS_NEEDED = 5, INPUTS_WANTED = 50;
    static final double MAX_ALLOWED_SPREAD = Math.toRadians(2);
    static final double[] PITCH_LIMITS = {-0.09074112085129739, 0.14907572052989657};
    // ±6° instead of openpilot's ±3.96°. The driver cannot turn the phone further left on its mount (mirror) and sat at
    // -4.2° on every trip. Past 4° the WIDE crop starts to leave the P30 main camera (single camera, 975 px at
    // 1280x720): 2 % of it black at 5°, 4 % at 6°. Offline boxes (exact re-run
    // of the recorded vision) that strip moves the plan <2 cm at 2 s (p95) and 0.05° of heading; before, past the limit
    // the calibration was clipped to 4.25° and shown as not valid.
    static final double[] YAW_LIMITS = {-Math.toRadians(6), Math.toRadians(6)};
    // Fast re-learn after the phone goes back into its mount (1.05). The driver takes the phone out between trips and
    // it can sit slightly differently (up to 0.2° of yaw and 0.43° of pitch seen); the mean of 50 blocks needed 11-21
    // min of driving to follow, and openpilot only resets beyond a 2° spread. A block varies 0.06-0.09° and the mean
    // of the first 5 blocks of a session ~0.05°, so 0.15° away from the stored blocks means the mount moved: the old
    // blocks are dropped and the session's 5 are kept.
    static final double REMOUNT_THRESHOLD = Math.toRadians(0.15);

    /** For the screen and the trip log: -1 until there is anything; status 0 calibrating, 1 calibrated, 2 invalid. */
    public static volatile int shownPct = -1, shownStatus = -1;
    public static volatile float shownYawDeg = Float.NaN, shownPitchDeg = Float.NaN;
    /** roll, pitch, yaw (rad) the model is warped with, so the screen projects the lines the same way; null before the first block. */
    public static volatile double[] shownRpy = null;
    /** Diagnosis (0.59): why frames are or are not used. Cumulative since the app opened; each rejection counted by
     *  its first failing condition in this order: no GPS speed, slow, model speed low, turning, uncertain. Last
     *  values seen: GPS speed, model forward speed (m/s), yaw rate (deg/s), lateral velocity angle std (deg). */
    public static volatile long dSeen, dNoGps, dSlow, dModelSlow, dTurn, dUncertain, dAccepted, dBlocks, dResets;
    /** Blocks learned since the app opened (no steering until INPUTS_NEEDED) and old blocks dropped for a moved mount. */
    public static volatile int dSessionBlocks, dRemounts;
    public static volatile float dV = Float.NaN, dTrans0 = Float.NaN, dRot2Deg = Float.NaN, dStdDeg = Float.NaN;
    public static volatile int dIdx, dValidBlocks;
    public static volatile long lastAcceptedAtNs;
    public static long evidenceAgeMs(long nowNs) {
        long at = lastAcceptedAtNs;
        return at == 0 || nowNs < at ? -1 : (nowNs - at) / 1_000_000;
    }
    private static String number(float v) { return Float.isFinite(v) ? Float.toString(v) : "null"; }
    public static String diagJson() {
        return String.format(java.util.Locale.ROOT, "{\"vistos\":%d,\"sin_gps\":%d,\"lento\":%d,\"modelo_lento\":%d,\"giro\":%d,"
                + "\"incierto\":%d,\"aceptados\":%d,\"bloques\":%d,\"reinicios\":%d,\"v\":%s,\"vx\":%s,\"giro_dps\":%s,"
                + "\"std_deg\":%s,\"idx\":%d,\"bloques_validos\":%d,\"evidencia_edad_ms\":%d,\"bloques_sesion\":%d,\"recolocaciones\":%d}", dSeen, dNoGps, dSlow, dModelSlow, dTurn, dUncertain,
                dAccepted, dBlocks, dResets, number(dV), number(dTrans0), number(dRot2Deg), number(dStdDeg), dIdx, dValidBlocks, evidenceAgeMs(System.nanoTime()),
                dSessionBlocks, dRemounts);
    }

    private final File file;
    private final double[][] rpys = new double[INPUTS_WANTED][3];
    private double[] rpy = new double[3];
    private int validBlocks, idx, blockIdx, status;
    private int sessionBlocks, sessionStartIdx, storedBlocks;   // this session's blocks start at sessionStartIdx
    private volatile int version;   // bumps whenever rpy changes, so the image preparation re-warps
    public static final class Estimate {
        public final int version, blocks, status;
        private final double[] angles;
        private Estimate(int v, int b, int s, double[] r) { version=v; blocks=b; status=s; angles=r.clone(); }
        public double[] copyRpy() { return angles.clone(); }
    }
    private volatile Estimate publishedEstimate = new Estimate(0, 0, 0, new double[3]);
    public Estimate estimate() { return publishedEstimate; }

    private JavaCalibrator(File file) { this.file = file; }

    /** Rotation between the cameras, averaged like openpilot calibrationd (blocks of 100 valid frames, mean of
     *  up to 50 blocks). LOG ONLY: not applied to the wide warp until its convention and quality are checked
     *  against real drives (review: «no aplicar directamente wide_from_device_euler sin verificar convención,
     *  unidades y calidad»). Written to Download/prexpilot/wide-euler.jsonl per block. */
    static final class WideEuler {
        final double[][] blocks = new double[INPUTS_WANTED][3];
        final double[] block = new double[3], stdSum = new double[3];
        int n, blockIdx, valid;
        void add(float[] e, float[] std) {
            for (int k = 0; k < 3; k++) {
                if (!Float.isFinite(e[k])) return;
            }
            for (int k = 0; k < 3; k++) { block[k] += e[k]; stdSum[k] += std != null ? std[k] : 0; }
            if (++n < BLOCK_SIZE) return;
            for (int k = 0; k < 3; k++) blocks[blockIdx][k] = block[k] / n;
            blockIdx = (blockIdx + 1) % INPUTS_WANTED; valid = Math.min(INPUTS_WANTED, valid + 1);
            double[] mean = new double[3], spread = new double[3];
            for (int k = 0; k < 3; k++) {
                double lo = 9, hi = -9;
                for (int b = 0; b < valid; b++) { mean[k] += blocks[b][k] / valid; lo = Math.min(lo, blocks[b][k]); hi = Math.max(hi, blocks[b][k]); }
                spread[k] = hi - lo;
            }
            String line = String.format(java.util.Locale.ROOT,
                    "{\"at\":\"%s\",\"blocks\":%d,\"block_deg\":[%.3f,%.3f,%.3f],\"mean_deg\":[%.3f,%.3f,%.3f],\"spread_deg\":[%.3f,%.3f,%.3f],\"model_std_deg\":[%.3f,%.3f,%.3f],\"applied\":false}",
                    new java.util.Date(), valid,
                    Math.toDegrees(block[0] / n), Math.toDegrees(block[1] / n), Math.toDegrees(block[2] / n),
                    Math.toDegrees(mean[0]), Math.toDegrees(mean[1]), Math.toDegrees(mean[2]),
                    Math.toDegrees(spread[0]), Math.toDegrees(spread[1]), Math.toDegrees(spread[2]),
                    Math.toDegrees(stdSum[0] / n), Math.toDegrees(stdSum[1] / n), Math.toDegrees(stdSum[2] / n));
            System.out.println("PREXPILOT rotación entre cámaras (solo registro): " + line);
            try (java.io.FileWriter w = new java.io.FileWriter("/sdcard/Download/prexpilot/wide-euler.jsonl", true)) { w.write(line + "\n"); }
            catch (Exception ignored) {}
            n = 0; java.util.Arrays.fill(block, 0); java.util.Arrays.fill(stdSum, 0);
        }
    }
    private final WideEuler wide = new WideEuler();

    public static JavaCalibrator load(String path) {
        JavaCalibrator c = new JavaCalibrator(new File(path));
        dSeen=dNoGps=dSlow=dModelSlow=dTurn=dUncertain=dAccepted=dBlocks=dResets=0; dSessionBlocks=dRemounts=0;
        dV=dTrans0=dRot2Deg=dStdDeg=Float.NaN; lastAcceptedAtNs=0;
        // Text file: "valid_blocks block_idx", then one "roll pitch yaw" line per block (JSON is not available here).
        try {
            java.util.List<String> lines = Files.readAllLines(c.file.toPath(), StandardCharsets.UTF_8);
            String[] head = lines.get(0).trim().split("\\s+");
            for (int b = 0; b < INPUTS_WANTED; b++) {
                String[] v = lines.get(1 + b).trim().split("\\s+");
                for (int k = 0; k < 3; k++) c.rpys[b][k] = Double.parseDouble(v[k]);
            }
            c.validBlocks = Math.max(0, Math.min(INPUTS_WANTED, Integer.parseInt(head[0])));
            c.blockIdx = Math.max(0, Math.min(INPUTS_WANTED - 1, Integer.parseInt(head[1])));
        } catch (Exception ignored) {
            // no file yet (first trip) or unreadable: start from zero, as openpilot does
        }
        c.sessionStartIdx = c.blockIdx; c.storedBlocks = c.validBlocks;
        c.updateStatus();
        c.publish();
        c.avisarNap();
        dIdx=c.idx; dValidBlocks=c.validBlocks;
        return c;
    }

    public int version() { return publishedEstimate.version; }
    public boolean hasEstimate() { return publishedEstimate.blocks > 0; }
    /** Calibrated with this session's own blocks, so a moved mount has been noticed: required before steering. */
    public boolean sessionCalibrated() { return sessionBlocks >= INPUTS_NEEDED; }

    /** NAP no engancha hasta que la calibración de ESTA sesión confirma el montaje. Con calibración guardada basta el
     * primer bloque (100 imágenes rectas a más de 24 km/h, ~10 s; casi siempre ~1 min desde que arranca) si cae a menos
     * de QUICK_OK de lo guardado (un bloque varía 0,06–0,09°). Si no, o sin nada guardado, hace falta la calibración
     * completa nueva (5 bloques). Fuera de límites: «no válida». */
    static final double QUICK_OK = Math.toRadians(0.5);
    private boolean montajeConfirmado;
    private void avisarNap() {
        String motivo; boolean invalida = false;
        if (status == 2) { motivo = "Cámara mal colocada: recolócala"; invalida = true; }
        else if (montajeConfirmado && status == 1) motivo = null;
        else {
            int pct = Math.min(99, (int) (100L * (Math.min(sessionBlocks, quickNeeded()) * BLOCK_SIZE + idx) / (quickNeeded() * BLOCK_SIZE)));
            motivo = "Calibrando la cámara " + pct + " %: conduce recto a más de 25 km/h";
        }
        ai.flow.common.nap.NapLoop.calibracion(motivo, invalida);
    }
    private int quickNeeded() { return storedBlocks >= INPUTS_NEEDED && !montajeDudoso ? 1 : INPUTS_NEEDED; }
    private boolean montajeDudoso;
    private void comprobarMontaje() {
        if (montajeConfirmado) return;
        if (storedBlocks >= INPUTS_NEEDED && !montajeDudoso && sessionBlocks >= 1) {
            double[] first = rpys[sessionStartIdx % INPUTS_WANTED], before = new double[3];
            int old = 0;
            for (int b = 0; b < storedBlocks; b++) {
                if (b == sessionStartIdx % INPUTS_WANTED) continue;
                old++; for (int k = 0; k < 3; k++) before[k] += rpys[b][k];
            }
            if (old > 0) {
                double moved = Math.max(Math.abs(first[1] - before[1] / old), Math.abs(first[2] - before[2] / old));
                if (moved <= QUICK_OK) { montajeConfirmado = true; System.out.println(String.format(java.util.Locale.ROOT, "PREXPILOT calibracion Java: montaje confirmado con el primer bloque (%.2f°)", Math.toDegrees(moved))); }
                else { montajeDudoso = true; System.out.println(String.format(java.util.Locale.ROOT, "PREXPILOT calibracion Java: montaje distinto %.2f°: calibración completa antes de dirigir", Math.toDegrees(moved))); }
            }
        }
        if (!montajeConfirmado && sessionBlocks >= INPUTS_NEEDED && status == 1) montajeConfirmado = true;
    }
    /** roll, pitch, yaw (rad) for the warp; zeros until the first block. */
    public double[] rpy() { return publishedEstimate.copyRpy(); }

    public void update(float[] trans, float[] rot, float[] transStd, float vEgo) { update(trans, rot, transStd, vEgo, null, null); }

    /** One model frame: pose translation (m/s), rotation (rad/s), translation std (m/s), phone speed (m/s),
     *  and, only while big_img comes from the real wide camera, the model's wide_from_device_euler (rad) and std. */
    public void update(float[] trans, float[] rot, float[] transStd, float vEgo, float[] wideEuler, float[] wideStd) {
        // 1.36: the model's own speed came out 0.75x at 12 fps (151 ms pair), so 24 km/h on it meant ~32 real; the car
        // speed (vEgo, CAN or GPS) keeps the 24 km/h, the model's only has to agree roughly.
        boolean straightAndFast = vEgo > MIN_SPEED && trans[0] > 0.7f * MIN_SPEED && Math.abs(rot[2]) < MAX_YAW_RATE;
        if (straightAndFast && vEgo > RODAR_MIN_SPEED) {   // 2.13: rodar del móvil por la gravedad, solo en recta
            float[] g = ai.flow.common.PhoneImu.gravityNow();
            if (g != null) rodar.muestra(RodarGravedad.rodarDeg(g[0], g[1], g[2]));
        }
        double angStd = Math.atan2(transStd[1], trans[0]);
        boolean certain = angStd < MAX_VEL_ANGLE_STD || validBlocks < INPUTS_NEEDED;
        dSeen++; dV = vEgo; dTrans0 = trans[0]; dRot2Deg = (float) Math.toDegrees(rot[2]); dStdDeg = (float) Math.toDegrees(angStd);
        if (!(straightAndFast && certain)) {
            if (Float.isNaN(vEgo)) dNoGps++;
            else if (!(vEgo > MIN_SPEED)) dSlow++;
            else if (!(trans[0] > 0.7f * MIN_SPEED)) dModelSlow++;
            else if (!(Math.abs(rot[2]) < MAX_YAW_RATE)) dTurn++;
            else dUncertain++;
            return;
        }
        dAccepted++; lastAcceptedAtNs = System.nanoTime();
        if (wideEuler != null) wide.add(wideEuler, wideStd);

        double[] observed = {0, -Math.atan2(trans[2], trans[0]), Math.atan2(trans[1], trans[0])};
        double[] newRpy = sanityClip(eulerFromRot(mul(rotFromEuler(rpy), rotFromEuler(observed))));
        for (int k = 0; k < 3; k++)
            rpys[blockIdx][k] = (idx * rpys[blockIdx][k] + (BLOCK_SIZE - idx) * newRpy[k]) / BLOCK_SIZE;
        idx = (idx + 1) % BLOCK_SIZE;
        boolean blockDone = idx == 0;
        if (blockDone) {
            dBlocks++;
            blockIdx++;
            validBlocks = Math.max(blockIdx, validBlocks);
            blockIdx %= INPUTS_WANTED;
            dSessionBlocks = ++sessionBlocks;
            if (sessionBlocks == INPUTS_NEEDED) dropBlocksOfOldMount();
        }
        updateStatus();
        if (blockDone) comprobarMontaje();
        publish();
        avisarNap();
        dIdx = idx; dValidBlocks = validBlocks;
        if (blockDone) save();
    }

    private void updateStatus() {
        int n = 0;
        double[] sum = new double[3], max = {-9, -9, -9}, min = {9, 9, 9};
        for (int b = 0; b < validBlocks; b++) {
            if (b == blockIdx && validBlocks > blockIdx) continue;   // the block being filled is not valid yet
            n++;
            for (int k = 0; k < 3; k++) {
                sum[k] += rpys[b][k]; max[k] = Math.max(max[k], rpys[b][k]); min[k] = Math.min(min[k], rpys[b][k]);
            }
        }
        if (n > 0) {
            double[] mean = {sum[0] / n, sum[1] / n, sum[2] / n};
            if (mean[0] != rpy[0] || mean[1] != rpy[1] || mean[2] != rpy[2]) { rpy = mean; version++; }
        }
        boolean valid = PITCH_LIMITS[0] < rpy[1] && rpy[1] < PITCH_LIMITS[1] && YAW_LIMITS[0] < rpy[2] && rpy[2] < YAW_LIMITS[1];
        status = validBlocks < INPUTS_NEEDED ? 0 : valid ? 1 : 2;
        // Spread too high: the mount was moved. Keep only the latest block, as openpilot does.
        double spread = n > 0 ? Math.max(max[0] - min[0], Math.max(max[1] - min[1], max[2] - min[2])) : 0;
        if (spread > MAX_ALLOWED_SPREAD && status == 1) {
            double[] last = rpys[(blockIdx + INPUTS_WANTED - 1) % INPUTS_WANTED].clone();
            for (double[] r : rpys) System.arraycopy(last, 0, r, 0, 3);
            validBlocks = INPUTS_NEEDED; blockIdx = 0; idx = 0;
            storedBlocks = 0;   // nothing of the old mount left to compare with
            rpy = last; version++;
            dResets++;
        }
    }

    private void dropBlocksOfOldMount() {
        boolean[] fresh = new boolean[INPUTS_WANTED];
        for (int i = 0; i < INPUTS_NEEDED; i++) fresh[(sessionStartIdx + i) % INPUTS_WANTED] = true;
        double[] now = new double[3], before = new double[3];
        int old = 0;
        for (int b = 0; b < INPUTS_WANTED; b++) {
            if (fresh[b]) for (int k = 0; k < 3; k++) now[k] += rpys[b][k] / INPUTS_NEEDED;
            else if (b < storedBlocks) { old++; for (int k = 0; k < 3; k++) before[k] += rpys[b][k]; }
        }
        if (old == 0) return;
        double moved = Math.max(Math.abs(now[1] - before[1] / old), Math.abs(now[2] - before[2] / old));   // pitch, yaw
        if (moved <= REMOUNT_THRESHOLD) return;
        double[][] keep = new double[INPUTS_NEEDED][];
        for (int i = 0; i < INPUTS_NEEDED; i++) keep[i] = rpys[(sessionStartIdx + i) % INPUTS_WANTED].clone();
        for (int i = 0; i < INPUTS_NEEDED; i++) System.arraycopy(keep[i], 0, rpys[i], 0, 3);
        validBlocks = INPUTS_NEEDED; blockIdx = INPUTS_NEEDED % INPUTS_WANTED;
        dRemounts++;
        System.out.println(String.format(java.util.Locale.ROOT,
                "PREXPILOT calibracion Java: soporte movido %.2f°, se descartan %d bloques del montaje anterior", Math.toDegrees(moved), old));
    }

    /** 2.13: el rodar del móvil por la gravedad (RodarGravedad). Solo en lo publicado (imagen del modelo y pantalla):
     *  rpy y los bloques guardados siguen siendo los del movimiento, como antes. */
    final RodarGravedad rodar = new RodarGravedad();
    static final float RODAR_MIN_SPEED = 11f;   // ~40 km/h
    private double rollPublicado = Double.NaN;
    public static volatile float shownRollDeg = Float.NaN, shownRodarDeg = Float.NaN;

    private void publish() {
        double[] pub = rpy.clone();
        pub[0] += rodar.correccionRad();
        if (Double.isNaN(rollPublicado) || Math.abs(pub[0] - rollPublicado) >= Math.toRadians(0.05)) {
            if (!Double.isNaN(rollPublicado)) version++;   // re-enderezar la imagen con el rodar nuevo
            rollPublicado = pub[0];
        } else pub[0] = rollPublicado;
        publishedEstimate = new Estimate(version, validBlocks, status, pub);
        shownPct = Math.min(100, 100 * (validBlocks * BLOCK_SIZE + idx) / (INPUTS_NEEDED * BLOCK_SIZE));
        shownStatus = status;
        shownRodarDeg = (float) rodar.mediaDeg();
        if (validBlocks > 0) {
            shownPitchDeg = (float) Math.toDegrees(pub[1]);
            shownYawDeg = (float) Math.toDegrees(pub[2]);
            shownRollDeg = (float) Math.toDegrees(pub[0]);
            shownRpy = pub.clone();
        }
    }

    private void save() {
        try {
            StringBuilder sb = new StringBuilder().append(validBlocks).append(' ').append(blockIdx).append('\n');
            for (double[] r : rpys) sb.append(r[0]).append(' ').append(r[1]).append(' ').append(r[2]).append('\n');
            sb.append("# rpy ").append(rpy[0]).append(' ').append(rpy[1]).append(' ').append(rpy[2])
              .append(" status ").append(status).append(" guardado ").append(new java.util.Date()).append('\n');
            byte[] bytes = sb.toString().getBytes(StandardCharsets.UTF_8);
            File tmp = new File(file.getPath() + ".tmp");
            Files.write(tmp.toPath(), bytes);
            if (!tmp.renameTo(file)) Files.write(file.toPath(), bytes);
        } catch (Exception e) {
            System.out.println("PREXPILOT calibracion Java: no se pudo guardar: " + e);
        }
    }

    static double[] sanityClip(double[] r) {
        if (Double.isNaN(r[0]) || Double.isNaN(r[1]) || Double.isNaN(r[2])) return new double[3];
        return new double[]{r[0], Math.max(PITCH_LIMITS[0] - .005, Math.min(PITCH_LIMITS[1] + .005, r[1])),
                Math.max(YAW_LIMITS[0] - .005, Math.min(YAW_LIMITS[1] + .005, r[2]))};
    }

    /** openpilot euler2rot: R = Rz(yaw) * Ry(pitch) * Rx(roll). */
    static double[][] rotFromEuler(double[] e) {
        double cr = Math.cos(e[0]), sr = Math.sin(e[0]), cp = Math.cos(e[1]), sp = Math.sin(e[1]), cy = Math.cos(e[2]), sy = Math.sin(e[2]);
        return new double[][]{
                {cy * cp, cy * sp * sr - sy * cr, cy * sp * cr + sy * sr},
                {sy * cp, sy * sp * sr + cy * cr, sy * sp * cr - cy * sr},
                {-sp, cp * sr, cp * cr}};
    }

    static double[] eulerFromRot(double[][] m) {
        return new double[]{Math.atan2(m[2][1], m[2][2]), -Math.asin(Math.max(-1, Math.min(1, m[2][0]))), Math.atan2(m[1][0], m[0][0])};
    }

    static double[][] mul(double[][] a, double[][] b) {
        double[][] c = new double[3][3];
        for (int i = 0; i < 3; i++) for (int j = 0; j < 3; j++) for (int k = 0; k < 3; k++) c[i][j] += a[i][k] * b[k][j];
        return c;
    }
}
