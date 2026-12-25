package ai.flow.modeld;
import java.util.ArrayList;

/** Render-thread-owned position cache. A ticket always identifies its own body.
 * No JSON, worker I/O or extra inference. All validity retains the input's clock.
 */
public final class PolicyDisplayPath {
    public static final int INVALID=0,UNCHANGED=1,CHANGED=2;
    private PublishedPolicySnapshot.Ticket ticket;
    private boolean projectionChanged=true;
    private final float[][] position=new float[3][33];
    public void invalidateProjection(){projectionChanged=true;}
    public void clear(){ticket=null;projectionChanged=true;}
    public int refresh(PolicyDisplayBridge source,PolicyDisplayBridge.Projection projection,long now,long budget){
        if(budget<0)throw new IllegalArgumentException("budget");
        if(source==null){clear();return INVALID;}
        PublishedPolicySnapshot.Ticket t=source.latest(projection,now,budget);
        if(t==null){clear();return INVALID;}
        if(t!=ticket){
            float[] values=t.copyValues();
            if(!PublishedPolicySnapshot.validSize(values.length)){clear();return INVALID;}
            for(float v:values)if(!Float.isFinite(v)){clear();return INVALID;}
            for(int axis=0;axis<3;axis++)for(int i=0;i<33;i++)position[axis][i]=values[i*15+axis];
            if(!source.usable(projection,t,now,budget)){clear();return INVALID;}
            ticket=t;projectionChanged=false;return CHANGED;
        }
        if(projectionChanged){projectionChanged=false;return CHANGED;}
        return UNCHANGED;
    }
    public boolean usable(PolicyDisplayBridge source,PolicyDisplayBridge.Projection projection,long now,long budget){
        return source!=null && source.usable(projection,ticket,now,budget);
    }
    public void copyPosition(ArrayList<float[]> target,float minDepth){
        if(ticket==null || target==null || target.size()!=3 || !Float.isFinite(minDepth))throw new IllegalStateException("position");
        for(int axis=0;axis<3;axis++)if(target.get(axis)==null || target.get(axis).length!=33)throw new IllegalArgumentException("shape");
        for(int i=0;i<33;i++){
            target.get(0)[i]=Math.max(position[0][i],minDepth);
            target.get(1)[i]=position[1][i];target.get(2)[i]=position[2][i];
        }
    }
    public PublishedPolicySnapshot.Ticket ticket(){return ticket;}
}
