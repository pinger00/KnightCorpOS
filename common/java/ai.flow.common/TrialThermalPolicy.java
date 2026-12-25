package ai.flow.common;
/** Battery guard for unattended trials, in addition to Android protection.
 *  Stepped: instead of pausing outright, the model slows down as the phone warms up and speeds up again as it
 *  cools, with hysteresis so it does not oscillate. Full pause only as a last resort. Level 0 = no cap, 1 = 12
 *  fps, 2 = 10 fps, 3 = 7 fps, 4 = paused. At midday the battery reached 44 °C four times and the model paused
 *  for 3-4 minutes while driving (187 s at 101 km/h). Slowing down earlier and one step lower makes less heat
 *  before that point; the pause temperature itself is unchanged. */
public final class TrialThermalPolicy {
    /** Battery °C to enter each level (index = level) and to leave it downwards (below EXIT). */
    static final double[] ENTER = {Double.NEGATIVE_INFINITY, 40, 42, 43, 44};
    static final double[] EXIT  = {Double.NEGATIVE_INFINITY, 37, 39, 40, 41};
    public static final float[] FPS_CAP = {0f, 12f, 10f, 7f, 0f};
    public static final int PAUSED = 4;
    private int level = PAUSED; // A warm relaunch must not bypass the resume thresholds.

    public int update(double batteryC, int androidThermalStatus) {
        boolean valid = Double.isFinite(batteryC) && batteryC >= -20 && batteryC <= 80;
        int need = 0;
        if (!valid || androidThermalStatus >= 3) need = PAUSED;
        else {
            for (int i = 1; i <= PAUSED; i++) if (batteryC >= ENTER[i]) need = i;
            if (androidThermalStatus >= 2) need = Math.max(need, 3);
        }
        // Step down only while the battery is below the exit threshold of the level being left.
        int l = level;
        while (l > need && batteryC < EXIT[l]) l--;
        level = Math.max(need, l);
        return level;
    }
    public int level() { return level; }
    public boolean paused() { return level == PAUSED; }
    /** 0 = no cap. */
    public float fpsCap() { return FPS_CAP[level]; }
}
