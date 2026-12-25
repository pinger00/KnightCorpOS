/** Offline reference: attach immutable generation to prepared frames and every policy request.
 * All epoch changes (including clock rollback) must call reset(). No vehicle actuation is provided.
 */
package ai.flow.modeld;

public final class PlanEpochGate {
 private static final long NO_LOCAL_TIME = Long.MIN_VALUE;
 private long generation; private Request latest; private Plan current;
 public static final class Request {
  public final long generation,captureNs,observedNs;
  private Request(long g,long t,long local){generation=g;captureNs=t;observedNs=local;}
 }
 public static final class Plan {
  public final long generation,captureNs,observedNs; private final float[] values; private final Request sourceRequest;
  private Plan(Request r,float[] v){sourceRequest=r;generation=r.generation;captureNs=r.captureNs;observedNs=r.observedNs;values=v.clone();}
  public boolean isLocallyFresh(long nowNs,long maxAgeNs) {
   return fresh(observedNs,nowNs,maxAgeNs);
  }
  public float[] copyValues(){return values.clone();}
  public int size(){return values.length;}
  public boolean originatedFrom(Request request){return sourceRequest==request;}
  public void copyInto(float[] target) { if (target.length != values.length) throw new IllegalArgumentException("plan shape"); System.arraycopy(values,0,target,0,values.length); }
 }
 public synchronized long reset(){generation=Math.addExact(generation,1);latest=null;current=null;return generation;}
 private static boolean fresh(long observedNs,long nowNs,long maxAgeNs) {
  if(maxAgeNs<0)throw new IllegalArgumentException("negative age limit");
  long elapsed=nowNs-observedNs;
  return observedNs!=NO_LOCAL_TIME && elapsed>=0 && elapsed<=maxAgeNs;
 }
 /** Capture-only entry point retained for offline reference tests. */
 public synchronized Request request(long preparedGeneration,long captureNs){
  return request(preparedGeneration,captureNs,NO_LOCAL_TIME);
 }
 public synchronized Request request(long preparedGeneration,long captureNs,long observedNs){
  if(preparedGeneration!=generation||captureNs<0)return null;
  if(latest!=null&&captureNs<=latest.captureNs)return null;
  return latest=new Request(generation,captureNs,observedNs);
 }
 /** Admission saves work only; it neither publishes nor extends a request's deadline.
  * A reset or expiry can still happen during inference: publishLive must always recheck. */
 public static int rejectLocalInput(long observedNs,long nowNs,long maxLocalAgeNs){
  if(maxLocalAgeNs<0)throw new IllegalArgumentException("negative age limit");
  if(observedNs==NO_LOCAL_TIME)return Selection.NO_LOCAL_CLOCK;
  if(nowNs<observedNs)return Selection.LOCAL_ROLLBACK;
  return fresh(observedNs,nowNs,maxLocalAgeNs)?0:Selection.LOCAL_AGE;
 }
 public synchronized int rejectBeforeRun(Request r,long nowNs,long maxLocalAgeNs){
  if(maxLocalAgeNs<0)throw new IllegalArgumentException("negative age limit");
  if(r==null)return Selection.NO_RESULT;
  return (r.generation!=generation?Selection.GENERATION:0)
    |rejectLocalInput(r.observedNs,nowNs,maxLocalAgeNs);
 }

 /** Live completions must still be timely relative to their own input, not completion time. */
 public synchronized boolean publishLive(Request r,float[] values,long nowNs,long maxLocalAgeNs){
  return publishLiveAndRead(r,values,nowNs,maxLocalAgeNs)!=null;
 }
 /** Return the immutable completion accepted under this same epoch lock. */
 public synchronized Plan publishLiveAndRead(Request r,float[] values,long nowNs,long maxLocalAgeNs){
  return r!=null && fresh(r.observedNs,nowNs,maxLocalAgeNs) && publish(r,values)?current:null;
 }
 public synchronized boolean publish(Request r,float[] values){
  if(r==null||r.generation!=generation||values==null||values.length==0)return false;
  if(current!=null&&r.captureNs<=current.captureNs)return false;
  for(float v:values)if(!Float.isFinite(v))return false;
  current=new Plan(r,values);return true;
 }
 public synchronized Plan readLive(long preparedGeneration,long captureNs,long maxCaptureAgeNs,long nowNs,long maxLocalAgeNs){
  Plan plan=read(preparedGeneration,captureNs,maxCaptureAgeNs);
  return plan!=null && plan.isLocallyFresh(nowNs,maxLocalAgeNs)?plan:null;
 }
 /** Diagnostic observation made under the same lock and at the same time as selection.
  * Rejected candidates remain diagnostic only: only selected can be consumed by the model. */
 public static final class Selection {
  public static final int NO_RESULT=1, GENERATION=2, FUTURE_CAPTURE=4, CAPTURE_AGE=8,
    NO_LOCAL_CLOCK=16, LOCAL_ROLLBACK=32, LOCAL_AGE=64;
  public final Plan selected;
  public final int rejected;
  public final long atNs,candidateGeneration,captureAgeNs,localAgeNs;
  private Selection(Plan selected,int rejected,long atNs,Plan candidate,long frameNs){
   this.selected=selected;this.rejected=rejected;this.atNs=atNs;
   candidateGeneration=candidate==null?-1:candidate.generation;
   captureAgeNs=candidate==null?-1:frameNs-candidate.captureNs;
   localAgeNs=candidate==null||candidate.observedNs==NO_LOCAL_TIME?-1:atNs-candidate.observedNs;
  }
  public String json(){return "{\"instante_ns\":"+atNs+",\"rechazos\":"+rejected+
   ",\"candidato_generacion\":"+candidateGeneration+",\"edad_captura_ns\":"+captureAgeNs+
   ",\"edad_local_ns\":"+localAgeNs+"}";}
 }
 public synchronized Selection inspectLive(long preparedGeneration,long captureNs,long maxCaptureAgeNs,long nowNs,long maxLocalAgeNs){
  // Delegate the acceptance decision to the unchanged production path.
  Plan selected=readLive(preparedGeneration,captureNs,maxCaptureAgeNs,nowNs,maxLocalAgeNs);
  int rejected=0;
  if(selected==null){
   if(current==null)rejected=Selection.NO_RESULT;
   else{
    if(preparedGeneration!=generation||current.generation!=generation)rejected|=Selection.GENERATION;
    if(captureNs<current.captureNs)rejected|=Selection.FUTURE_CAPTURE;
    else if(captureNs-current.captureNs>maxCaptureAgeNs)rejected|=Selection.CAPTURE_AGE;
    if(current.observedNs==NO_LOCAL_TIME)rejected|=Selection.NO_LOCAL_CLOCK;
    else if(nowNs<current.observedNs)rejected|=Selection.LOCAL_ROLLBACK;
    else if(nowNs-current.observedNs>maxLocalAgeNs)rejected|=Selection.LOCAL_AGE;
   }
  }
  return new Selection(selected,rejected,nowNs,current,captureNs);
 }
 /** maxAgeNs is an externally chosen evaluation limit; this class does not prescribe a safe limit. */
 public synchronized Plan read(long preparedGeneration,long captureNs,long maxAgeNs){
  if(maxAgeNs<0)throw new IllegalArgumentException();
  if(current==null||preparedGeneration!=generation||current.generation!=generation||captureNs<current.captureNs)return null;
  return captureNs-current.captureNs<=maxAgeNs?current:null;
 }
}
