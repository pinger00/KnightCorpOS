package ai.flow.common.nap;

/**
 * NAP's paramsd (openpilot 0.11.1, selfdrive/locationd/paramsd.py VehicleParamsLearner) in Java.
 *
 * A car needs up to ±0.4–1.2° of steering wheel beyond what the vehicle model says (crossfall/wind: it changes side
 * with the direction of travel). Real NAP learns that with paramsd (angleOffsetDeg, roll) and latcontrol_angle adds
 * it to the wheel; with angleOffset = roll = 0 the model would have to make up for it with 0.3–0.6 m of lateral error.
 *
 * Same Kalman (CarKalmanGen, generated from NAP's car.cpp), same observations in the same order, same clipping and
 * validity as handle_log/get_msg. Inputs are what paramsd reads from carState and livePose, already in the road frame
 * (the phone gives the yaw rate about the vertical; liveCalibration's rotation is applied before, as PoseCalibrator
 * does). Checked against the Python with evals/nap-control/NapParamsTest.
 * */
public final class NapParams {
    // CarKalman.States
    static final int STIFFNESS = 0, STEER_RATIO = 1, ANGLE_OFFSET = 2, ANGLE_OFFSET_FAST = 3, VEL_X = 4, VEL_Y = 5,
            YAW_RATE = 6, STEER_ANGLE = 7, ROAD_ROLL = 8, N = 9;
    // ObservationKind
    static final int ROAD_FRAME_YAW_RATE = 25, STEER_ANGLE_OBS = 26, ANGLE_OFFSET_FAST_OBS = 27, STIFFNESS_OBS = 28,
            STEER_RATIO_OBS = 29, ROAD_FRAME_X_SPEED = 30, ROAD_ROLL_OBS = 31;

    static final double DT_MDL = 0.05;
    static final double MAX_ANGLE_OFFSET_DELTA = 20 * DT_MDL;
    static final double ROLL_MAX_DELTA = Math.toRadians(20.0) * DT_MDL;
    static final double ROLL_MIN = Math.toRadians(-10), ROLL_MAX = Math.toRadians(10), ROLL_LOWERED_MAX = Math.toRadians(8);
    static final double ROLL_STD_MAX = Math.toRadians(1.5);
    static final double LATERAL_ACC_SENSOR_THRESHOLD = 4.0, OFFSET_MAX = 10.0, OFFSET_LOWERED_MAX = 8.0;
    static final double MIN_ACTIVE_SPEED = 1.0, LOW_ACTIVE_SPEED = 10.0;

    static final double[] INITIAL_X = {1.0, 15.0, 0.0, 0.0, 10.0, 0.0, 0.0, 0.0, 0.0};
    static final double[] Q_DIAG = {
            Math.pow(.05 / 100, 2), Math.pow(.01, 2), Math.pow(Math.toRadians(0.02), 2), Math.pow(Math.toRadians(0.25), 2),
            Math.pow(.1, 2), Math.pow(.01, 2), Math.pow(Math.toRadians(0.1), 2), Math.pow(Math.toRadians(0.1), 2),
            Math.pow(Math.toRadians(1), 2)};
    static final double R_STEER_ANGLE = Math.pow(Math.toRadians(0.05), 2), R_ANGLE_OFFSET_FAST = Math.pow(Math.toRadians(10.0), 2),
            R_STEER_RATIO = Math.pow(5.0, 2), R_STIFFNESS = Math.pow(0.5, 2), R_X_SPEED = Math.pow(0.1, 2);

    final CarKalmanGen gen = new CarKalmanGen();
    final double[] x = new double[N], x0 = new double[N];
    final double[][] P = new double[N][N];
    double filterTime = Double.NaN;
    final double minSr, maxSr;

    double observedSpeed, observedYawRate, observedRoll;
    boolean active, avgOffsetValid = true, totalOffsetValid = true, rollValid = true;
    /** PrexPilot aprende solo por encima de esta velocidad y con el CAN vivo. Por defecto como
     *  NAP (MIN_ACTIVE_SPEED, siempre fresco) para las pruebas de paridad; NapLoop sube a LOW_ACTIVE_SPEED. En el P30, con
     *  el giro del móvil, una maniobra a 1–5 m/s llevó el desvío a +13° (media +5°) y un CAN congelado a −72°. */
    public double minLearnSpeed = MIN_ACTIVE_SPEED;
    public boolean inputsFresh = true;
    double angleOffset, avgAngleOffset, roll;

