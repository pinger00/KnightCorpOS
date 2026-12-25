package ai.flow.common;

import java.nio.ByteBuffer;
import java.util.HashMap;
import java.util.Map;
import java.util.concurrent.locks.StampedLock;

/**
 * Camera frames shared in memory instead of copied through the message bus, with explicit ownership.
 *
 * Each 1.4 MB NV21 frame inside the roadCameraBuffer message would mean ~55 MB/s of garbage and GC stalls of
 * ~1.4 s. The camera writes into one of N fixed direct buffers and publishes only its address.
 *
 * Ownership: the camera writes a slot under its write lock and publishes frameId + capture time with it; a
 * reader that needs the pixels beyond the moment (model preparation, exact event photos) takes a Lease (read
 * lock), checked against the frameId it expects. While a slot is leased the camera cannot rewrite it: if the
 * next slot is busy the camera drops that frame instead of overwriting a reader or blocking.
 * */
public final class FrameRing {
    public static final int N = 8;

    private static final class Slot {
        final StampedLock lock = new StampedLock();
        final ByteBuffer data;
        final long address;
        volatile int frameId = -1;
        volatile long captureNs;
        volatile long sequence;
        Slot(int bytes) { data = ByteBuffer.allocateDirect(bytes); address = BufferUtils.addressFromBuffer(data); }
    }

    private final Slot[] slots = new Slot[N];
    private int next;
    private int writing = -1;
    private long writeStamp;
    private volatile long dropped;
    private long publicationSequence; // single writer; independent of sensor timestamp/frame-id resets

    /** The ring the camera publishes from; readers resolve addresses against it (same process). */
    static volatile FrameRing current;

    public FrameRing(int frameBytes) { this(frameBytes, true); }

    /** register=false: a private ring, not the camera's. */
    public FrameRing(int frameBytes, boolean register) {
        for (int i = 0; i < N; i++) slots[i] = new Slot(frameBytes);
        if (register) current = this;
    }

    /** Named ring shared in the process (the ultra-wide camera: "wide"), separate from the main one. */
    static final java.util.concurrent.ConcurrentHashMap<String, FrameRing> named = new java.util.concurrent.ConcurrentHashMap<>();
    public FrameRing(int frameBytes, String name) {
        for (int i = 0; i < N; i++) slots[i] = new Slot(frameBytes);
        named.put(name, this);
    }
    public static FrameRing named(String name) { return named.get(name); }

    /** False if the buffer addresses could not be read (then the caller keeps copying frames). */
    public boolean usable() {
        for (Slot s : slots) if (s.address == 0) return false;
        return true;
    }

    // ---- camera (single producer) ----

    /** Locks the next slot for writing and returns its buffer, or null if a reader still holds it (drop frame). */
    public volatile long beginCalls, ends, aborts;   // 0.58 diagnosis
    public ByteBuffer beginWrite() {
        beginCalls++;
        // If the next slot is leased, take the next free one: a lease that is never closed must not make the camera
        // drop every frame from then on. Readers find slots by address and history by capture time, so the order of
        // slots does not matter.
        Slot s = null; long stamp = 0; int k = next;
        for (int tries = 0; tries < N; tries++, k = (k + 1) % N) {
            stamp = slots[k].lock.tryWriteLock();
            if (stamp != 0) { s = slots[k]; break; }
        }
        if (s == null) { dropped++; return null; }
        if (k != next) dropped++;   // still counted: a slot was busy
        writing = k; writeStamp = stamp;
        s.frameId = -1;   // not readable as any frame while being written
        s.data.clear();
        return s.data;
    }

    /** Address of the slot being written (valid between beginWrite and endWrite). */
    public long writingAddress() { return writing >= 0 ? slots[writing].address : 0; }

    /** Publishes identity with the pixels and releases the slot. */
    public void endWrite(int frameId, long captureNs) {
        if (writing < 0) return;
        Slot s = slots[writing];
        s.captureNs = captureNs;
        s.sequence = ++publicationSequence;
        s.frameId = frameId;
        s.lock.unlockWrite(writeStamp);
        next = (writing + 1) % N;
        writing = -1;
        ends++;
    }

    /** Releases a slot whose write was abandoned (it stays unreadable). */
    public void abortWrite() {
        if (writing < 0) return;
        slots[writing].lock.unlockWrite(writeStamp);
        writing = -1;
        aborts++;
    }

    public long droppedFrames() { return dropped; }

