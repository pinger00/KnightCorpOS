package ai.flow.modeld;

/** One diagnostic observation of an immutable plan. Never used to extend or authorize publication. */
public final class PlanReviewSnapshot {
    public final long observedAtNs, localAgeMs, captureAgeMs, generation;
    public final boolean valid;
    public PlanReviewSnapshot(PlanEpochGate.Plan plan, boolean legacy, boolean modelValid,
                              long lastOutputNs, long frameNs, long nowNs, long maxAgeNs) {
        observedAtNs=nowNs;
        localAgeMs=plan==null || plan.observedNs==Long.MIN_VALUE || nowNs<plan.observedNs ? -1 : (nowNs-plan.observedNs)/1_000_000L;
        captureAgeMs=plan==null || frameNs<plan.captureNs ? -1 : (frameNs-plan.captureNs)/1_000_000L;
        generation=plan==null ? -1 : plan.generation;
        valid=legacy || (modelValid && plan!=null && plan.isLocallyFresh(nowNs,maxAgeNs)
                && lastOutputNs!=0 && nowNs>=lastOutputNs && nowNs-lastOutputNs<=maxAgeNs);
    }
}
