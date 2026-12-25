package ai.flow.common;

import java.util.*;

/** Bounded observer of frames ALREADY decoded by the passive CAN recorder.
 * No USB owner, read, TX, file, periodic task or model inference here.
 */
public final class PreflightCanWindow {
    public static volatile PreflightCanWindow active;
    private static final int[] IDS={0x370,0x108,0x118,0x20A,0x368,0x318,0x45,0x155};
    private final long start,end;
    private final String session;
    private final long[] count=new long[8],first=new long[8],last=new long[8],gap=new long[8];
    private String invalid;
    private double maxSpeed;
    private long epasAt;
    private double epasAngle;
    private int epasState=-1,epasError=-1;
    private boolean finished;
    private final Map<Integer,Long> busCounts=new TreeMap<>();
    private long allLast,allGap;
    public PreflightCanWindow(String session,long start,long duration){
        if(session==null||session.isEmpty()||start<0||duration<=0||duration>45_000_000_000L)throw new IllegalArgumentException("finite window");
        this.session=session;this.start=start;this.end=Math.addExact(start,duration);
    }
    public synchronized void frame(String source,long now,int bus,long address,byte[] data){
        if(finished||now<start||now>end)return;
        if(!session.equals(source)){invalid="Cambió la conexión de la Panda durante la captura";return;}
        if(allLast!=0&&now<allLast){invalid="Reloj CAN no creciente";return;}
        if(allLast!=0)allGap=Math.max(allGap,now-allLast);allLast=now;
        busCounts.put(bus,busCounts.getOrDefault(bus,0L)+1);
        if(bus!=0)return;
        for(int i=0;i<IDS.length;i++)if(address==IDS[i]){
            if(last[i]!=0){if(now<last[i]){invalid="Reloj CAN no creciente";return;}gap[i]=Math.max(gap[i],now-last[i]);}
            if(count[i]++==0)first[i]=now;last[i]=now;
            if(address==0x155&&data.length>=8)maxSpeed=Math.max(maxSpeed,(((data[5]&255)<<8)|(data[6]&255))*.01);
            if(address==0x370&&data.length==8){epasAt=now;epasAngle=((((data[4]&63)<<8)|(data[5]&255))-8192)*.1;epasState=(data[6]&255)>>5;epasError=(data[2]&255)>>4;}
            return;
        }
    }
    public synchronized void invalidate(String reason){if(!finished)invalid=reason;}
    public synchronized Map<String,Object> finish(long now){
        finished=true;if(active==this)active=null;
        List<Map<String,Object>> signals=new ArrayList<>();List<String> missing=new ArrayList<>(),stale=new ArrayList<>();
        for(int i=0;i<IDS.length;i++){
            Map<String,Object> m=new LinkedHashMap<>();String id=String.format(Locale.ROOT,"0x%03X",IDS[i]);
            m.put("id",id);m.put("frames",count[i]);m.put("first_receipt_ns",first[i]);m.put("last_receipt_ns",last[i]);
            m.put("largest_observed_gap_ms",gap[i]/1e6);
            m.put("first_receipt_delay_ms",count[i]>0?(first[i]-start)/1e6:null);
            m.put("last_receipt_age_ms",count[i]>0?(now-last[i])/1e6:null);
            m.put("observed_hz",last[i]>first[i]?(count[i]-1)*1e9/(last[i]-first[i]):null);
            signals.add(m);if(count[i]<3)missing.add(id);else if(now-last[i]>2_000_000_000L)stale.add(id);
        }
        Map<String,Object> out=new LinkedHashMap<>();
        out.put("session",session);out.put("started_ns",start);out.put("ended_ns",now);out.put("signals",signals);out.put("missing",missing);out.put("stale_at_end",stale);
        out.put("interrupted",invalid);out.put("max_observed_speed_kmh",maxSpeed);
        Map<String,Object> buses=new LinkedHashMap<>();for(Map.Entry<Integer,Long> e:busCounts.entrySet())buses.put(String.valueOf(e.getKey()),e.getValue());
        out.put("frames_by_bus",buses);out.put("largest_all_frame_receipt_gap_ms",allGap/1e6);
        out.put("loss_free_proven",false);
        out.put("epas_received_ns",epasAt);out.put("epas_internal_sas_deg",epasAt==0?null:epasAngle);
        out.put("epas_state",epasState);out.put("epas_error_code",epasError);
        out.put("sufficient",invalid==null&&missing.isEmpty()&&stale.isEmpty()&&now>=end);out.put("capture_active",false);
        out.put("can_timestamps","phone batch receipt, not ECU origin; FIFO delay not removed");
        out.put("control_ready",false);return out;
    }
}
