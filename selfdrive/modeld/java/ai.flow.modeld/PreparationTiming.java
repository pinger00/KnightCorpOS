package ai.flow.modeld;

/** Single preparer-thread diagnostic. Times are wall time, including blocking, not CPU or GPU-only time. */
public final class PreparationTiming {
    public static final int CAMERA=0, CALIBRATION=1, INPUT_POOL=2, NARROW=3, JPEG=4,
            REFERENCE=5, C4_POOL=6, HISTORY_PACK=7, WIDE_WAIT=8;
    private static final String[] NAMES={"camera","calibration","input_pool","narrow","jpeg",
            "reference","c4_pool","history_pack","wide_wait"};
    private final long[] sum=new long[NAMES.length], calls=new long[NAMES.length];
    private long begin, windowStart, frames, total;
    private boolean active, window;
    public void begin(long now) { begin=now; active=true; if(!window){window=true;windowStart=now;} }
    public void add(int stage,long duration) {
        if(active && stage>=0 && stage<sum.length && duration>=0){sum[stage]+=duration;calls[stage]++;}
    }
    public String finish(long now) {
        if(!active)return null;
        active=false;
        if(now<begin)return null;
        frames++;total+=now-begin;
        if(now-windowStart<5_000_000_000L)return null;
        StringBuilder b=new StringBuilder(400).append("{\"frames\":").append(frames)
                .append(",\"window_ns\":").append(now-windowStart).append(",\"total_ns\":").append(total);
        long attributed=0;
        for(int i=0;i<sum.length;i++){
            b.append(",\"").append(NAMES[i]).append("_ns\":").append(sum[i])
             .append(",\"").append(NAMES[i]).append("_calls\":").append(calls[i]);
            attributed+=sum[i];sum[i]=calls[i]=0;
        }
        b.append(",\"other_ns\":").append(total-attributed).append('}');
        frames=total=0;windowStart=now;
        return b.toString();
    }
}
