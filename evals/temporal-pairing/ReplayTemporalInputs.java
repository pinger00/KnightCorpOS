import ai.flow.common.FrameRing;
import ai.flow.modeld.FrameCadence;
import ai.flow.modeld.TemporalPairContext;
import ai.flow.modeld.TemporalPairHistory;
import java.nio.ByteBuffer;
import java.util.Scanner;

/** Ideal synchronous replay of a finite recorded raw timeline. No wall-clock
 * runtime, inference backlog, true camera drops or actuator is simulated. */
public final class ReplayTemporalInputs {
    static TemporalPairHistory.Frame frame(long t,int index,boolean support) {
        return new TemporalPairHistory.Frame(t,new float[]{index},new float[]{index},support);
    }
    public static void main(String[] args) {
        FrameRing ring=new FrameRing(16,false);
        FrameCadence cadence=new FrameCadence();
        TemporalPairContext ctx=new TemporalPairContext();
        TemporalPairHistory hist=new TemporalPairHistory(f->{});
        Scanner in=new Scanner(System.in);int index=0;
        while(in.hasNextLong()) {
            long t=in.nextLong();ByteBuffer b=ring.beginWrite();
            if(b==null)throw new AssertionError("leaked lease");
            b.putInt(0,index);long a=ring.writingAddress();ring.endWrite(index,t);
            if(!cadence.skip(t,args.length==0?12:Float.parseFloat(args[0])))try(FrameRing.Lease current=ring.lease(a,index)) {
                if(ctx.observe(ring,1,t,current.sequence,new float[]{1}))hist.clear();
                hist.trim(t);boolean support=false;
                if(hist.previous(t)==null) {
                    try(FrameRing.Lease previous=current.previous(TemporalPairHistory.GAP_NS,
                            TemporalPairHistory.TOLERANCE_NS,ctx.notBeforeNs(),ctx.notBeforeSequence())) {
                        if(previous!=null) {
                            hist.put(frame(previous.captureNs,previous.pixels().getInt(0),true),t);
                            support=true;
                        }
                    }
                }
                TemporalPairHistory.Frame old=hist.previous(t);
                if(old!=null) {
                    System.out.println(index+","+(int)old.narrow[0]+","+support);
                    hist.put(frame(t,index,false),t);
                }
            }
            index++;
        }
    }
}
