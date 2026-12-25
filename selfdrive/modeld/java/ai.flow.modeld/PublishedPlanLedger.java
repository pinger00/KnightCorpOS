package ai.flow.modeld;

/** Binds UI validity to the exact modelV2 packet carrying its geometry.
 * Bounded metadata only. No inference, timer, transport or actuation. */
public final class PublishedPlanLedger {
    private final Ticket[] ring;
    private int next;
    private long epoch, activeSinceNs;
    private boolean active;
    private long recorded, bound, unbound;

    public PublishedPlanLedger(int capacity) {
        if (capacity < 1) throw new IllegalArgumentException("capacity");
        ring = new Ticket[capacity];
    }

    public synchronized long token() { return epoch; }

    private long clear() {
        epoch = Math.addExact(epoch, 1);
        java.util.Arrays.fill(ring, null);
        next = 0;
        return epoch;
    }

    public synchronized void resume(long nowNs) {
        if (active) return;
        activeSinceNs = nowNs;
        active = true;
        clear();
    }

    public synchronized void pause() { active = false; clear(); }

    /** Never reactivates a concurrent pause. Observations belonging to the new
     * camera context may precede this reset, so the resume cutoff is unchanged. */
    public synchronized long resetContext() { return clear(); }

    public static final class Ticket {
        public final int frameId;
        public final long publicationNs, planCaptureNs, planObservedNs;
        private final long epoch;
        private final PublishedPlanLedger owner;
        private final PlanEpochGate.Plan plan;
        private Ticket(PublishedPlanLedger owner, long epoch, int frameId,
                       long publicationNs, PlanEpochGate.Plan plan) {
            this.owner = owner; this.epoch = epoch; this.frameId = frameId;
            this.publicationNs = publicationNs; this.plan = plan;
            planCaptureNs = plan.captureNs; planObservedNs = plan.observedNs;
        }
    }

    public synchronized void record(long workToken, int frameId, long publicationNs,
                                    PlanEpochGate.Plan plan, boolean wireValid,
                                    long nowNs, long budgetNs) {
        if (budgetNs < 0) throw new IllegalArgumentException("budget");
        if (!active || workToken != epoch || !wireValid || plan == null
                || plan.observedNs < activeSinceNs || publicationNs > nowNs
                || nowNs - publicationNs < 0 || nowNs - publicationNs > budgetNs
                || !plan.isLocallyFresh(nowNs, budgetNs)) return;
        ring[next] = new Ticket(this, epoch, frameId, publicationNs, plan);
        next = (next + 1) % ring.length;
        recorded++;
    }

    /** A new valid publication must never revive geometry from another packet. */
    public synchronized Ticket bind(int frameId, long publicationNs, boolean wireValid,
                                    long nowNs, long budgetNs) {
        if (!wireValid) { unbound++; return null; }
        for (Ticket t : ring)
            if (t != null && t.frameId == frameId && t.publicationNs == publicationNs
                    && usable(t, nowNs, budgetNs)) { bound++; return t; }
        unbound++;
        return null;
    }

    /** Included only in the existing low-rate trip diagnostic row. */
    public synchronized String json() {
        return "{\"publicaciones\":" + recorded + ",\"vinculados\":" + bound
                + ",\"sin_vinculo\":" + unbound + ",\"capacidad\":" + ring.length + "}";
    }

    public synchronized boolean usable(Ticket t, long nowNs, long budgetNs) {
        if (budgetNs < 0) throw new IllegalArgumentException("budget");
        return active && t != null && t.owner == this && t.epoch == epoch
                && t.plan.observedNs >= activeSinceNs && nowNs >= t.publicationNs
                && nowNs - t.publicationNs <= budgetNs
                && t.plan.isLocallyFresh(nowNs, budgetNs);
    }
}
