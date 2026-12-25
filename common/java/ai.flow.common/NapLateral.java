package ai.flow.common;

/**
 * NAP's steering chain, from a model plan to the wheel angle controlsd would ask for. SHADOW ONLY: it computes and
 * returns numbers; nothing here touches the CAN, the panda or any actuator.
 *
 * Line-for-line port of NAP e99f4dc (openpilot 0.11.1), checked against the Python with recorded trips
 * (evals/nap-lateral/run.sh):
 *  - selfdrive/modeld/modeld.py get_action_from_model, lateral half (LAT_SMOOTH_SECONDS 0, MIN_LAT_CONTROL_SPEED 0.3)
 *  - selfdrive/controls/lib/drive_helpers.py get_curvature_from_plan, curv_from_psis, clip_curvature
 *  - Opendbc vehicle_model.py get_steer_from_curvature for TESLA_MODEL_S_PREAP (wheelbase 2.96, slip factor below,
 *    chi 0) as latcontrol_angle uses it, with liveParameters (steerRatio, stiffness, angleOffsetDeg, roll) from
 *    setLiveParameters (NapParams = paramsd). Without it, NAP before learning (offset 0, roll 0). The angle uses
 *    the EPAS sign: + = right (NAP's own angle is + = left; this returns minus that).
 * */
public final class NapLateral {
    public static final int IDX_N = 33, PLAN_WIDTH = 15;
    static final int YAW = 11, YAW_RATE = 14;              // Plan.T_FROM_CURRENT_EULER[2], Plan.ORIENTATION_RATE[2]
    public static final double LAT_ACTION_T = 0.35;        // NAP at start: lagd 0.1 + 0.2 steer delay, + DT_MDL 0.05
    static final double MIN_LAT_CONTROL_SPEED = 0.3, MIN_SPEED = 1.0, DT_CTRL = 0.01;
    static final double MAX_LATERAL_JERK = 5.0, MAX_LATERAL_ACCEL_NO_ROLL = 3.0, MAX_CURVATURE = 0.2;
    static final double WHEELBASE = 2.9600000381469727;      // float32 in CarParams, as NAP reads it
    static final double SLIP_FACTOR = -0.0005666493436310427; // calc_slip_factor(VehicleModel(CP)) for the pre-AP S
    static final double[] T_IDXS = new double[IDX_N];
    static { for (int i = 0; i < IDX_N; i++) T_IDXS[i] = 10.0 * Math.pow(i / 32.0, 2); }

    private double steerRatio;
    // liveParameters (paramsd port NapParams): stiffness, angle offset and road roll as controlsd uses them. Defaults = NAP
    // before learning (steerRatio from CarParams, stiffness 1, offset 0, roll 0), which is what the parity tests use.
    private double stiffness = 1.0, angleOffsetDeg = 0.0, roll = 0.0;
    static final double G = 9.81;   // opendbc ACCELERATION_DUE_TO_GRAVITY
    private double desired;      // previous action's desiredCurvature (modeld)
    private double curvature;    // controlsd's last clipped curvature
    private boolean clipped;

    /** steerRatio goes through CarParams (capnp Float32) in NAP, so 13.3 is used as 13.300000190734863. */
    public NapLateral(double steerRatio) { this.steerRatio = (float) steerRatio; }

    public void reset() { desired = 0; curvature = 0; clipped = false; }

    /** controlsd: VM.update_params(stiffnessFactor, steerRatio) and lp.angleOffsetDeg / lp.roll for this cycle
     *  (liveParameters fields are capnp Float32). */
    public void setLiveParameters(double steerRatio, double stiffnessFactor, double angleOffsetDeg, double roll) {
        this.steerRatio = Math.max(steerRatio, 0.1); this.stiffness = Math.max(stiffnessFactor, 0.1);
        this.angleOffsetDeg = angleOffsetDeg; this.roll = roll;
    }

    /** modeld: a new plan (33 x 15 means, row-major, as the policy outputs them) at speed vEgo; returns desiredCurvature. */
    public double plan(float[] means, int offset, double vEgo) {
        double[] yaws = new double[IDX_N];
        for (int i = 0; i < IDX_N; i++) yaws[i] = means[offset + i * PLAN_WIDTH + YAW];
        double yawRate = means[offset + YAW_RATE];
        double c = curvatureFromPlan(yaws, yawRate, vEgo, LAT_ACTION_T);
        // smooth_value with tau 0: alpha 1, so 1 * c + 0 * prev. The result goes into modelV2.action, a capnp
        // Float32: NAP's controlsd (and the next plan's prev_action) see it rounded to float.
        if (vEgo > MIN_LAT_CONTROL_SPEED) desired = (float) (1.0 * c + (1 - 1.0) * desired);
        return desired;
    }

    /** openpilot 1.0 (Scarab): el modelo da la aceleración lateral; curvatura = a / max(2,5, v)². */
    public double accion(float accelLat, double vEgo) {
        double u = Math.max(2.5, vEgo);
        if (vEgo > MIN_LAT_CONTROL_SPEED) desired = (float) (accelLat / (u * u));
        return desired;
    }

