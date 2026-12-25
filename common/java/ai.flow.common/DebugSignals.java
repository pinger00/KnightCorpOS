package ai.flow.common;
import java.util.concurrent.atomic.AtomicLong;
/** O(1) counters only. No Android dependencies, files, positions or frame contents. */
public final class DebugSignals {
    public static final class SignalEvent {public final String event,detail;public final long monotonicNs;SignalEvent(String event,String detail){this.event=event;this.detail=detail;this.monotonicNs=System.nanoTime();}}
    public static final java.util.concurrent.ArrayBlockingQueue<SignalEvent> events=new java.util.concurrent.ArrayBlockingQueue<>(64);
    public static final AtomicLong eventDrops=new AtomicLong();
    public static volatile String stage="unknown";
    public static void event(String name,String detail){if(enabled&&!events.offer(new SignalEvent(name,detail)))eventDrops.incrementAndGet();}
    public static volatile boolean enabled=false, thermalPaused=false, heatPaused=false, parkedPaused=false, napAsleep=false, recording=false, workloadActive=false, placing=false, noCharge=false;
    public static volatile String cameraSource="unknown", lastReason="none";
    public static final AtomicLong cameraFrames=new AtomicLong(), previewFrames=new AtomicLong(), modelFrames=new AtomicLong();
    public static volatile long lastCameraNs, lastPreviewNs, lastModelNs, gpsReceivedNs;
    public static volatile double modelMs=Double.NaN, gpsInitialAgeS=Double.NaN, gpsAccuracyM=Double.NaN, gpsSpeedMps=Double.NaN;
    public static void cameraFrame(){if(enabled){lastCameraNs=System.nanoTime();cameraFrames.incrementAndGet();}}
    public static void previewFrame(){if(enabled){lastPreviewNs=System.nanoTime();previewFrames.incrementAndGet();}}
    public static void modelFrame(double ms){if(enabled){modelMs=ms;lastModelNs=System.nanoTime();modelFrames.incrementAndGet();}}
    public static void gps(double initialAgeS,double accuracy){gps(initialAgeS,accuracy,Double.NaN);}
    public static void gps(double initialAgeS,double accuracy,double speedMps){if(enabled){gpsInitialAgeS=initialAgeS;gpsAccuracyM=accuracy;gpsSpeedMps=speedMps;gpsReceivedNs=System.nanoTime();}}
    public static double gpsSpeedKmh(double ageS,double speedMps){return Double.isFinite(ageS)&&ageS>=0&&ageS<=3&&Double.isFinite(speedMps)&&speedMps>=0?speedMps*3.6:Double.NaN;}
}
