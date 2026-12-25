package ai.flow.modeld;

/** Bounded black-box metadata, no images/feature copies or allocations in add().
 * Times are Java monotonic call boundaries, not GPU kernel timings. */
public final class PipelineTrace {
 public static final int PREPARED=1, VISION_START=2, VISION_END=3,
   POLICY_START=4, POLICY_END=5, POLICY_DROP=6, VISION_DROP=7;
 private static final int WIDTH=11;
 private final long[] ring;
 private int head,count;
 private long overwritten;
 public PipelineTrace(int capacity){
  if(capacity<=0||capacity>Integer.MAX_VALUE/WIDTH)throw new IllegalArgumentException("capacity");
  ring=new long[capacity*WIDTH];
 }
 public synchronized void add(long recNs,int stage,long captureNs,long epoch,long observedNs,
   long preparedNs,long queuedNs,long dequeuedNs,long eventNs,int rejected,int frame){
  int p=head*WIDTH;
  ring[p++]=recNs;ring[p++]=stage;ring[p++]=captureNs;ring[p++]=epoch;
  ring[p++]=observedNs;ring[p++]=preparedNs;ring[p++]=queuedNs;
  ring[p++]=dequeuedNs;ring[p++]=eventNs;ring[p++]=rejected;ring[p]=frame;
  head=(head+1)%(ring.length/WIDTH);
  if(count<ring.length/WIDTH)count++;else overwritten++;
 }
 public synchronized long overwritten(){return overwritten;}
 /** Allocates only on a window dump; caller freezes the recorder first. */
 public synchronized String snapshot(long sinceNs){
  StringBuilder b=new StringBuilder();
  int capacity=ring.length/WIDTH,first=(head-count+capacity)%capacity;
  for(int k=0;k<count;k++){
   int p=((first+k)%capacity)*WIDTH;
   if(ring[p]<sinceNs)continue;
   b.append("{\"rec_ns\":").append(ring[p]).append(",\"stage\":").append(ring[p+1])
    .append(",\"capture_ns\":").append(ring[p+2]).append(",\"epoch\":").append(ring[p+3])
    .append(",\"observed_ns\":").append(ring[p+4]).append(",\"prepared_ns\":").append(ring[p+5])
    .append(",\"queued_ns\":").append(ring[p+6]).append(",\"dequeued_ns\":").append(ring[p+7])
    .append(",\"event_ns\":").append(ring[p+8]).append(",\"rejected\":").append(ring[p+9])
    .append(",\"frame\":").append(ring[p+10]).append("}\n");
  }
  return b.toString();
 }
}
