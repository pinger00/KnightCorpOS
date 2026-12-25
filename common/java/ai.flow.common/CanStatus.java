package ai.flow.common;

/** What the CAN recorder is doing, for the screen and the logs (PrexPilot 1.19). Written by ai.flow.android.can. */
public final class CanStatus {
    private CanStatus() {}

    private static volatile String state = "apagado", detail = "", file = "";
    private static volatile long frames, lastFrameNs, voltageMv;

    public static void set(String s, String d) { state = s; detail = d == null ? "" : d; }
    public static void startFile(String name) { file = name; state = "grabando"; detail = name; }
    public static void frames(int n, long nowNs) { frames += n; lastFrameNs = nowNs; }
    public static void voltage(long mv) { voltageMv = mv; }
    /** Tramas CAN en los últimos 3 s (aviso de «móvil sin carga»). */
    public static boolean framesRecent() { return lastFrameNs != 0 && System.nanoTime() - lastFrameNs < 3_000_000_000L; }

    // The car's own speed (ESP_B 0x155, ESP_vehicleSpeed), so the parked pause does not depend on the GPS, which
    // comes and goes when stopped (never paused in a 23 min stop).
    private static volatile float carMps = Float.NaN;
    private static volatile long carAtNs;
    public static void carSpeed(float mps, long nowNs) { carMps = mps; carAtNs = nowNs; }
    /** Car speed in m/s from the CAN, or NaN without a frame in the last second. */
    public static float carSpeedMps() { return System.nanoTime() - carAtNs > 1_000_000_000L ? Float.NaN : carMps; }

    // The indicator (GTW_carState 0x318, byte 7: left bits 2-3, right bits 4-5; both at once = hazard lights,
    // ignored). It only asks the black box for a window around each lane change at speed, to test the lane-change
    // desire offline on real inputs. Nothing reaches the model.
    static final long QUIET_NS = 2_000_000_000L, ONSET_TTL_NS = 10_000_000_000L;   // 1.36: 10 s, a window written later (+2 s, 13 s long) would miss the onset
    static final float MIN_ONSET_MPS = 50 / 3.6f;
    private static long lastOnNs = Long.MIN_VALUE / 2, onsetNs = -1;
    private static char onsetSide;
    public static synchronized void indicator(int left, int right, long nowNs) {
        int s = (left > 0 ? 1 : 0) | (right > 0 ? 2 : 0);
        if (s == 0) return;
        boolean rising = nowNs - lastOnNs > QUIET_NS;      // the lamp flashes: off for <1 s inside one use
        lastOnNs = nowNs;
        if (!rising || s == 3 || onsetNs >= 0) return;
        float v = carMps;
        if (!(v >= MIN_ONSET_MPS) || nowNs - carAtNs > 1_000_000_000L) return;
        onsetNs = nowNs; onsetSide = s == 1 ? 'I' : 'D';
    }
    /** 'I'/'D' once the onset of an indicator at >=50 km/h is at least minAgeNs old, else 0. Kept until
     *  clearIndicatorOnset() or the TTL (1.36: was consumed here even when the black box refused the window). */
    public static synchronized char peekIndicatorOnset(long minAgeNs, long nowNs) {
        if (onsetNs < 0) return 0;
        long age = nowNs - onsetNs;
        if (age > ONSET_TTL_NS) { onsetNs = -1; return 0; }
        return age < minAgeNs ? 0 : onsetSide;
    }
    public static synchronized void clearIndicatorOnset() { onsetNs = -1; }

    // The wheel angle NAP itself reads (EPAS_sysStatus 0x370 EPAS_internalSAS, + = right, 0.1°, offset -819.2),
    // and whether an indicator was on in the last second (the lamp flashes).
    private static volatile float steerDeg = Float.NaN;
    private static volatile long steerAtNs;
    public static void steering(byte[] d, long nowNs) {
        steerDeg = (float) ((((d[4] & 63) << 8) | (d[5] & 255)) * .1 - 819.200012); steerAtNs = nowNs; }
    /** Wheel angle in degrees (+ = right), NaN without a 0x370 frame in the last 0.5 s. */
    public static float steeringDeg() { return System.nanoTime() - steerAtNs > 500_000_000L ? Float.NaN : steerDeg; }
    public static long carSpeedAgeNs(long nowNs) { return nowNs - carAtNs; }
    public static long steeringAgeNs(long nowNs) { return nowNs - steerAtNs; }
    public static synchronized boolean indicatorRecent(long nowNs) { return nowNs - lastOnNs < 1_000_000_000L; }

    public static String state() { return state; }
    public static long frames() { return frames; }

    /** Short text for the screen: «CAN grabando 12,1 V», «CAN esperando», … empty when it is off. */
    public static String text() {
        String s = state;
        if ("apagado".equals(s)) return "";
        if ("grabando".equals(s)) {
            boolean fresh = System.nanoTime() - lastFrameNs < 2_000_000_000L;
            return "CAN " + (fresh ? "grabando" : "sin tramas") + (voltageMv > 0 ? String.format(java.util.Locale.ROOT, " %.1f V", voltageMv / 1000.0) : "");
        }
        return "CAN " + s;
    }

    /** What to show at a glance, so a failure says why («sin panda», «permiso», ...; at most 9 letters, the side menu
     * box is narrow). */
    public static String shortText() {
        String s = state;
        switch (s) {
            case "grabando": return System.nanoTime() - lastFrameNs < 2_000_000_000L ? "ok" : "sin datos";
            case "esperando": return detail.contains("más de una") ? "2 pandas" : "sin panda";
            case "permiso": return "permiso";
            case "sin tramas": return "sin datos";
            case "reconectando": return "reconecta";
            default: return s;   // apagado, parado
        }
    }

    public static String detail() { return state + ": " + detail + (file.isEmpty() ? "" : " [" + file + "]") + ", tramas " + frames; }
}
