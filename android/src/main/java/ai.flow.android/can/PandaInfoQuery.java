package ai.flow.android.can;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.*;
import java.util.function.BooleanSupplier;
import java.util.function.LongSupplier;

/** Explicit bounded metadata reads, independent of the recorder's write gate.
 * No ECU diagnostic/CAN transmission, reset, flash, heartbeat disable or mode
 * change. The caller must ALREADY own the passive recorder connection.
 *
 * The reads are done ONE PER CALL through {@link Stepper}, so the recorder can drain the bulk endpoint and keep its
 * heartbeat between two reads instead of stopping for all ten in a row. Firmware 2b70e283 checked: C1 hw_type 1 B, C2
 * can_health v5 64 B (only refreshes error registers, bus_off_cnt may count up), D3/D4 the two halves of the 128 B
 * signature (read-only copy of flash), D6 git version (shorter than 64 B), DD versions 3 B. rx_buffer_overflow (health
 * offset 24) before/after says whether the panda's own receive queue overflowed while we were asking; 0 there does NOT
 * prove the phone saw every frame (loss_free_proven stays false).
 * */
public final class PandaInfoQuery {
    private PandaInfoQuery(){}
    public interface Reader { byte[] read(int request,int value,int length)throws Exception; }
    public static void allowed(int type,int request,int value,int index,int length){
        boolean ok=type==0xC0&&index==0&&value==0&&(
            (request==0xDD&&length==3)||(request==0xD2&&(length==PandaProtocol.healthSize(16)||length==PandaProtocol.healthSize(18)))||(request==0xC1&&length==1)
            ||((request==0xD6||request==0xD3||request==0xD4)&&length==64));
        ok|=type==0xC0&&request==0xC2&&value>=0&&value<=2&&index==0&&length==64;
        if(!ok)throw new SecurityException("Solo lecturas de identificación/salud de la Panda");
    }
    public static final class PassiveViolation extends Exception { PassiveViolation(){super("La Panda no está en SILENT sin controles");} }

    static final long DEADLINE_NS=5_000_000_000L;
    /** Health v16 offset 24: frames the panda dropped because its USB receive queue was full. */
    static long rxOverflow(byte[] health){return PandaProtocol.u32(health,24);}

    private static void check(int req,int length,byte[] b){
        if(b==null||b.length==0||(req!=0xD6&&b.length!=length)||b.length>length)throw new IllegalStateException("Respuesta incompleta 0x"+Integer.toHexString(req));
    }
    private static Map<String,Object> health(byte[] bytes)throws Exception{
        PandaProtocol.Health h=PandaProtocol.parseHealth(bytes,bytes.length);if(!h.listening())throw new PassiveViolation();
        Map<String,Object> m=new LinkedHashMap<>();m.put("raw_hex",hex(bytes));m.put("uptime_s",h.uptime);m.put("voltage_mv",h.voltageMv);
        m.put("faults",h.faults);m.put("ignition_line",h.ignitionLine);m.put("ignition_can",h.ignitionCan);
        m.put("controls_allowed",h.controlsAllowed);m.put("safety_mode",h.safetyMode);m.put("power_save",h.powerSave);m.put("heartbeat_lost",h.heartbeatLost);
        m.put("rx_buffer_overflow",rxOverflow(bytes));return m;
    }