    /** controlsd: `steps` cycles of 10 ms on the latest desiredCurvature; returns the wheel angle, + = right. */
    public double step(double vEgo, int steps) {
        for (int i = 0, n = Math.max(1, Math.min(steps, 100)); i < n; i++) clip(vEgo, desired);
        return -Math.toDegrees(steerFromCurvature(-curvature, vEgo));
    }

    /** controlsd ticks that ran on the previous plan before the new one arrived (0 allowed). */
    public void hold(double vEgo, int ticks) {
        for (int i = 0, n = Math.min(ticks, 99); i < n; i++) clip(vEgo, desired);
    }

    /** Controlsd + latcontrol_angle, UN ciclo de 10 ms, para conducir. Entradas como las ve controlsd (carState en
     *  capnp: vEgo y steeringAngleDeg en float32, + = izquierda, el signo de NAP). Devuelve
     *  actuators.steeringAngleDeg de NAP (+ = izquierda, float32 como viaja en carControl).
     *  - self.curvature = -VM.calc_curvature(radians(steeringAngleDeg - lp.angleOffsetDeg), vEgo, lp.roll)
     *  - new_desired = model desiredCurvature si latActive, si no la curvatura medida (así al enganchar no hay salto)
     *  - clip_curvature(roll) y, activo, degrees(get_steer_from_curvature(-desired, vEgo, roll)) + angleOffsetDeg;
     *    inactivo, el volante. lp = setLiveParameters (por defecto NAP antes de aprender). */
    public double controlsTick(boolean latActive, float vEgo, float steeringAngleDeg) {
        double sa = Math.toRadians(steeringAngleDeg - angleOffsetDeg);
        double measured = -(curvatureFactor(vEgo) * sa / steerRatio + rollCompensation(roll, vEgo));
        clip(vEgo, latActive ? desired : measured);
        if (!latActive) return steeringAngleDeg;
        return (float) (Math.toDegrees(steerFromCurvature(-curvature, vEgo)) + angleOffsetDeg);
    }

    /** vehicle_model.calc_slip_factor with the learned stiffness: cF and cR scale together, so the slip factor scales by 1/k. */
    double slipFactor() { return stiffness == 1.0 ? SLIP_FACTOR : SLIP_FACTOR / stiffness; }

    double curvatureFactor(double u) { return (1. - 0.0) / (1. - slipFactor() * u * u) / WHEELBASE; }

    /** vehicle_model.roll_compensation. */
    double rollCompensation(double roll, double u) {
        double sf = slipFactor();
        return Math.abs(sf) < 1e-6 ? 0 : (G * roll) / ((1 / sf) - u * u);
    }

    /** Reproducción: fija la desiredCurvature del modelo (float32, como llega en modelV2.action). */
    public void setDesired(double d) { desired = (float) d; }

    public double desiredCurvature() { return desired; }
    public double curvature() { return curvature; }
    /** Whether the last clip hit the 3.0 m/s² (or max curvature) limit. */
    public boolean limited() { return clipped; }

    static double curvatureFromPlan(double[] yaws, double yawRate, double vEgo, double actionT) {
        double psiTarget = interp(actionT, T_IDXS, yaws);
        double v = Math.max(vEgo, MIN_SPEED);
        double fromPsi = psiTarget / (v * actionT);
        return 2 * fromPsi - yawRate / v;
    }

    private void clip(double vEgo, double target) {
        double v = Math.max(vEgo, MIN_SPEED);
        double rate = MAX_LATERAL_JERK / (v * v);
        double c = clamp(target, curvature - rate * DT_CTRL, curvature + rate * DT_CTRL);
        double rollComp = roll * G;
        double lo = (-MAX_LATERAL_ACCEL_NO_ROLL + rollComp) / (v * v), hi = (MAX_LATERAL_ACCEL_NO_ROLL + rollComp) / (v * v);
        double a = clamp(c, lo, hi);
        double b = clamp(a, -MAX_CURVATURE, MAX_CURVATURE);
        clipped = a != c || b != a;
        curvature = b;
    }

    double steerFromCurvature(double curv, double u) {
        return (curv - rollCompensation(roll, u)) * steerRatio * 1.0 / curvatureFactor(u);
    }

    /** np.clip(x, lo, hi) = min(max(x, lo), hi). */
    static double clamp(double x, double lo, double hi) { return Math.min(Math.max(x, lo), hi); }

    /** np.interp for an increasing grid, clamping outside it. */
    static double interp(double x, double[] xp, double[] fp) {
        int n = xp.length;
        if (x <= xp[0]) return fp[0];
        if (x >= xp[n - 1]) return fp[n - 1];
        int j = 1;
        while (xp[j] < x) j++;
        if (x == xp[j]) return fp[j];
        double slope = (fp[j] - fp[j - 1]) / (xp[j] - xp[j - 1]);
        return slope * (x - xp[j - 1]) + fp[j - 1];
    }
}
