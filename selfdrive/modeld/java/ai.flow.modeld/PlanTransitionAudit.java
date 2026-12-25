package ai.flow.modeld;

/** Optional observer of transitions between sampled plan selections. Does not change the gate. */
final class PlanTransitionAudit {
 private boolean initialized, previousValid;
 private int previousRejected;
 private long previousNs = -1, invalidStartNs = -1;
 String observe(long now, boolean valid, int rejected) {
  if (now < 0) return null;
  if (previousNs >= 0 && now < previousNs) {
   initialized = false;
   invalidStartNs = -1;
  }
  previousNs = now;
  boolean changed = !initialized || valid != previousValid || (!valid && rejected != previousRejected);
  if (!changed) return null;
  boolean wasInvalid = initialized && !previousValid;
  if (!valid && !wasInvalid) invalidStartNs = now;
  long duration = valid && wasInvalid && invalidStartNs >= 0 ? now - invalidStartNs : -1;
  if (valid) invalidStartNs = -1;
  initialized = true;
  previousValid = valid;
  previousRejected = rejected;
  return "{\"elapsed_ns\":" + now + ",\"valid\":" + valid + ",\"rejected\":" + rejected
    + ",\"observed_invalid_ms\":" + (duration < 0 ? "null" : Double.toString(duration / 1_000_000.0)) + "}";
 }
}
