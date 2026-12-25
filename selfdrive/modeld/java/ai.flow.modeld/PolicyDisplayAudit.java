package ai.flow.modeld;

/** Optional render-thread diagnostic. Never authorizes or changes a drawing.
 * Submitted means CPU drawStrip returned, not GPU completion or screen photons.
 * Original clocks are emitted separately; no age or capture time is renewed.
 */
public final class PolicyDisplayAudit {
    private Object oldProjection,oldPolicy,oldLegacy,oldAvailable;
    private boolean initialized,oldImmediate,oldSubmitted;
    private long lastLog;
    public String sample(boolean immediate,boolean submitted,long checked,long returned,
                         PolicyDisplayBridge.Projection projection,
                         PublishedPolicySnapshot.Ticket policy,
                         PublishedPlanLedger.Ticket legacy,
                         PublishedPolicySnapshot.Ticket available) {
        boolean changed=!initialized || oldImmediate!=immediate || oldSubmitted!=submitted
                || oldProjection!=projection || oldPolicy!=policy || oldLegacy!=legacy
                || oldAvailable!=available;
        if(!changed && checked>=lastLog && checked-lastLog<1_000_000_000L)return null;
        initialized=true;oldImmediate=immediate;oldSubmitted=submitted;
        oldProjection=projection;oldPolicy=policy;oldLegacy=legacy;oldAvailable=available;lastLog=checked;
        StringBuilder b=new StringBuilder(900);
        b.append("{\"schema\":\"prex-ui-submit-v1\",\"immediate\":").append(immediate)
         .append(",\"submitted\":").append(submitted).append(",\"checked_ns\":").append(checked)
         .append(",\"returned_ns\":").append(returned)
         .append(",\"clock\":\"java_nanoTime\",\"gpu_present_measured\":false,\"control_ready\":false");
        b.append(",\"projection\":");
        if(projection==null)b.append("null");
        else b.append("{\"frame\":").append(projection.frameId)
              .append(",\"published_ns\":").append(projection.publicationNs)
              .append(",\"observed_ns\":").append(projection.visionObservedNs)
              .append(",\"context\":").append(projection.cameraContext).append('}');
        b.append(",\"policy\":");ticket(b,policy);
        b.append(",\"legacy\":");
        if(legacy==null)b.append("null");
        else b.append("{\"vision_frame\":").append(legacy.frameId)
              .append(",\"vision_published_ns\":").append(legacy.publicationNs)
              .append(",\"capture_ns\":").append(legacy.planCaptureNs)
              .append(",\"observed_ns\":").append(legacy.planObservedNs).append('}');
        b.append(",\"available_after_draw\":");ticket(b,available);
        return b.append('}').toString();
    }
    private static void ticket(StringBuilder b,PublishedPolicySnapshot.Ticket t){
        if(t==null){b.append("null");return;}
        b.append("{\"session\":\"").append(t.session).append("\",\"sequence\":").append(t.sequence)
         .append(",\"frame\":").append(t.frameId).append(",\"context\":").append(t.cameraContext)
         .append(",\"generation\":").append(t.generation).append(",\"capture_ns\":").append(t.captureNs)
         .append(",\"observed_ns\":").append(t.observedNs).append(",\"published_ns\":").append(t.publishedNs)
         .append(",\"finished_ns\":").append(t.finishedNs).append('}');
    }
}
