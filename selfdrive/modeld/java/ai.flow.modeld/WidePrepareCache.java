package ai.flow.modeld;

import java.util.concurrent.atomic.AtomicLong;
import java.util.function.Consumer;
import java.util.function.IntFunction;
import java.util.function.Supplier;

/**
 * Reuse of the ultra-wide preparation. The ultra-wide arrives at 5 Hz and the model runs at ~16-20 Hz, so most
 * steps would warp and pack the SAME image again. The result is reused only for the same preparer, ring, slot
 * address, frame id, capture time and the same nine matrix floats (bit for bit); anything else prepares anew. The
 * history always gets its own copy: the cached array is private, so the recycler can never hand it out and
 * overwrite it.
 * Not thread-safe for prepare(): one caller (the wide executor). Counters may be read from any thread.
 * */
final class WidePrepareCache {
    private Object owner, ring;
    private long address, captureNs;
    private int frameId;
    private final float[] matrix = new float[9];
    private float[] cached;

    final AtomicLong hits = new AtomicLong(), misses = new AtomicLong(), mismatches = new AtomicLong(),
            missNs = new AtomicLong(), hitNs = new AtomicLong();
    /** Verification mode: on every hit also prepare anew and compare all floats bit for bit (costs the saving). */
    volatile boolean verify;
    volatile boolean disabled;

    float[] prepare(Object owner, Object ring, long address, int frameId, long captureNs, float[] matrix,
                    Supplier<float[]> warp, IntFunction<float[]> obtain, Consumer<float[]> recycle) {
        long t0 = System.nanoTime();
        boolean same = !disabled && cached != null && owner == this.owner && ring == this.ring && ring != null
                && address != 0 && address == this.address && frameId == this.frameId && captureNs == this.captureNs
                && sameBits(matrix, this.matrix);
        if (same) {
            float[] out = obtain.apply(cached.length);
            System.arraycopy(cached, 0, out, 0, cached.length);
            hits.incrementAndGet();
            hitNs.addAndGet(System.nanoTime() - t0);
            if (verify) {
                float[] fresh = warp.get();
                if (!sameBits(fresh, out)) mismatches.incrementAndGet();
                recycle.accept(fresh);
            }
            return out;
        }
        float[] out = warp.get();
        if (cached == null || cached.length != out.length) cached = new float[out.length];
        System.arraycopy(out, 0, cached, 0, out.length);
        this.owner = owner; this.ring = ring; this.address = address; this.frameId = frameId; this.captureNs = captureNs;
        System.arraycopy(matrix, 0, this.matrix, 0, 9);
        misses.incrementAndGet();
        missNs.addAndGet(System.nanoTime() - t0);
        return out;
    }

    /** Forget the cached image (new optics, geometry or epoch). */
    void clear() { cached = null; owner = null; ring = null; address = 0; }

    /** "aciertos/fallos, ms medio por fallo y por acierto, discrepancias" since the last call; resets the counters. */
    String report() {
        long h = hits.getAndSet(0), m = misses.getAndSet(0), hn = hitNs.getAndSet(0), mn = missNs.getAndSet(0);
        return String.format(java.util.Locale.ROOT, "caché amplia %d/%d, %.1f ms fallo, %.2f ms acierto, discrepancias %d%s",
                h, m, m == 0 ? 0 : mn / 1e6 / m, h == 0 ? 0 : hn / 1e6 / h, mismatches.get(), verify ? " (verificando)" : disabled ? " (desactivada)" : "");
    }

    static boolean sameBits(float[] a, float[] b) {
        if (a.length != b.length) return false;
        for (int i = 0; i < a.length; i++) if (Float.floatToRawIntBits(a[i]) != Float.floatToRawIntBits(b[i])) return false;
        return true;
    }
}
