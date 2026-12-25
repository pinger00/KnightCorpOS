package ai.flow.modeld;

/** UI-only join between an exact vision packet and immutable policy completion.
 * Geometry is never borrowed from a different camera context. This is not a
 * control gate or an assertion about optical age, calibration or lane safety.
 */
public final class PolicyDisplayBridge {
    private final PublishedPolicySnapshot source;
    private final Projection[] ring;
    private int next;
    private boolean active;
    private long epoch,activeSince;
    public PolicyDisplayBridge(PublishedPolicySnapshot source,int capacity){
        if(source==null || capacity<1)throw new IllegalArgumentException();
        this.source=source;ring=new Projection[capacity];
    }
    public static final class Projection {
        private final PolicyDisplayBridge owner;
        private final long epoch;
        public final int frameId;
        public final long publicationNs,cameraContext,visionObservedNs;
        public final float roll,pitch,yaw;
        private Projection(PolicyDisplayBridge owner,long epoch,int frame,long published,long context,long observed,float roll,float pitch,float yaw){
            this.owner=owner;this.epoch=epoch;frameId=frame;publicationNs=published;
            cameraContext=context;visionObservedNs=observed;
            this.roll=roll;this.pitch=pitch;this.yaw=yaw;
        }
    }
    public synchronized long token(){return epoch;}
    private long clear(){epoch=Math.addExact(epoch,1);java.util.Arrays.fill(ring,null);next=0;return epoch;}
    public synchronized void resume(long now){if(!active){activeSince=now;active=true;clear();}}
    public synchronized void pause(){active=false;clear();}
    public synchronized long resetContext(){return clear();}
    private static boolean fresh(long observed,long now,long budget){
        return observed!=Long.MIN_VALUE && now>=observed && now-observed>=0 && now-observed<=budget;
    }
    public synchronized boolean record(long workToken,int frame,long publication,long context,
                                       long observed,boolean visionContinuous,long now,long budget){
        // Explicit zero-rotation overload for offline fixtures.
        return record(workToken,frame,publication,context,observed,visionContinuous,now,budget,0f,0f,0f);
    }
    public synchronized boolean record(long workToken,int frame,long publication,long context,
                                       long observed,boolean visionContinuous,long now,long budget,
                                       float roll,float pitch,float yaw){
        if(budget<0)throw new IllegalArgumentException("budget");
        if(!active || workToken!=epoch || !visionContinuous || frame<0 || context<0
                || observed<activeSince || publication<observed || !Float.isFinite(roll) || !Float.isFinite(pitch) || !Float.isFinite(yaw)
                || !fresh(publication,now,budget) || !fresh(observed,now,budget))return false;
        for(Projection p:ring)if(p!=null && p.frameId==frame && p.publicationNs==publication)return false;
        ring[next]=new Projection(this,epoch,frame,publication,context,observed,roll,pitch,yaw);
        next=(next+1)%ring.length;return true;
    }
    private boolean usableProjection(Projection p,long now,long budget){
        return active && p!=null && p.owner==this && p.epoch==epoch
                && p.visionObservedNs>=activeSince && fresh(p.publicationNs,now,budget)
                && fresh(p.visionObservedNs,now,budget);
    }
    /** The policy in a modelV2 packet may be invalid; its identified fresh vision
     * context can still project a later policy from the same context. */
    public synchronized Projection bind(int frame,long publication,long now,long budget){
        if(budget<0)throw new IllegalArgumentException("budget");
        for(Projection p:ring)if(p!=null && p.frameId==frame && p.publicationNs==publication
                && usableProjection(p,now,budget))return p;
        return null;
    }
    public synchronized PublishedPolicySnapshot.Ticket latest(Projection p,long now,long budget){
        if(budget<0)throw new IllegalArgumentException("budget");
        if(!usableProjection(p,now,budget))return null;
        PublishedPolicySnapshot.Ticket t=source.latest(now,budget);
        return t!=null && t.cameraContext==p.cameraContext?t:null;
    }
    public synchronized boolean usable(Projection p,PublishedPolicySnapshot.Ticket t,long now,long budget){
        if(budget<0)throw new IllegalArgumentException("budget");
        return usableProjection(p,now,budget) && t!=null && t.cameraContext==p.cameraContext
                && source.usable(t,now,budget);
    }
}