    /** The ten reads as a plan; {@link #step} does exactly one and returns true when everything is read. */
    public static final class Stepper {
        private static final int[][] PLAN={{0xDD,0,3},{0xD2,0,0},{0xC1,0,1},{0xD6,0,64},{0xD3,0,64},{0xD4,0,64},
                                           {0xC2,0,64},{0xC2,1,64},{0xC2,2,64},{0xD2,0,0}};
        private final LongSupplier clock;private final BooleanSupplier cancel;
        private final long start,deadline;private int next;private long slowestNs;
        private final Map<String,Object> out=new LinkedHashMap<>();
        private final byte[] signature=new byte[128];
        private final List<Map<String,Object>> buses=new ArrayList<>();
        private long overflowBefore=-1;
        private int healthLength;
        public Stepper(LongSupplier clock,BooleanSupplier cancel){
            this.clock=clock;this.cancel=cancel;start=clock.getAsLong();deadline=Math.addExact(start,DEADLINE_NS);
        }
        public boolean done(){return next>=PLAN.length;}
        public int reads(){return next;}
        public long startedNs(){return start;}
        public boolean step(Reader r)throws Exception{
            if(done())return true;
            if(cancel.getAsBoolean())throw new InterruptedException("Captura cancelada");
            if(clock.getAsLong()>=deadline)throw new IllegalStateException("Tiempo de consulta agotado");
            int req=PLAN[next][0],value=PLAN[next][1],length=req==0xD2 ? healthLength : PLAN[next][2];
            allowed(0xC0,req,value,0,length);
            long a=clock.getAsLong();byte[] b=r.read(req,value,length);slowestNs=Math.max(slowestNs,clock.getAsLong()-a);
            check(req,length,b);
            if(cancel.getAsBoolean())throw new InterruptedException("Captura cancelada");
            switch(next){
                case 0:out.put("health_packet_version",b[0]&255);out.put("can_packet_version",b[1]&255);out.put("can_health_packet_version",b[2]&255);
                    healthLength=PandaProtocol.healthSize(b[0]&255);
                    if(healthLength==0||(b[1]&255)!=4||(b[2]&255)!=5)throw new IllegalStateException("Formato de firmware no compatible; no se modifica");break;
                case 1:out.put("health_before",health(b));overflowBefore=rxOverflow(b);break;
                case 2:out.put("hardware_type",b[0]&255);break;
                case 3:out.put("firmware_label",new String(b,StandardCharsets.UTF_8).replace("\u0000","").trim());break;
                case 4:System.arraycopy(b,0,signature,0,64);break;
                case 5:System.arraycopy(b,0,signature,64,64);
                    out.put("signature_hex",hex(signature));out.put("signature_sha256",hex(MessageDigest.getInstance("SHA-256").digest(signature)));
                    out.put("signature_is_full_firmware_backup",false);break;
                case 6:case 7:case 8:{Map<String,Object> m=new LinkedHashMap<>();m.put("bus",value);m.put("health_v5_raw_hex",hex(b));buses.add(m);
                    if(next==8)out.put("buses",buses);break;}
                case 9:{out.put("health_after",health(b));long after=rxOverflow(b);
                    out.put("rx_buffer_overflow_during_query",after-overflowBefore);break;}
                default:throw new IllegalStateException("plan");
            }
            next++;
            return done();
        }
        /** What was read so far, for a cancelled or failed query (never claims completeness). */
        public Map<String,Object> partial(){
            Map<String,Object> m=new LinkedHashMap<>(out);if(!buses.isEmpty()&&!m.containsKey("buses"))m.put("buses",new ArrayList<>(buses));
            m.put("started_ns",start);m.put("queries_done",next);m.put("queries",PLAN.length);m.put("complete",false);
            m.put("can_transmissions",0);m.put("control_ready",false);return m;
        }
        public Map<String,Object> result(){
            if(!done())throw new IllegalStateException("consulta sin terminar");
            out.put("started_ns",start);out.put("finished_ns",clock.getAsLong());out.put("queries",PLAN.length);
            out.put("slowest_read_ms",slowestNs/1e6);
            out.put("can_transmissions",0);out.put("control_ready",false);return out;
        }
    }

    /** All reads back to back (PC tests only; the recorder uses Stepper so it keeps draining between reads). */
    public static Map<String,Object> capture(Reader r,LongSupplier clock,BooleanSupplier cancel)throws Exception{
        Stepper s=new Stepper(clock,cancel);while(!s.step(r)){}return s.result();
    }
    private static String hex(byte[] a){StringBuilder s=new StringBuilder(a.length*2);for(byte b:a)s.append(String.format(Locale.ROOT,"%02x",b&255));return s.toString();}
}
