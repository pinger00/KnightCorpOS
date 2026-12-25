package ai.flow.modeld;

import java.util.function.LongSupplier;

/** Experimental raw-vision export candidate. No Android, network, inference or control.
 * The owner must call record before the inference worker reuses its raw array.
 * Token creation precedes work; pause/context changes invalidate outstanding work.
 */
public final class PublishedVisionSnapshot {
    public static final String SCHEMA = "prex-vision1576-0.11.1-v1";
    public static final String CHECKPOINT = "6a7d09ad-bcc9-43bc-916d-29287e60cee2/200";
    public static final int FLOATS = 1576;
    private final String session;
    private long epoch, sequence, activeSinceNs, generation, cameraContext;
    private long lastClockNs = -1;
    private boolean clockFailed;
    private boolean active;
    private Ticket latest;

    public PublishedVisionSnapshot(String session) {
        if (session == null || !session.matches("[A-Za-z0-9_-]{1,80}"))
            throw new IllegalArgumentException("session");
        this.session = session;
    }

    /** Read the clock under the same monitor as record and latest on concurrent callers. */
    public synchronized void activate(LongSupplier clock, long generation, long cameraContext) {
        activate(readTime(clock), generation, cameraContext);
    }

    public synchronized Ticket latest(LongSupplier clock, long budget) {
        return latest(readTime(clock), budget);
    }

    /** Explicit producer activation/requalification, not automatic control rearming. */
    public synchronized void activate(long nowNs, long generation, long cameraContext) {
        nonnegative(nowNs); nonnegative(generation); nonnegative(cameraContext);
        if (!clockOk(nowNs)) throw new IllegalStateException("source clock invalid; new store required");
        epoch = Math.addExact(epoch, 1);
        active = true; activeSinceNs = nowNs;
        this.generation = generation; this.cameraContext = cameraContext;
        latest = null;
    }

    public synchronized void pause() {
        epoch = Math.addExact(epoch, 1); active = false; latest = null;
    }

    public static final class Token {
        private final PublishedVisionSnapshot owner;
        private final long epoch, generation, cameraContext;
        public final int frameId;
        public final long captureNs, observedNs;
        public final boolean wideReal;
        private Token(PublishedVisionSnapshot o, int f, long c, long n, boolean wide, long g, long context) {
            owner = o; epoch = o.epoch; generation = g;
            cameraContext = context; frameId = f; captureNs = c;
            observedNs = n; wideReal = wide;
        }
    }

    public synchronized Token begin(int frameId, long captureNs, long observedNs, boolean wideReal,
                                    long inputGeneration, long inputCameraContext) {
        if (!active || frameId < 0 || captureNs < 0 || observedNs < activeSinceNs
                || inputGeneration != generation || inputCameraContext != cameraContext) return null;
        return new Token(this, frameId, captureNs, observedNs, wideReal, inputGeneration, inputCameraContext);
    }

    public static final class Ticket {
        private final PublishedVisionSnapshot owner;
        private final long epoch;
        private final float[] values;
        public final String session;
        public final long sequence, generation, cameraContext, captureNs, observedNs;
        public final long startedNs, finishedNs, publishedNs;
        public final int frameId;
        public final boolean wideReal;
        private Ticket(PublishedVisionSnapshot o, long seq, Token t, float[] data,
                       long start, long finish, long publish) {
            owner = o; epoch = t.epoch; values = data; session = o.session;
            sequence = seq; generation = t.generation; cameraContext = t.cameraContext;
            captureNs = t.captureNs; observedNs = t.observedNs; frameId = t.frameId;
            wideReal = t.wideReal; startedNs = start; finishedNs = finish; publishedNs = publish;
        }
        public float[] copyValues() { return values.clone(); }
    }

