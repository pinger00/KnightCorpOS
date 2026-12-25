package ai.flow.modeld;
/** Immutable diagnostic snapshot. Capture time is kept separate from local monotonic timings. */
public final class PolicyTiming {
 public static String json(long sequence,long generation,long captureNs,long leaseNs,long queuedNs,long startNs,long finishNs,boolean ran,boolean published,int priority){
  if(startNs<queuedNs||finishNs<startNs)throw new IllegalArgumentException("nonmonotonic local time");
  String leaseAge=leaseNs>0&&finishNs>=leaseNs?Double.toString((finishNs-leaseNs)/1e6):"null";
  return "{\"secuencia\":"+sequence+",\"generacion\":"+generation+",\"captura_ns\":"+captureNs
    +",\"cola_ms\":"+(startNs-queuedNs)/1e6+",\"ejecucion_ms\":"+(finishNs-startNs)/1e6
    +",\"desde_lease_ms\":"+leaseAge+",\"ok\":"+ran+",\"publicado\":"+published+",\"prioridad_java\":"+priority+"}";
 }
}
