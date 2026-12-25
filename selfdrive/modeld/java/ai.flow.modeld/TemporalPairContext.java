package ai.flow.modeld;

import java.util.Arrays;

/** Preparation-thread-only guard for cache identity and admissible raw history.
 * A new warp clears prepared pixels, but raw pixels in the same context can be
 * rewarped with the new matrix. A source/epoch/clock reset forbids old raw pixels.
 */
public final class TemporalPairContext {
    private Object source;
    private long epoch=-1,last=-1,notBefore,lastSequence=-1,notBeforeSequence;
    private float[] warp;
    public boolean observe(Object source,long epoch,long captureNs,long sequence,float[] warp) {
        if(source==null || captureNs<0 || sequence<0 || warp==null) throw new IllegalArgumentException("context");
        for(float f:warp) if(!Float.isFinite(f)) throw new IllegalArgumentException("warp");
        boolean contextChanged=this.source!=source || this.epoch!=epoch || captureNs<=last || sequence<=lastSequence;
        boolean clear=contextChanged || !Arrays.equals(this.warp,warp);
        if(contextChanged){notBefore=captureNs;notBeforeSequence=sequence;}
        this.source=source;this.epoch=epoch;last=captureNs;lastSequence=sequence;this.warp=warp.clone();
        return clear;
    }
    public long notBeforeNs(){return notBefore;}
    public long notBeforeSequence(){return notBeforeSequence;}
}
