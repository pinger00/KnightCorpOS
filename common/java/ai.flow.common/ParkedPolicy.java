package ai.flow.common;

/** Low-speed cooling pause; GPS speed alone does not prove the car is parked.
 * Enter only after continuous recent low-speed observations. Unknown speed cannot start a pause.
 * Once paused, unknown speed preserves the pause; fresh movement resumes it. Thermal guards are independent.
 * 1.32: a short gap in the speed (GPS dropping out while stopped, up to UNKNOWN_GRACE_MS) no longer restarts the
 * count; a longer one still does. Unknown speed still never counts as slow by itself.
 */
public final class ParkedPolicy {
    public static final long PAUSE_AFTER_MS = 180_000, MAX_SAMPLE_GAP_MS = 10_000, UNKNOWN_GRACE_MS = 30_000;
    public static final float SLOW_MPS = 3f / 3.6f, RESUME_MPS = SLOW_MPS;
    private boolean paused;
    private long slowSinceMs = -1, lastSampleMs = -1, lastKnownMs = -1;

    /** NaN/infinite/negative speed means unknown. nowMs uses a monotonic clock. */
    public boolean update(float speedMps, long nowMs) {
        boolean brokenTime = nowMs < 0 || (lastSampleMs >= 0 && (nowMs < lastSampleMs || nowMs-lastSampleMs > MAX_SAMPLE_GAP_MS));
        if (brokenTime) { slowSinceMs = -1; lastKnownMs = -1; }
        lastSampleMs = nowMs;
        if (!Float.isFinite(speedMps) || speedMps < 0 || nowMs < 0) {
            if (nowMs < 0 || lastKnownMs < 0 || nowMs - lastKnownMs > UNKNOWN_GRACE_MS) slowSinceMs = -1;
            return paused;
        }
        lastKnownMs = nowMs;
        if (speedMps >= RESUME_MPS) {
            paused = false; slowSinceMs = -1; return false;
        }
        if (slowSinceMs < 0) slowSinceMs = nowMs;
        if (nowMs-slowSinceMs >= PAUSE_AFTER_MS) paused = true;
        return paused;
    }
    public boolean paused() { return paused; }
}
