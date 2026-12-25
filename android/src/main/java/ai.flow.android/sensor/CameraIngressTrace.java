package ai.flow.android.sensor;

/** Optional fixed-memory ingress diagnostics. No pixels retained, no clock
 * correction or camera setting. Stamp differences are not certified optical age. */
final class CameraIngressTrace {
    static final class Stat {
        final long[] recent = new long[64];
        int next, used;
        long n, negative, min, max;
        double sum;
        void add(long value) {
            if(n==0)min=max=value;else{min=Math.min(min,value);max=Math.max(max,value);}
            n++;if(value<0)negative++;sum+=value;
            recent[next]=value;next=(next+1)%recent.length;used=Math.min(used+1,recent.length);
        }
        String take() {
            long[] sorted=java.util.Arrays.copyOf(recent,used);java.util.Arrays.sort(sorted);
            String out="{\"n\":"+n+",\"negative\":"+negative+",\"recent_n\":"+used
                +",\"recent_median_ms\":"+(used==0?"null":Double.toString((sorted[(used-1)/2]/2.0+sorted[used/2]/2.0)/1e6))
                +",\"min_ms\":"+(n==0?"null":Double.toString(min/1e6))
                +",\"max_ms\":"+(n==0?"null":Double.toString(max/1e6))
                +",\"mean_ms\":"+(n==0?"null":Double.toString(sum/n/1e6))+"}";
            n=negative=0;sum=0;next=used=0;return out;
        }
    }
    private final Stat sensorToEntry=new Stat(),acquisition=new Stat(),dispatch=new Stat(),sink=new Stat(),gap=new Stat(),
        bootMinusNano=new Stat(),resultToImage=new Stat(),exposure=new Stat(),duration=new Stat(),status=new Stat(),stampStep=new Stat();
    private final long[] imageStamp=new long[64],imageAt=new long[64],metadataStamp=new long[64],metadataAt=new long[64];
    private final boolean[] matched=new boolean[64];
    private int imageNext,metaNext;
    private long lastEntry=Long.MIN_VALUE,images,sinkCalls,skipped,metadataCallbacks,metadataMissing,metadataErrors,matches;
    private int source=-1,maxDepth=-1;
    private long lastStamp=Long.MIN_VALUE,firstStamp,finalStamp,firstCallbackBoot,finalCallbackBoot,stampOrderFaults;
    synchronized void source(int value){source=value;}
    synchronized void image(long stamp,long enteredNano,long acquiredNano,long enteredBoot,long sinkStartNano,long doneNano,boolean called) {
        if(images==0){firstStamp=stamp;firstCallbackBoot=enteredBoot;}
        finalStamp=stamp;finalCallbackBoot=enteredBoot;
        if(lastStamp!=Long.MIN_VALUE){stampStep.add(stamp-lastStamp);if(stamp<=lastStamp)stampOrderFaults++;}lastStamp=stamp;
        images++;if(called)sinkCalls++;else skipped++;
        sensorToEntry.add(enteredBoot-stamp);acquisition.add(acquiredNano-enteredNano);
        bootMinusNano.add(enteredBoot-enteredNano);
        if(called){dispatch.add(sinkStartNano-acquiredNano);sink.add(doneNano-sinkStartNano);}
        if(lastEntry!=Long.MIN_VALUE)gap.add(enteredNano-lastEntry);lastEntry=enteredNano;
        int i=imageNext;imageNext=(i+1)%imageStamp.length;
        imageStamp[i]=stamp;imageAt[i]=acquiredNano;matched[i]=false;
        for(int j=0;j<metadataStamp.length;j++)if(stamp>0&&metadataStamp[j]==stamp){
            resultToImage.add(acquiredNano-metadataAt[j]);matches++;matched[i]=true;break;
        }
    }
    synchronized void metadata(long stamp,long callbackNano,long exposureNs,long durationNs,int depth) {
        metadataCallbacks++;
        if(exposureNs>0)exposure.add(exposureNs);if(durationNs>0)duration.add(durationNs);maxDepth=Math.max(maxDepth,depth);
        if(stamp<=0){metadataMissing++;return;}
        metadataStamp[metaNext]=stamp;metadataAt[metaNext]=callbackNano;metaNext=(metaNext+1)%metadataStamp.length;
        for(int i=0;i<imageStamp.length;i++)if(imageStamp[i]==stamp&&!matched[i]){
            resultToImage.add(imageAt[i]-callbackNano);matches++;matched[i]=true;break;
        }
    }
    synchronized void metadataError(){metadataErrors++;}
    synchronized void statusCost(long value){status.add(value);}
    synchronized String take(int stream) {
        String out="{\"stream\":"+stream+",\"declared_timestamp_source\":"+source
            +",\"images\":"+images+",\"sink_calls\":"+sinkCalls+",\"throttled\":"+skipped
            +",\"stamp_to_callback_boot\":"+sensorToEntry.take()+",\"callback_to_acquire\":"+acquisition.take()
            +",\"acquire_to_sink_start\":"+dispatch.take()+",\"sink_call\":"+sink.take()+",\"callback_gap\":"+gap.take()+",\"boot_minus_nano\":"+bootMinusNano.take()
            +",\"metadata_callbacks\":"+metadataCallbacks+",\"metadata_stamp_missing\":"+metadataMissing
            +",\"metadata_errors\":"+metadataErrors+",\"matched_metadata\":"+matches
            +",\"result_to_image_callback\":"+resultToImage.take()+",\"exposure\":"+exposure.take()
            +",\"frame_duration\":"+duration.take()+",\"max_pipeline_depth\":"+maxDepth
            +",\"status_cost\":"+status.take()+",\"image_stamp_step\":"+stampStep.take()
            +",\"image_stamp_order_faults\":"+stampOrderFaults
            +",\"stamp_span_ns\":"+(images==0?0:finalStamp-firstStamp)
            +",\"callback_boot_span_ns\":"+(images==0?0:finalCallbackBoot-firstCallbackBoot)
            +",\"stamp_vs_callback_span_ratio\":"+(images<2||finalCallbackBoot<=firstCallbackBoot?"null":Double.toString((double)(finalStamp-firstStamp)/(finalCallbackBoot-firstCallbackBoot)))
            +",\"optical_age_verified\":false}";
        images=sinkCalls=skipped=metadataCallbacks=metadataMissing=metadataErrors=matches=0;maxDepth=-1;stampOrderFaults=0;
        return out;
    }
}
