package ai.flow.modeld;
/** Opt-in advisory sleep BEFORE leasing a frame; no control or validity decision.
 * One bounded sleep per preparation, never a spin loop. Time is local monotonic.
 */
public final class AdaptiveCapturePacer {
 public static final long MAX_SLEEP_NS=20_000_000L, MAX_BUSY_NS=500_000_000L;
 private long policyEstimate, leadEstimate, started=-1;
 private int policySamples, leadSamples;
 private long sleeps, requestedSleepNs;
 public synchronized void started(long now) { started=now; }
 public synchronized void finished(long now) {
  if(started>=0 && now>=started && now-started<=MAX_BUSY_NS) {
   policyEstimate=average(policyEstimate,now-started,policySamples++);
  }
  started=-1;
 }
 public synchronized void prepared(long duration) {
  if(duration>0 && duration<=MAX_BUSY_NS) leadEstimate=average(leadEstimate,duration,leadSamples++);
 }
 private static long average(long old,long value,int count) { return count==0?value:old+(value-old)/4; }
 public synchronized long delayNs(long now) {
  if(policySamples<3 || leadSamples<3 || started<0 || now<started || now-started>=MAX_BUSY_NS)return 0;
  long remaining=policyEstimate-(now-started)-leadEstimate;
  if(remaining<=0)return 0;
  long delay=Math.min(MAX_SLEEP_NS,remaining);sleeps++;requestedSleepNs+=delay;return delay;
 }
 public synchronized void reset() { started=-1;policySamples=leadSamples=0;policyEstimate=leadEstimate=0; }
 public synchronized String json() { return "{\"policy_estimate_ms\":"+policyEstimate/1e6+",\"lead_estimate_ms\":"+leadEstimate/1e6+",\"sleeps\":"+sleeps+",\"requested_sleep_ms\":"+requestedSleepNs/1e6+"}"; }
}