    // liveParameters, as get_msg leaves them
    public double steerRatio, stiffnessFactor, angleOffsetDeg, angleOffsetAverageDeg, rollRad;
    public boolean valid, sensorValid;
    public double angleOffsetFastStd, angleOffsetAverageStd, steerRatioStd, stiffnessFactorStd;

    /** CarParams of the pre-AP S (float32 as paramsd reads them) and the starting values paramsd would retrieve. */
    public NapParams(double cpSteerRatio, double steerRatio, double stiffnessFactor, double angleOffsetRad) {
        gen.mass = 2236.0; gen.rotational_inertia = 4595.36865234375; gen.center_to_front = 1.4800000190734863;
        gen.center_to_rear = 2.9600000381469727 - 1.4800000190734863;
        gen.stiffness_front = 244897.0625; gen.stiffness_rear = 387132.34375;
        System.arraycopy(INITIAL_X, 0, x0, 0, N);
        x0[STEER_RATIO] = steerRatio; x0[STIFFNESS] = stiffnessFactor; x0[ANGLE_OFFSET] = angleOffsetRad;
        minSr = 0.5 * cpSteerRatio; maxSr = 2.0 * cpSteerRatio;
        reset(Double.NaN);
        publish();
    }

    /** Olvidar lo aprendido y empezar como de fábrica (relación de CarParams, rigidez 1, desvío 0). */
    public void olvidar(double cpSteerRatio) {
        x0[STEER_RATIO] = cpSteerRatio; x0[STIFFNESS] = 1.0; x0[ANGLE_OFFSET] = 0.0;
        reset(Double.NaN);
        publish();
    }

    /** 2.14: volver a unos valores conocidos (relación y desvío), rigidez 1, como al cargar el fichero guardado. */
    public void restaurar(double steerRatio, double offsetDeg) {
        x0[STEER_RATIO] = steerRatio; x0[STIFFNESS] = 1.0; x0[ANGLE_OFFSET] = Math.toRadians(offsetDeg);
        reset(Double.NaN);
        publish();
    }

    public void reset(double t) {
        System.arraycopy(x0, 0, x, 0, N);
        for (int i = 0; i < N; i++) { java.util.Arrays.fill(P[i], 0); P[i][i] = Q_DIAG[i]; }
        filterTime = t;
        angleOffset = Math.toDegrees(x0[ANGLE_OFFSET]); roll = 0.0; active = false;
        avgAngleOffset = angleOffset;
    }

    /** livePose: yaw rate in the road frame (rad/s, left positive) and its std; roll (rad) and std; flags as locationd sets them. */
    public void livePose(double t, double yawRate, double yawRateStd, boolean yawRateValid, double localizerRoll,
                         double localizerRollStd, boolean sensorsOK, boolean posenetOK) {
        boolean ok = yawRateValid && 0 < yawRateStd && yawRateStd < 10 && Math.abs(yawRate) < 1;
        if (!ok) { yawRate = 0.0; yawRateStd = Math.toRadians(10.0); }
        observedYawRate = yawRate;

        if (Double.isNaN(localizerRollStd)) localizerRollStd = Math.toRadians(1);
        boolean rollOk = localizerRollStd < ROLL_STD_MAX && ROLL_MIN < localizerRoll && localizerRoll < ROLL_MAX && sensorsOK;
        double r, rStd;
        if (rollOk) { r = localizerRoll; rStd = 2 * localizerRollStd; }
        else { r = 0.0; rStd = Math.toRadians(10.0); }
        observedRoll = clip(r, observedRoll - ROLL_MAX_DELTA, observedRoll + ROLL_MAX_DELTA);

        if (active) {
            if (posenetOK) {
                observe(t, ROAD_FRAME_YAW_RATE, -observedYawRate, yawRateStd * yawRateStd);
                observe(t, ROAD_ROLL_OBS, observedRoll, rStd * rStd);
            }
            observe(t, ANGLE_OFFSET_FAST_OBS, 0, R_ANGLE_OFFSET_FAST);
            double stiffness = x[STIFFNESS], sr = x[STEER_RATIO];
            observe(t, STIFFNESS_OBS, stiffness, R_STIFFNESS);
            observe(t, STEER_RATIO_OBS, sr, R_STEER_RATIO);
        }
        afterLog(t);
    }

