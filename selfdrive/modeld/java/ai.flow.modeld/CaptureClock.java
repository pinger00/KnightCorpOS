package ai.flow.modeld;

// Scheduling contracts; 0.62 adds diagnostic fields only.
/** Phase-preserving scheduling. Caller must clear temporal contexts whenever reset is true. */
public final class CaptureClock {
    private final long period, maxGap;
    private long due, previous, domain;
    private boolean initialized;
    public CaptureClock(long periodNs, long maxGapNs) {
        if (periodNs <= 0 || maxGapNs < periodNs) throw new IllegalArgumentException();
        period = periodNs; maxGap = maxGapNs;
    }
    public static final class Decision {
        public final boolean run, reset; public final int reasons; public final long previousNs;
        Decision(boolean run, boolean reset, int why, long prev) { this.run=run; this.reset=reset; reasons=why; previousNs=prev; }
    }
    public Decision accept(long captureNs, long clockAndGeometryEpoch) {
        if (captureNs < 0) throw new IllegalArgumentException("negative timestamp");
        boolean reset = !initialized || domain != clockAndGeometryEpoch || captureNs < previous
                || captureNs - previous > maxGap;
        int reasons=0; long prev=initialized?previous:-1;
        if(!initialized) reasons=ResetAudit.INIT;
        else {
            if(domain!=clockAndGeometryEpoch)reasons|=ResetAudit.UPSTREAM;
            if(captureNs<previous)reasons|=ResetAudit.BACKWARDS;
            if(captureNs-previous>maxGap)reasons|=ResetAudit.GAP;
        }
        if (reset) { due=captureNs; domain=clockAndGeometryEpoch; initialized=true; }
        previous=captureNs;
        if (captureNs < due) return new Decision(false,reset,reasons,prev);
        // One request, regardless of missed periods: no burst of obsolete plans.
        long advance = period - ((captureNs-due) % period);
        if (captureNs > Long.MAX_VALUE-advance) throw new IllegalArgumentException("timestamp overflow");
        due=captureNs+advance;
        return new Decision(true,reset,reasons,prev);
    }
}
