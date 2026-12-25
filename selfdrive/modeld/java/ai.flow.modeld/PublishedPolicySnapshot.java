package ai.flow.modeld;

/** Latest complete policy, independent of the next vision/UI publication.
 * No transport, timer, image, pose or actuation. A Plan already owns its sole
 * cloned payload: this store retains its immutable reference, not another copy.
 */
public final class PublishedPolicySnapshot {
    public static final String SCHEMA="prex-policy1000-0.11.1-v1";
    /** 0.11.1 da 1000 valores; Scarab, 1151 con los 1000 primeros en el mismo orden (coche de delante y orden, detrás).
     *  Sin esto no había línea azul con Scarab. */
    static boolean validSize(int n){return n==1000||n==1151;}
    private final String session;
    private long epoch,activeSinceNs,sequence;
    private boolean active;
    private Ticket latest;

    public PublishedPolicySnapshot(String session){
        if(session==null||!session.matches("[A-Za-z0-9_-]{1,80}"))throw new IllegalArgumentException("session");
        this.session=session;
    }
    private long clear(){epoch=Math.addExact(epoch,1);latest=null;return epoch;}
    public synchronized void resume(long nowNs){if(!active){activeSinceNs=nowNs;active=true;clear();}}
    public synchronized void pause(){active=false;clear();}
    public synchronized long resetContext(){return clear();}

    public static final class Context {
        private final PublishedPolicySnapshot owner;
        private final long epoch;
        public final PlanEpochGate.Request request;
        public final int frameId;
        public final long cameraContext;
        private Context(PublishedPolicySnapshot o,long e,PlanEpochGate.Request r,int f,long c){
            owner=o;epoch=e;request=r;frameId=f;cameraContext=c;
        }
    }
    public synchronized Context context(PlanEpochGate.Request request,int frameId,long cameraContext){
        if(!active||request==null||frameId<0||cameraContext<0||request.observedNs<activeSinceNs)return null;
        return new Context(this,epoch,request,frameId,cameraContext);
    }

    public static final class Ticket {
        private final PublishedPolicySnapshot owner;
        private final long epoch;
        private final PlanEpochGate.Plan plan;
        public final String session;
        public final long sequence,generation,cameraContext,captureNs,observedNs,queuedNs,startedNs,finishedNs,publishedNs;
        public final int frameId;
        private Ticket(PublishedPolicySnapshot o,long seq,Context c,PlanEpochGate.Plan p,long q,long s,long f,long now){
            owner=o;epoch=c.epoch;plan=p;session=o.session;sequence=seq;generation=p.generation;
            cameraContext=c.cameraContext;frameId=c.frameId;captureNs=p.captureNs;observedNs=p.observedNs;
            queuedNs=q;startedNs=s;finishedNs=f;publishedNs=now;
        }
        public float[] copyValues(){return plan.copyValues();}
    }

    public synchronized boolean record(Context c,PlanEpochGate.Plan plan,long queued,long started,long finished,long now,long budget){
        if(budget<0)throw new IllegalArgumentException("budget");
        if(!active||c==null||c.owner!=this||c.epoch!=epoch||plan==null||!plan.originatedFrom(c.request)
                ||!validSize(plan.size())||plan.observedNs<activeSinceNs||!plan.isLocallyFresh(now,budget)
                ||!(plan.observedNs<=queued&&queued<=started&&started<=finished&&finished<=now))return false;
        if(latest!=null&&(plan.generation<latest.generation||plan.captureNs<=latest.captureNs))return false;
        latest=new Ticket(this,Math.addExact(sequence,1),c,plan,queued,started,finished,now);sequence=latest.sequence;
        return true;
    }
    public synchronized boolean usable(Ticket t,long now,long budget){
        if(budget<0)throw new IllegalArgumentException("budget");
        return active&&t!=null&&t.owner==this&&t.epoch==epoch&&t.observedNs>=activeSinceNs
                &&now>=t.publishedNs&&t.plan.isLocallyFresh(now,budget);
    }
    public synchronized Ticket latest(long now,long budget){return usable(latest,now,budget)?latest:null;}

    /** Explicit caller-side encoding only: never called from the policy worker.
     * Original clocks and publication time survive every poll unchanged.
     * Not a NAP Event; camera/host synchronization and control eligibility remain
     * unverified. A real consumer must validate them and keep its own cut gate.
     */
    public String json(Ticket t,long now,long budget){
        // Explicit fixed-time overload for offline fixtures only. Live callers
        // must use the clock overload and revalidate again before consumption.
        return json(t,()->now,budget);
    }
    public String json(Ticket t,java.util.function.LongSupplier clock,long budget){
        if(clock==null)throw new IllegalArgumentException("clock");
        if(!usable(t,clock.getAsLong(),budget))return null;
        String encoded=encode(t); // no snapshot monitor held while copying/formatting
        return usable(t,clock.getAsLong(),budget)?encoded:null;
    }
    private static String encode(Ticket t){
        StringBuilder s=new StringBuilder(14000);
        s.append("{\"schema\":\"").append(SCHEMA).append("\",\"session\":\"").append(t.session)
         .append("\",\"sequence\":").append(t.sequence).append(",\"generation\":").append(t.generation)
         .append(",\"camera_context\":").append(t.cameraContext).append(",\"frame_id\":").append(t.frameId)
         .append(",\"capture_ns\":").append(t.captureNs).append(",\"observed_ns\":").append(t.observedNs)
         .append(",\"queued_ns\":").append(t.queuedNs).append(",\"started_ns\":").append(t.startedNs)
         .append(",\"finished_ns\":").append(t.finishedNs).append(",\"published_ns\":").append(t.publishedNs)
         .append(",\"local_clock\":\"java_nanoTime\",\"capture_clock_verified\":false,\"control_ready\":false,\"values\":[");
        float[] values=t.copyValues();
        for(int i=0;i<values.length;i++){if(i>0)s.append(',');s.append(Float.toString(values[i]));}
        return s.append("]}").toString();
    }
}