    /** Diagnosis (0.58): next slot, drops and, per slot, frameId / readers / write lock. */
    public String describe() {
        StringBuilder sb = new StringBuilder("next=" + next + " writing=" + writing + " begin=" + beginCalls + " end=" + ends + " abort=" + aborts + " dropped=" + dropped + " slots=");
        for (Slot sl : slots) sb.append('[').append(sl.frameId).append(" r").append(sl.lock.getReadLockCount())
                .append(sl.lock.isWriteLocked() ? " W" : "").append(']');
        return sb.toString();
    }
    public static FrameRing current() { return current; }

    // ---- readers ----

    /** Exclusive read of one published frame; must be closed (any thread) when the pixels are no longer needed. */
    public static final class Lease implements AutoCloseable {
        private final FrameRing owner;
        private final Slot slot;
        private final long stamp;
        private final java.util.concurrent.atomic.AtomicBoolean closed = new java.util.concurrent.atomic.AtomicBoolean();
        public final int frameId;
        public final long captureNs;
        public final long sequence;
        Lease(FrameRing owner, Slot s, long stamp) { this.owner = owner; slot = s; this.stamp = stamp; frameId = s.frameId; captureNs = s.captureNs; sequence=s.sequence; }
        public FrameRing source() { return owner; }
        /** Historical pixels from this exact ring, never from a replacement camera's global ring.
         * Nonblocking; null is a real history miss. The returned lease has its own lifetime. */
        public Lease previous(long gapNs, long toleranceNs, long notBeforeNs) {
            return previous(gapNs,toleranceNs,notBeforeNs,0);
        }
        /** Sequence boundary also excludes pre-reset images whose timestamps
         * overlap a restarted/regressing capture clock. */
        public Lease previous(long gapNs, long toleranceNs, long notBeforeNs,long notBeforeSequence) {
            if (closed.get()) throw new IllegalStateException("closed lease");
            if (gapNs <= 0 || toleranceNs < 0 || toleranceNs >= gapNs || notBeforeNs < 0 || notBeforeSequence < 0)
                throw new IllegalArgumentException("temporal window");
            if (captureNs < gapNs || notBeforeNs > captureNs) return null;
            long target = captureNs - gapNs, bestError = Long.MAX_VALUE;
            Lease best = null;
            for (Slot s : owner.slots) {
                if (s == slot) continue;
                long stamp = s.lock.tryReadLock();
                if (stamp == 0) continue;
                long t = s.captureNs;
                long error = t >= target ? t-target : target-t;
                if (s.frameId < 0 || s.sequence < notBeforeSequence || s.sequence >= sequence || t < notBeforeNs || t >= captureNs
                        || error > toleranceNs || error >= bestError) {
                    s.lock.unlockRead(stamp);
                    continue;
                }
                if (best != null) best.close();
                best = new Lease(owner, s, stamp);
                bestError = error;
            }
            return best;
        }
        /** The camera's own buffer (duplicate: own position); valid until close(). */
        public ByteBuffer pixels() {
            if (closed.get()) throw new IllegalStateException("closed lease");
            ByteBuffer b = slot.data.duplicate(); b.clear(); return b;
        }
        public boolean isOpen() { return !closed.get(); }
        @Override public void close() { if (closed.compareAndSet(false, true)) slot.lock.unlockRead(stamp); }
    }

    /** Lease of the slot at this address if it holds expectedFrameId (or any published frame when < 0); else null. */
    public static Lease acquire(long address, int expectedFrameId) {
        FrameRing ring = current;
        return ring == null ? null : ring.lease(address, expectedFrameId);
    }

    /** Same as acquire, on this ring. */
    public Lease lease(long address, int expectedFrameId) {
        if (address == 0) return null;
        for (Slot s : slots) {
            if (s.address != address) continue;
            long stamp = s.lock.tryReadLock();
            if (stamp == 0) return null;   // being written right now
            if (s.frameId < 0 || (expectedFrameId >= 0 && s.frameId != expectedFrameId)) { s.lock.unlockRead(stamp); return null; }
            return new Lease(this, s, stamp);
        }
        return null;
    }

    /** Display-only reader (screen): the camera's own buffer for an address, without ownership. */
    public static final class Viewer {
        private final Map<Long, ByteBuffer> views = new HashMap<>();

        public ByteBuffer get(long address, int frameBytes) {
            ByteBuffer b = views.get(address);
            if (b == null) {
                FrameRing ring = current;
                if (ring == null) return null;
                for (Slot s : ring.slots) if (s.address == address) { b = s.data.duplicate(); break; }
                if (b == null) return null;
                views.put(address, b);
            }
            b.clear();
            return b;
        }
    }
}