    /** carState: steeringAngleDeg (NAP's sign, + = left) and vEgo, float32 as they travel in capnp. */
    public void carState(double t, float steeringAngleDeg, float vEgo) {
        boolean inLinearRegion = Math.abs(steeringAngleDeg) < 45;
        observedSpeed = vEgo;
        active = observedSpeed > Math.max(MIN_ACTIVE_SPEED, minLearnSpeed) && inLinearRegion && inputsFresh;
        if (active) {
            observe(t, STEER_ANGLE_OBS, Math.toRadians(steeringAngleDeg), R_STEER_ANGLE);
            observe(t, ROAD_FRAME_X_SPEED, observedSpeed, R_X_SPEED);
        }
        afterLog(t);
    }

    private void afterLog(double t) {
        if (!active) filterTime = t;   // set_filter_time + reset_rewind: uncertainty does not grow while stopped
    }

    /** get_msg after each livePose: clipping, validity and the liveParameters fields. valid = sm.all_checks(). */
    public void publish() {
        boolean finite = true;
        for (double v : x) finite &= Double.isFinite(v);
        if (!finite) reset(filterTime);
        avgAngleOffset = clip(Math.toDegrees(x[ANGLE_OFFSET]), avgAngleOffset - MAX_ANGLE_OFFSET_DELTA, avgAngleOffset + MAX_ANGLE_OFFSET_DELTA);
        angleOffset = clip(Math.toDegrees(x[ANGLE_OFFSET] + x[ANGLE_OFFSET_FAST]), angleOffset - MAX_ANGLE_OFFSET_DELTA, angleOffset + MAX_ANGLE_OFFSET_DELTA);
        roll = clip(x[ROAD_ROLL], roll - ROLL_MAX_DELTA, roll + ROLL_MAX_DELTA);
        double rollStd = Math.sqrt(P[ROAD_ROLL][ROAD_ROLL]);
        if (active && observedSpeed > LOW_ACTIVE_SPEED)
            sensorValid = Math.abs(observedSpeed * (x[YAW_RATE] + observedYawRate)) < LATERAL_ACC_SENSOR_THRESHOLD;
        else sensorValid = true;
        avgOffsetValid = hysteresis(avgOffsetValid, avgAngleOffset, OFFSET_MAX, OFFSET_LOWERED_MAX);
        totalOffsetValid = hysteresis(totalOffsetValid, angleOffset, OFFSET_MAX, OFFSET_LOWERED_MAX);
        rollValid = hysteresis(rollValid, roll, ROLL_MAX, ROLL_LOWERED_MAX);
        // capnp Float32, as controlsd reads them
        steerRatio = (float) x[STEER_RATIO]; stiffnessFactor = (float) x[STIFFNESS];
        rollRad = (float) roll; angleOffsetAverageDeg = (float) avgAngleOffset; angleOffsetDeg = (float) angleOffset;
        boolean srValid = minSr <= steerRatio && steerRatio <= maxSr, sfValid = 0.2 <= stiffnessFactor && stiffnessFactor <= 5.0;
        valid = avgOffsetValid && totalOffsetValid && rollValid && rollStd < ROLL_STD_MAX && sfValid && srValid;
        steerRatioStd = Math.sqrt(P[STEER_RATIO][STEER_RATIO]); stiffnessFactorStd = Math.sqrt(P[STIFFNESS][STIFFNESS]);
        angleOffsetAverageStd = Math.sqrt(P[ANGLE_OFFSET][ANGLE_OFFSET]); angleOffsetFastStd = Math.sqrt(P[ANGLE_OFFSET_FAST][ANGLE_OFFSET_FAST]);
    }

    static boolean hysteresis(boolean current, double val, double threshold, double lowered) {
        return current ? Math.abs(val) < threshold : Math.abs(val) < lowered;
    }

    // ---- rednose EKF_sym: predict_and_update_batch with one scalar observation, no rewind (inputs arrive in order) ----
    final double[] nx = new double[N], Fflat = new double[N * N], hx = new double[1], Hrow = new double[N],
            Hmod = new double[N * N], dx = new double[N], xNew = new double[N];
    final double[][] F = new double[N][N], T1 = new double[N][N], T2 = new double[N][N];

