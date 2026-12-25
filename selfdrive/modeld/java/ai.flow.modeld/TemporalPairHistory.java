package ai.flow.modeld;

import java.util.Map;
import java.util.TreeMap;
import java.util.function.Consumer;

/** Preparation-thread-only bounded ownership of the two crops of one capture.
 * The caller clears on source/epoch/warp change. Query never substitutes a
 * 150/250 ms pair for the requested 200 ms pair. No interpolation or scaling.
 */
public final class TemporalPairHistory {
    public static final long GAP_NS = 200_000_000L, TOLERANCE_NS = 25_000_000L;
    private static final long KEEP_NS = 600_000_000L;
    public static final int MAX_FRAMES = 16;
    public static final class Frame {
        public final long captureNs;
        public final float[] narrow, wide;
        public final boolean support;
        public Frame(long t, float[] n, float[] w, boolean support) {
            if (t < 0 || n == null || w == null || n == w)
                throw new IllegalArgumentException("frame identity");
            captureNs=t; narrow=n; wide=w; this.support=support;
        }
    }
    private final TreeMap<Long,Frame> frames = new TreeMap<>();
    private final Consumer<Frame> release;
    public TemporalPairHistory(Consumer<Frame> release) {
        if (release==null) throw new IllegalArgumentException("recycler");
        this.release=release;
    }
    public void clear() {
        for (Frame f : frames.values()) release.accept(f);
        frames.clear();
    }
    public void trim(long currentNs) {
        while (!frames.isEmpty() && (frames.firstKey()<currentNs-KEEP_NS || frames.size()>MAX_FRAMES))
            release.accept(frames.pollFirstEntry().getValue());
    }
    /** Takes ownership. Support images can arrive out of timestamp order. */
    public void put(Frame f, long currentNs) {
        Frame prior=frames.putIfAbsent(f.captureNs,f);
        if (prior!=null) {
            // Passing the exact same owner twice is a programming error; do not
            // recycle arrays still present in the map.
            if (prior==f || prior.narrow==f.narrow || prior.wide==f.wide)
                throw new IllegalStateException("duplicate array ownership");
            release.accept(f);
        }
        trim(currentNs);
    }
    public Frame previous(long currentNs) {
        if (currentNs<GAP_NS) return null;
        long target=currentNs-GAP_NS;
        Map.Entry<Long,Frame> lo=frames.floorEntry(target), hi=frames.ceilingEntry(target);
        Map.Entry<Long,Frame> best=lo;
        if (best==null || (hi!=null && hi.getKey()-target < target-best.getKey())) best=hi;
        if (best==null || best.getKey()>=currentNs || Math.abs(best.getKey()-target)>TOLERANCE_NS) return null;
        return best.getValue();
    }
    public int size() { return frames.size(); }
}
