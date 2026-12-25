package ai.flow.modeld;

/** Single-thread capture-clock credit scheduler. Zero means no additional cap. */
public final class FrameCadence {
    private long dueNs;
    public static float effectiveCap(float thermal, float requested) {
        if(requested<=0) return thermal;
        return thermal>0?Math.min(thermal,requested):requested;
    }
    public boolean skip(long captureOrLocalNs, float cap) {
        long t=captureOrLocalNs;
        if(cap<=0){dueNs=0;return false;}
        long period=(long)(1e9/cap);
        if(dueNs==0 || t<dueNs-4*period || t>dueNs+period) dueNs=t;
        if(t<dueNs-period/4)return true;
        dueNs+=period;
        return false;
    }
}