    void observe(double t, int kind, double z, double R) {
        if (Double.isNaN(filterTime)) filterTime = t;
        double dt = t - filterTime;
        if (dt < 0) return;   // NAP would rewind; in-order feeding never gets here
        predict(dt);
        filterTime = t;
        update(kind, z, R);
    }

    void predict(double dt) {
        gen.f_fun(x, dt, nx);
        gen.F_fun(x, dt, Fflat);
        for (int i = 0; i < N; i++) for (int j = 0; j < N; j++) F[i][j] = Fflat[i * N + j];
        mul(F, P, T1); mulT(T1, F, T2);     // F P F^T
        for (int i = 0; i < N; i++) for (int j = 0; j < N; j++) P[i][j] = T2[i][j] + (i == j ? dt * Q_DIAG[i] : 0.0);
        System.arraycopy(nx, 0, x, 0, N);
    }

    void update(int kind, double z, double R) {
        double[] H = new double[N];
        switch (kind) {
            case ROAD_FRAME_YAW_RATE: gen.h_25(x, null, hx); gen.H_25(x, null, H); break;
            case STEER_ANGLE_OBS: gen.h_26(x, null, hx); gen.H_26(x, null, H); break;
            case ANGLE_OFFSET_FAST_OBS: gen.h_27(x, null, hx); gen.H_27(x, null, H); break;
            case STIFFNESS_OBS: gen.h_28(x, null, hx); gen.H_28(x, null, H); break;
            case STEER_RATIO_OBS: gen.h_29(x, null, hx); gen.H_29(x, null, H); break;
            case ROAD_FRAME_X_SPEED: gen.h_30(x, null, hx); gen.H_30(x, null, H); break;
            case ROAD_ROLL_OBS: gen.h_31(x, null, hx); gen.H_31(x, null, H); break;
            default: throw new IllegalArgumentException("kind " + kind);
        }
        double y = z - hx[0];
        gen.H_mod_fun(x, Hmod);
        // H_err = H * H_mod (1 x N)
        for (int j = 0; j < N; j++) { double s = 0; for (int k = 0; k < N; k++) s += H[k] * Hmod[k * N + j]; Hrow[j] = s; }
        // S = H_err P H_err^T + R (scalar); K = P H_err^T / S
        double[] PHt = new double[N];
        for (int i = 0; i < N; i++) { double s = 0; for (int k = 0; k < N; k++) s += P[i][k] * Hrow[k]; PHt[i] = s; }
        double S = 0; for (int k = 0; k < N; k++) S += Hrow[k] * PHt[k];
        S += R;
        // KT = S^-1 (H_err P^T): row vector; P symmetric in practice but use P^T as Eigen does
        double[] K = new double[N];
        for (int j = 0; j < N; j++) { double s = 0; for (int k = 0; k < N; k++) s += Hrow[k] * P[j][k]; K[j] = s / S; }
        for (int i = 0; i < N; i++) dx[i] = K[i] * y;
        gen.err_fun(x, dx, xNew);
        // P = (I - K H) P (I - K H)^T + K R K^T
        for (int i = 0; i < N; i++) for (int j = 0; j < N; j++) T1[i][j] = (i == j ? 1.0 : 0.0) - K[i] * Hrow[j];
        mul(T1, P, T2); mulT(T2, T1, F);
        for (int i = 0; i < N; i++) for (int j = 0; j < N; j++) P[i][j] = F[i][j] + K[i] * R * K[j];
        System.arraycopy(xNew, 0, x, 0, N);
    }

    static void mul(double[][] a, double[][] b, double[][] out) {
        for (int i = 0; i < N; i++) for (int j = 0; j < N; j++) { double s = 0; for (int k = 0; k < N; k++) s += a[i][k] * b[k][j]; out[i][j] = s; }
    }
    static void mulT(double[][] a, double[][] b, double[][] out) {   // a * b^T
        for (int i = 0; i < N; i++) for (int j = 0; j < N; j++) { double s = 0; for (int k = 0; k < N; k++) s += a[i][k] * b[j][k]; out[i][j] = s; }
    }
    static double clip(double v, double lo, double hi) { return Math.min(Math.max(v, lo), hi); }
}
