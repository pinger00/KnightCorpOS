package ai.flow.modeld;

/** Reusable policy inputs. The producer/worker copy under their existing lock;
 * the worker's private buffer is never touched by the preparation thread.
 * No per-request allocation or inference is added. */
public final class PolicyInputBuffer {
    public final float[] features,desire,traffic;
    public PolicyInputBuffer(int featuresCount,int desireCount,int trafficCount){
        if(featuresCount<1||desireCount<1||trafficCount<1)throw new IllegalArgumentException("shape");
        features=new float[featuresCount];desire=new float[desireCount];traffic=new float[trafficCount];
    }
    public void copyFrom(float[] featureSource,float[] desireSource,float[] trafficSource){
        if(featureSource==null||desireSource==null||trafficSource==null
                ||featureSource.length!=features.length||desireSource.length!=desire.length||trafficSource.length!=traffic.length)
            throw new IllegalArgumentException("input shapes");
        System.arraycopy(featureSource,0,features,0,features.length);
        System.arraycopy(desireSource,0,desire,0,desire.length);
        System.arraycopy(trafficSource,0,traffic,0,traffic.length);
    }
    public void copyFrom(PolicyInputBuffer source){copyFrom(source.features,source.desire,source.traffic);}
}
