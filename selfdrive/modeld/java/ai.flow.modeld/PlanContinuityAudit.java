package ai.flow.modeld;

/** Diagnostic observer only. No deadlines, selections, or plans are modified. Single model-thread owner. */
final class PlanContinuityAudit {
 private static final long PERIOD=5_000_000_000L;
 private long next,previous=-1,invalidStart=-1,longestNs,observed,invalid,episodes,clockResets;
 private long noResult,localAge,captureAge,other;
 String observe(long now, boolean valid, int rejected) {
  if(now<0)return null;
  if(previous>=0 && now<previous) { invalidStart=-1;next=0;clockResets++; }
  previous=now;
  observed++;
  if(!valid){
   invalid++;
   if(invalidStart<0){invalidStart=now;episodes++;}
   if((rejected&PlanEpochGate.Selection.NO_RESULT)!=0)noResult++;
   else if((rejected&PlanEpochGate.Selection.LOCAL_AGE)!=0)localAge++;
   else if((rejected&PlanEpochGate.Selection.CAPTURE_AGE)!=0)captureAge++;
   else other++;
   longestNs=Math.max(longestNs,now-invalidStart);
  } else if(invalidStart>=0) {
   longestNs=Math.max(longestNs,now-invalidStart);invalidStart=-1;
  }
  if(next==0){next=now+PERIOD;return null;}
  if(now<next)return null;
  next=now+PERIOD;
  return "{\"elapsed_ns\":"+now+",\"observed\":"+observed+",\"invalid\":"+invalid+
   ",\"episodes\":"+episodes+",\"longest_observed_ms\":"+(longestNs/1_000_000.0)+
   ",\"ongoing_ms\":"+(invalidStart<0?0:(now-invalidStart)/1_000_000.0)+
   ",\"no_result\":"+noResult+",\"local_age\":"+localAge+",\"capture_age\":"+captureAge+
   ",\"other\":"+other+",\"clock_resets\":"+clockResets+"}";
 }
}
