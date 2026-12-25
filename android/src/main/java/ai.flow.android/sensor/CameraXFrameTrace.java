package ai.flow.android.sensor;

/** Optional bounded metadata join; no pixels, camera requests or clock correction.
 * Exact timestamp matches only. Matching callbacks does not prove optical age.
 */
final class CameraXFrameTrace {
    private static final int CAPACITY=64;
    private final long[] imageStamp=new long[CAPACITY],imageNano=new long[CAPACITY],
        metaStamp=new long[CAPACITY],metaNano=new long[CAPACITY],pairedStamp=new long[CAPACITY];
    private int imageNext,metaNext,pairedNext,source=-1;
    private long images,results,matches,imageEvicted,metaEvicted,missingImage,missingMeta,duplicates,errors;
    private long lastReport=Long.MIN_VALUE,lastImageStamp=Long.MIN_VALUE,imageOrderFaults;
    private final CameraIngressTrace.Stat sensorToImage=new CameraIngressTrace.Stat(),
        sensorToResult=new CameraIngressTrace.Stat(),resultToImage=new CameraIngressTrace.Stat(),
        bootMinusNano=new CameraIngressTrace.Stat(),exposure=new CameraIngressTrace.Stat(),
        frameDuration=new CameraIngressTrace.Stat(),imageStep=new CameraIngressTrace.Stat();
    private int maxDepth=-1;

    synchronized void source(int value){source=value;}
    private boolean wasPaired(long stamp){
        for(long old:pairedStamp)if(old==stamp)return true;
        return false;
    }
    private void pair(long stamp,long imageAt,long resultAt){
        resultToImage.add(imageAt-resultAt);matches++;
        pairedStamp[pairedNext]=stamp;pairedNext=(pairedNext+1)%CAPACITY;
    }
    synchronized void image(long stamp,long callbackNano,long callbackBoot){
        images++;bootMinusNano.add(callbackBoot-callbackNano);
        if(stamp<=0){missingImage++;return;}
        sensorToImage.add(callbackBoot-stamp);
        if(lastImageStamp!=Long.MIN_VALUE){imageStep.add(stamp-lastImageStamp);if(stamp<=lastImageStamp)imageOrderFaults++;}
        lastImageStamp=stamp;
        if(wasPaired(stamp)){duplicates++;return;}
        for(int i=0;i<CAPACITY;i++){
            if(imageStamp[i]==stamp){duplicates++;return;}
            if(metaStamp[i]==stamp){pair(stamp,callbackNano,metaNano[i]);metaStamp[i]=0;return;}
        }
        if(imageStamp[imageNext]!=0)imageEvicted++;
        imageStamp[imageNext]=stamp;imageNano[imageNext]=callbackNano;imageNext=(imageNext+1)%CAPACITY;
    }
    synchronized void metadata(long stamp,long callbackNano,long callbackBoot,long exposureNs,long durationNs,int depth){
        results++;if(exposureNs>0)exposure.add(exposureNs);if(durationNs>0)frameDuration.add(durationNs);
        maxDepth=Math.max(maxDepth,depth);
        if(stamp<=0){missingMeta++;return;}
        sensorToResult.add(callbackBoot-stamp);
        if(wasPaired(stamp)){duplicates++;return;}
        for(int i=0;i<CAPACITY;i++){
            if(metaStamp[i]==stamp){duplicates++;return;}
            if(imageStamp[i]==stamp){pair(stamp,imageNano[i],callbackNano);imageStamp[i]=0;return;}
        }
        if(metaStamp[metaNext]!=0)metaEvicted++;
        metaStamp[metaNext]=stamp;metaNano[metaNext]=callbackNano;metaNext=(metaNext+1)%CAPACITY;
    }
    synchronized void metadataError(){errors++;}
    synchronized String takeIfDue(long now){
        if(lastReport==Long.MIN_VALUE){lastReport=now;return null;}
        if(now-lastReport<5_000_000_000L)return null;
        lastReport=now;return take();
    }
    synchronized String take(){
        int pendingImages=0,pendingResults=0;
        for(int i=0;i<CAPACITY;i++){if(imageStamp[i]>0)pendingImages++;if(metaStamp[i]>0)pendingResults++;}
        String out="{\"route\":\"camerax\",\"declared_timestamp_source\":"+source
            +",\"images\":"+images+",\"metadata_callbacks\":"+results+",\"exact_matches\":"+matches
            +",\"missing_image_stamp\":"+missingImage+",\"missing_metadata_stamp\":"+missingMeta
            +",\"duplicates_within_retention\":"+duplicates+",\"metadata_errors\":"+errors
            +",\"unmatched_images_evicted\":"+imageEvicted+",\"unmatched_metadata_evicted\":"+metaEvicted
            +",\"pending_images\":"+pendingImages+",\"pending_metadata\":"+pendingResults
            +",\"sensor_stamp_to_image_boot\":"+sensorToImage.take()
            +",\"sensor_stamp_to_result_boot\":"+sensorToResult.take()
            +",\"result_to_image_callback\":"+resultToImage.take()
            +",\"boot_minus_nano\":"+bootMinusNano.take()+",\"exposure\":"+exposure.take()
            +",\"frame_duration\":"+frameDuration.take()+",\"max_pipeline_depth\":"+maxDepth
            +",\"image_stamp_step\":"+imageStep.take()+",\"image_stamp_order_faults\":"+imageOrderFaults
            +",\"optical_age_verified\":false}";
        images=results=matches=imageEvicted=metaEvicted=missingImage=missingMeta=duplicates=errors=imageOrderFaults=0;
        maxDepth=-1;return out;
    }
}