    private static void nonnegative(long value) {
        if (value < 0) throw new IllegalArgumentException("nonnegative time/context required");
    }
    /** Called only under this monitor. A broken source clock cannot rearm on activate. */
    private void failClock() {
        if (clockFailed) return;
        clockFailed = true; active = false; latest = null; epoch = Math.addExact(epoch, 1);
    }
    private boolean clockOk(long now) {
        if (clockFailed) return false;
        if (now < 0 || now < lastClockNs) { failClock(); return false; }
        lastClockNs = now; return true;
    }
    private long readTime(LongSupplier clock) {
        try { return clock.getAsLong(); }
        catch (RuntimeException ex) { failClock(); throw ex; }
    }
    private boolean accepts(Token t, long start, long finish, long publish, long budget) {
        return active && t != null && t.owner == this && t.epoch == epoch
            && t.generation == generation && t.cameraContext == cameraContext
            && t.observedNs >= activeSinceNs && t.observedNs <= start
            && start <= finish && finish <= publish && publish - t.observedNs <= budget
            && (latest == null || (t.captureNs > latest.captureNs && t.observedNs > latest.observedNs));
    }

    /** One private raw copy; do not call concurrently with mutation of raw itself.
     * The clone/finite scan do not hold the store lock. Recheck after copying so
     * cancellation or a newer concurrent completion cannot resurrect this work.
     */
    public boolean record(Token token, float[] raw, long start, long finish, LongSupplier clock, long budget) {
        nonnegative(budget);
        if (clock == null) throw new IllegalArgumentException("clock");
        final long initialNow;
        synchronized (this) {
            if (clockFailed) return false;
            initialNow = readTime(clock);
            if (!clockOk(initialNow) || !accepts(token, start, finish, initialNow, budget)) return false;
        }
        if (raw == null || raw.length != FLOATS) return false;
        float[] owned = raw.clone();
        for (float v : owned) if (!Float.isFinite(v)) return false;
        synchronized (this) {
            long publish = readTime(clock);
            if (!clockOk(publish) || !accepts(token, start, finish, publish, budget)) return false;
            long next = Math.addExact(sequence, 1);
            latest = new Ticket(this, next, token, owned, start, finish, publish);
            sequence = next;
            return true;
        }
    }

    private boolean usable(Ticket t, long now, long budget) {
        return active && t != null && t.owner == this && t.epoch == epoch && latest == t
            && now >= t.publishedNs && now - t.observedNs <= budget;
    }

    public synchronized Ticket latest(long now, long budget) {
        nonnegative(budget);
        return clockOk(now) && usable(latest, now, budget) ? latest : null;
    }

    /** Formatting is caller-side, never on an inference thread by this class.
     * Checks immediately before/after encoding; transport must revalidate at
     * send/receive too. No local API can prevent a pause AFTER it returns bytes.
     */
    public String json(Ticket t, LongSupplier clock, long budget) {
        nonnegative(budget);
        if (clock == null) throw new IllegalArgumentException("clock");
        final long initialNow;
        synchronized (this) {
            if (clockFailed) return null;
            initialNow = readTime(clock);
            if (!clockOk(initialNow) || !usable(t, initialNow, budget)) return null;
        }
        StringBuilder b = new StringBuilder(24000);
        b.append("{\"schema\":\"").append(SCHEMA).append("\",\"checkpoint\":\"").append(CHECKPOINT)
         .append("\",\"session\":\"").append(t.session).append("\",\"sequence\":").append(t.sequence)
         .append(",\"export_epoch\":").append(t.epoch).append(",\"generation\":").append(t.generation)
         .append(",\"camera_context\":").append(t.cameraContext).append(",\"frame_id\":").append(t.frameId)
         .append(",\"capture_ns\":").append(t.captureNs).append(",\"observed_ns\":").append(t.observedNs)
         .append(",\"started_ns\":").append(t.startedNs).append(",\"finished_ns\":").append(t.finishedNs)
         .append(",\"published_ns\":").append(t.publishedNs)
         .append(",\"wide_input\":\"").append(t.wideReal ? "real" : "synthetic")
         .append("\",\"local_clock\":\"java_nanoTime\",\"capture_clock_verified\":false,\"control_ready\":false,\"values\":[");
        for (int i = 0; i < t.values.length; i++) {
            if (i > 0) b.append(',');
            b.append(Float.toString(t.values[i]));
        }
        String encoded = b.append("]}").toString();
        synchronized (this) {
            long finalNow = readTime(clock);
            return clockOk(finalNow) && usable(t, finalNow, budget) ? encoded : null;
        }
    }
}
