package ai.flow.common;

/** The phone's own GPS speed, for the screen when the simulated car (carState) is not running: during a thermal pause the controls stop and the speed used
 *  to vanish. Also supplies the low-speed pause guard; freshness is mandatory there. */
public final class PhoneSpeed {
    private static volatile float mps = Float.NaN;
    private static volatile long atNs = 0;

    public static void update(float speedMps) { mps = speedMps; atNs = System.nanoTime(); }

    /** Where the phone is, for matching each output row with the road it was on (lane widths measured on the PNOA
     *  orthophoto). Kept with the outputs on the phone and the PC; nothing sends it anywhere. */
    public static final class Fix {
        public final double lat, lon, altitudeM; public final float accuracyM, bearingDeg, speedAccuracy; final long atNs;
        /** 1.06: the fix's GNSS time (UTC ms) and phone clock minus GNSS time at the fix: the phone has no network,
         *  so its clock drifts; this is what lines rows up with Tessie or the CAN without guessing. */
        public final long gnssUtcMs, clockOffsetMs;
        Fix(double lat, double lon, float accuracyM, float bearingDeg, double altitudeM, float speedAccuracy,
            long gnssUtcMs, long clockOffsetMs, long atNs) {
            this.lat = lat; this.lon = lon; this.accuracyM = accuracyM; this.bearingDeg = bearingDeg; this.altitudeM = altitudeM;
            this.speedAccuracy = speedAccuracy; this.gnssUtcMs = gnssUtcMs; this.clockOffsetMs = clockOffsetMs; this.atNs = atNs;
        }
    }
    private static volatile Fix fix = null;

    public static void updatePosition(double lat, double lon, float accuracyM, float bearingDeg, double altitudeM,
                                      float speedAccuracy, long gnssUtcMs, long clockOffsetMs) {
        fix = new Fix(lat, lon, accuracyM, bearingDeg, altitudeM, speedAccuracy, gnssUtcMs, clockOffsetMs, System.nanoTime());
    }

    /** Last position, or null without a fix in the last 3 s. */
    public static Fix position() {
        Fix f = fix;
        return f == null || System.nanoTime() - f.atNs > 3_000_000_000L ? null : f;
    }

    /** Speed in m/s, or NaN without a fix in the last 3 s. */
    public static float mps() {
        return System.nanoTime() - atNs > 3_000_000_000L ? Float.NaN : mps;
    }

    /** Diagnostic age of the last GPS speed update, independent of the speed being usable. */
    public static long ageMs() {
        long at = atNs;
        return at == 0 ? -1 : Math.max(0, (System.nanoTime() - at) / 1_000_000);
    }

    /** Rounded km/h (or mph), or "--" without a fix in the last 3 s. */
    public static String text(boolean metric) {
        if (!Float.isFinite(mps) || System.nanoTime() - atNs > 3_000_000_000L) return "--";
        return Integer.toString(Math.round(mps * (metric ? 3.6f : 2.237f)));
    }
}
