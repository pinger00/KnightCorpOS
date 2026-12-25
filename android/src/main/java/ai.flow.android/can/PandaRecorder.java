package ai.flow.android.can;

import android.app.PendingIntent;
import android.content.Context;
import android.content.Intent;
import android.hardware.usb.UsbConstants;
import android.hardware.usb.UsbDevice;
import android.hardware.usb.UsbDeviceConnection;
import android.hardware.usb.UsbEndpoint;
import android.hardware.usb.UsbInterface;
import android.hardware.usb.UsbManager;
import android.os.Handler;
import android.os.Looper;
import android.os.StatFs;
import android.os.SystemClock;
import android.widget.Toast;

import java.io.BufferedWriter;
import java.io.File;
import java.io.FileOutputStream;
import java.io.OutputStreamWriter;
import java.nio.charset.StandardCharsets;
import java.text.SimpleDateFormat;
import java.util.Date;
import java.util.List;
import java.util.Locale;

import ai.flow.common.CanStatus;

/**
 * Records the car's CAN from the panda over the phone's USB, LISTENING ONLY (PrexPilot 1.19). Same steps and file format as
 * can-lectura/grabar.py, so the PC tools read it unchanged:
 *   SILENT first; packet versions must be health 16 or 18 (1.40) / CAN 4; health silent with no controls; heartbeat (every 0.5 s
 *   from here on, never «engaged») and power saving off, USB stream reset; health again; one second of old queued
 *   frames dropped; then record. Unlike grabar.py it does NOT disable the heartbeat check (see PandaProtocol).
 * Every second: health (stop for good unless still silent with no controls), supply voltage, clocks, flush.
 * A frame the panda tried to SEND (returned/rejected) stops recording for good. A corrupt USB stream or a lost
 * device ends the file and starts over with a new one when the panda answers again.
 * Off unless /sdcard/flowpilot/can-grabar exists. Files: Download/prexpilot/can/AAAA-MM-DD_HH-MM-SS.csv.
 * Clock lines «# reloj,t_s,nano_ns,wall_ms» tie t_s to System.nanoTime (black box, pipeline) and to wall time
 * (output rows), so nothing has to be aligned by the gyroscope afterwards.
 * */
public final class PandaRecorder {
    public static final String FLAG = "/sdcard/flowpilot/can-grabar";
    static final String DIR = "/sdcard/Download/prexpilot/can";
    static final String ACTION_PERMISSION = "ai.flow.android.can.USB_PERMISSION";
    static final long MIN_FREE_BYTES = 2L * 1024 * 1024 * 1024;
    static final double DRAIN_S = 1.0;
    static final int CTRL_TIMEOUT_MS = 500;
    /** Heartbeat period: the firmware gives up after 2 s with ignition off, 5 s with it on. */
    static final long HEARTBEAT_NS = 500_000_000L;

    private static volatile boolean started;
    private static volatile PandaRecorder instance;
    private volatile String activeSession;
    private InfoJob pendingInfo, executingInfo;
    public static final class InfoJob {
        public volatile boolean finished,cancelled,executing;
        public volatile java.util.Map<String,Object> data;
        public volatile String error;
    }
    public static InfoJob requestInfo(){
        PandaRecorder r=instance;InfoJob j=new InfoJob();
        if(r==null||r.stoppedForGood){j.error="Lector CAN apagado o parado";j.finished=true;return j;}
        synchronized(r){if(r.pendingInfo!=null||r.executingInfo!=null){j.error="Hay otra captura de Panda en curso";j.finished=true;}else r.pendingInfo=j;}
        return j;
    }
    public static void cancelInfo(InfoJob j){
        if(j==null)return;j.cancelled=true;PandaRecorder r=instance;
        if(r!=null)synchronized(r){if(r.pendingInfo==j){r.pendingInfo=null;j.error="Captura cancelada";j.finished=true;}}
    }
    public static String sessionId(){PandaRecorder r=instance;return r==null?null:r.activeSession;}
    private void noPandaInfo(String error){
        synchronized(this){if(pendingInfo!=null){pendingInfo.error=error;pendingInfo.finished=true;pendingInfo=null;}}
    }
    /** Paso 2: only while a query job runs, three finite windows:
     *  antes = 2 s after the request and before the first read; durante = the 10 reads, ONE per loop turn between bulk
     *  reads (heartbeat and drain go on); despues = 2 s after the last read. Outside a job nothing is measured or kept. */
    static final int INFO_TIMEOUT_MS = 100;
    static final long INFO_WINDOW_NS = 2_000_000_000L;
    /** Receipt metrics, kept by the recorder thread only: frames per bus and the largest pause between batches. */
    static final class Metrics {
        final long[] bus=new long[4]; long batches, maxGapNs, maxBulkIntervalNs;
        void add(Metrics o){for(int i=0;i<4;i++)bus[i]+=o.bus[i];batches+=o.batches;maxGapNs=Math.max(maxGapNs,o.maxGapNs);maxBulkIntervalNs=Math.max(maxBulkIntervalNs,o.maxBulkIntervalNs);}
        java.util.Map<String,Object> json(long ns){
            java.util.Map<String,Object> m=new java.util.LinkedHashMap<>();
            m.put("ventana_ms",ns/1e6);
            java.util.Map<String,Object> b=new java.util.LinkedHashMap<>();for(int i=0;i<4;i++)if(bus[i]>0||i<3)b.put(i==3?"otros":String.valueOf(i),bus[i]);
            m.put("tramas_por_bus",b);m.put("lotes_usb",batches);
            m.put("mayor_pausa_entre_lotes_con_tramas_ms",maxGapNs/1e6);m.put("mayor_intervalo_entre_lecturas_bulk_ms",maxBulkIntervalNs/1e6);
            return m;
        }
    }
    private enum Phase { ANTES, DURANTE, DESPUES }
    private Phase phase;
    private Metrics current;
    private final java.util.Map<String,Object> windows=new java.util.LinkedHashMap<>();
    private PandaInfoQuery.Stepper stepper;
    private long phaseStartNs, requestNs, lastBatchNs, lastBulkNs;
    private InfoJob runningJob;

    /** Called by the loop after every bulk read; does nothing unless a query job is running. */
    private void account(java.util.List<PandaProtocol.Frame> fs,long now,long bulkStartNs){
        Metrics m=current;
        if(m==null)return;
        long bulkInterval=lastBulkNs==0?0:bulkStartNs-lastBulkNs;lastBulkNs=bulkStartNs;
        m.maxBulkIntervalNs=Math.max(m.maxBulkIntervalNs,bulkInterval);
        if(fs.isEmpty())return;
        if(lastBatchNs!=0)m.maxGapNs=Math.max(m.maxGapNs,now-lastBatchNs);
        lastBatchNs=now;m.batches++;
        for(PandaProtocol.Frame f:fs)m.bus[f.bus>=0&&f.bus<3?f.bus:3]++;
    }
    private void nextPhase(Phase p,long now){
        if(current!=null)windows.put(phase.name().toLowerCase(Locale.ROOT),current.json(now-phaseStartNs));
        phase=p;phaseStartNs=now;current=p==null?null:new Metrics();
    }

    private void serviceInfo(Guard g,String serial,BufferedWriter out,long t0)throws Stop,java.io.IOException{
        InfoJob j=runningJob;
        if(j==null){
            synchronized(this){j=pendingInfo;if(j==null)return;pendingInfo=null;executingInfo=j;j.executing=true;}
            runningJob=j;stepper=null;windows.clear();lastBatchNs=0;lastBulkNs=0;
            requestNs=System.nanoTime();nextPhase(Phase.ANTES,requestNs);
            out.write("# consulta_panda,"+PandaProtocol.time4(secs(requestNs-t0))+",inicio_antes_2s\n");
        }
        try{
            if(j.cancelled)throw new InterruptedException("Captura cancelada");
            long now=System.nanoTime();
            switch(phase){
                case ANTES:
                    if(now-phaseStartNs<INFO_WINDOW_NS)return;
                    nextPhase(Phase.DURANTE,now);
                    stepper=new PandaInfoQuery.Stepper(System::nanoTime,()->runningJob!=null&&runningJob.cancelled);
                    out.write("# consulta_panda,"+PandaProtocol.time4(secs(now-t0))+",primera_lectura\n");
                    // fall through: first read in this same turn
                case DURANTE: {
                    // One read only; the loop drains the bulk endpoint and sends the heartbeat before the next one.
                    boolean done=stepper.step((request,value,length)->{
                        PandaInfoQuery.allowed(PandaProtocol.REQUEST_IN,request,value,0,length);
                        byte[] b=new byte[length];int n=g.c.controlTransfer(PandaProtocol.REQUEST_IN,request,value,0,b,length,INFO_TIMEOUT_MS);
                        if(n<=0)throw new IllegalStateException("La Panda no respondió a la consulta 0x"+Integer.toHexString(request));
                        return java.util.Arrays.copyOf(b,n);
                    });
                    if(!done)return;
                    long end=System.nanoTime();
                    out.write("# consulta_panda,"+PandaProtocol.time4(secs(end-t0))+",ultima_lectura,lecturas="+stepper.reads()
                            +",ms="+String.format(Locale.ROOT,"%.1f",(end-phaseStartNs)/1e6)
                            +",max_ms_sin_vaciar="+String.format(Locale.ROOT,"%.1f",current.maxBulkIntervalNs/1e6)+"\n");
                    nextPhase(Phase.DESPUES,end);
                    return;
                }
                case DESPUES: {
                    if(now-phaseStartNs<INFO_WINDOW_NS)return;
                    nextPhase(null,now);
                    java.util.Map<String,Object> d=stepper.result();
                    finishData(d,serial);
                    out.write("# consulta_panda,"+PandaProtocol.time4(secs(System.nanoTime()-t0))+",fin,desbordes_rx="+d.get("rx_buffer_overflow_during_query")+"\n");
                    j.data=d;
                    endInfo(j,null);
                    return;
                }
            }
        }catch(PandaInfoQuery.PassiveViolation unsafe){failInfo(j,serial,unsafe.getMessage(),out,t0);throw new Stop(unsafe.getMessage());}
        catch(Exception failure){
            failInfo(j,serial,failure.getMessage()==null?failure.toString():failure.getMessage(),out,t0);
        }
    }
    /** Common fields; the overflow delta is collected, never turned into «loss free». */
    private void finishData(java.util.Map<String,Object> d,String serial){
        java.util.Map<String,Object> r=new java.util.LinkedHashMap<>(windows);
        r.put("nota","ventanas finitas solo durante esta consulta; tiempos de recepción en el móvil, no del coche");
        d.put("recepcion_can",r);
        Object delta=d.get("rx_buffer_overflow_during_query");
        d.put("perdidas_demostradas",delta instanceof Number&&((Number)delta).longValue()>0);
        d.put("loss_free_proven",false);
        d.put("serial",serial);d.put("session",activeSession);
    }
    /** Error or cancel in any window: keep what was already read, say where it stopped. */
    private void failInfo(InfoJob j,String serial,String error,BufferedWriter out,long t0)throws java.io.IOException{
        long now=System.nanoTime();
        String where=phase==null?"?":phase.name().toLowerCase(Locale.ROOT);
        if(phase!=null)nextPhase(null,now);
        java.util.Map<String,Object> d=stepper==null?new java.util.LinkedHashMap<>():stepper.partial();
        finishData(d,serial);
        d.put("parcial",true);d.put("parado_en",where);d.put("lecturas_hechas",stepper==null?0:stepper.reads());
        j.data=d;
        try{out.write("# consulta_panda,"+PandaProtocol.time4(secs(now-t0))+",error,"+where+","+String.valueOf(error).replace('\n',' ').replace(',',';')+"\n");}
        finally{endInfo(j,error);}
    }
    private void endInfo(InfoJob j,String error){
        if(error!=null)j.error=error;
        runningJob=null;stepper=null;phase=null;current=null;windows.clear();lastBatchNs=0;lastBulkNs=0;
        synchronized(this){executingInfo=null;}
        j.executing=false;j.finished=true; // publish completion only AFTER all extra observers are detached
    }
    private final Context context;
    private final UsbManager usb;
    private final SteeringExitAudio steeringAudio;
    private final Handler main = new Handler(Looper.getMainLooper());
    private volatile boolean stoppedForGood;
    private long lastPermissionAskMs;

    private PandaRecorder(Context context) {
        this.context = context.getApplicationContext();
        this.usb = this.context.getSystemService(UsbManager.class);
        this.steeringAudio = new SteeringExitAudio(this.context);
    }

    /** Called once from AndroidLauncher. Does nothing without the flag file. */
    public static synchronized void startIfEnabled(Context context) {
        if (started) return;
        if (!new File(FLAG).exists()) { CanStatus.set("apagado", "sin marca " + FLAG); return; }
        started = true;
        PandaRecorder r = new PandaRecorder(context);
        instance=r;
        Thread t = new Thread(r::run, "prexpilot-can");
        t.setDaemon(true);
        t.start();
    }

    private void run() {
        CanStatus.set("esperando", "busca la panda por USB");
        int failures = 0;
        while (!stoppedForGood) {
            long began = SystemClock.elapsedRealtime();
            try {
                // 1.45: while «PrexPilot EPAS» is open the panda is its own (EpasActivity.LOCK): do not take it.
                if (EpasActivity.lockActive()) { CanStatus.set("cedida", "panda en uso por PrexPilot EPAS"); sleep(2000); continue; }
                UsbDevice d = findPanda();
                if (d == null) { noPandaInfo("Panda no conectada"); CanStatus.set("esperando", morePandas ? "hay más de una panda" : "panda no conectada"); failures = 0; sleep(2000); continue; }
                if (!usb.hasPermission(d)) { noPandaInfo("Falta aceptar el permiso USB de la Panda"); askPermission(d); sleep(2000); continue; }
                session(d);
            } catch (Stop s) {
                stoppedForGood = true;
                CanStatus.set("parado", s.getMessage());
                event("can_parado", s.getMessage());
                toast("CAN parado: " + s.getMessage());
            } catch (Throwable e) {
                CanStatus.set("reconectando", String.valueOf(e));
                event("can_reconecta", String.valueOf(e));
                // A session that failed within a minute counts; the wait grows to 30 s so a flaky cable or a stream
                // that keeps failing does not open a new file every few seconds. A long good session resets it.
                failures = SystemClock.elapsedRealtime() - began < 60_000 ? failures + 1 : 0;
                sleep(Math.min(30_000L, 2000L << Math.min(failures, 4)));
            }
        }
    }

    private boolean morePandas;   // 1.36: findPanda's reason survives run()'s status line
    private UsbDevice findPanda() {
        UsbDevice found = null; morePandas = false;
        for (UsbDevice d : usb.getDeviceList().values()) {
            if (!PandaProtocol.isPanda(d.getVendorId(), d.getProductId())) continue;
            if (found != null) { morePandas = true; return null; }
            found = d;
        }
        return found;
    }

    private void askPermission(UsbDevice d) {
        long now = SystemClock.elapsedRealtime();
        if (now - lastPermissionAskMs < 30_000) return;
        lastPermissionAskMs = now;
        CanStatus.set("permiso", "acepta el permiso USB de la panda (marca «usar siempre»)");
        int flags = android.os.Build.VERSION.SDK_INT >= 31 ? 0x02000000 /* FLAG_MUTABLE */ : 0;
        PendingIntent pi = PendingIntent.getBroadcast(context, 0, new Intent(ACTION_PERMISSION).setPackage(context.getPackageName()), flags);
        usb.requestPermission(d, pi);
    }

    /** One connection to the panda: one CSV file. Returns or throws when it ends; Stop ends recording for good. */
    private void session(UsbDevice d) throws Exception {
        if (PandaProtocol.isBootstub(d.getProductId())) throw new IllegalStateException("panda en bootstub: ni configurar ni reflashear; se reintenta");
        UsbInterface intf = d.getInterface(0);
        UsbEndpoint in = null, canOut = null;
        for (int i = 0; i < intf.getEndpointCount(); i++) {
            UsbEndpoint e = intf.getEndpoint(i);
            if (e.getAddress() == PandaProtocol.CAN_ENDPOINT_IN && e.getType() == UsbConstants.USB_ENDPOINT_XFER_BULK) in = e;
            // El de envío solo lo usa NAP en modo CONDUCIR (NapPandaIo, lista blanca, NapArming).
            if (e.getAddress() == 0x03 && e.getType() == UsbConstants.USB_ENDPOINT_XFER_BULK) canOut = e;
        }
        if (in == null) throw new IllegalStateException("la panda no tiene el punto de lectura CAN 0x81");
        UsbDeviceConnection c = usb.openDevice(d);
        if (c == null) throw new IllegalStateException("no se pudo abrir la panda");
        BufferedWriter out = null;
        StringBuilder sb = new StringBuilder(1 << 16);
        long t0 = 0, lastFrame = 0;
        String cause = "fin normal";
        NapPandaIo napIo = null;
        try {
            if (!c.claimInterface(intf, true)) throw new IllegalStateException("no se pudo reclamar la interfaz USB");
            Guard g = new Guard(c);
            // Identity BEFORE the first write: only the panda we expect is configured at all.
            String serial = c.getSerial(), expected = expectedSerial();
            if (serial == null) throw new IllegalStateException("la panda no da su número de serie: se reintenta");
            if (expected != null && !expected.equals(serial))
                throw new IllegalStateException("panda inesperada (" + serial + "), se esperaba " + expected + ": no se configura; se reintenta");
            g.out(PandaProtocol.SET_SAFETY_MODE, PandaProtocol.SAFETY_SILENT);   // first write
            byte[] v = g.in(PandaProtocol.PACKET_VERSIONS, 3);
            healthSize = PandaProtocol.healthSize(v[0] & 0xFF);   // 1.40: health 16 (58 B) or 18 (59 B, NAP firmware)
            if (healthSize == 0 || (v[1] & 0xFF) != PandaProtocol.CAN_PACKET_VERSION)
                throw new IllegalStateException("firmware de la panda con otro formato; se reintenta (salud " + (v[0] & 0xFF) + ", CAN " + (v[1] & 0xFF) + ")");
            health(g);
            g.out(PandaProtocol.HEARTBEAT, 0);       // keeps the panda awake while we read; it sleeps by itself when we go
            g.out(PandaProtocol.SET_POWER_SAVE, 0);
            g.out(PandaProtocol.COMMS_RESET, 0);
            PandaProtocol.Health h = health(g);

            PandaProtocol.Unpacker u = new PandaProtocol.Unpacker();
            byte[] buf = new byte[PandaProtocol.READ_SIZE];
            int dropped = 0;
            long t = System.nanoTime();
            long beat = t;
            while (System.nanoTime() - t < (long) (DRAIN_S * 1e9)) {
                int n = c.bulkTransfer(in, buf, buf.length, 100);
                if (n > 0) for (PandaProtocol.Frame f : u.feed(buf, n)) { refuseSent(f); dropped++; }
                else if (n < 0 && findPanda() == null) throw new IllegalStateException("panda desconectada al empezar");
                if (System.nanoTime() - beat >= HEARTBEAT_NS) { g.out(PandaProtocol.HEARTBEAT, 0); beat = System.nanoTime(); }
            }

            new File(DIR).mkdirs();
            String stamp = new SimpleDateFormat("yyyy-MM-dd_HH-mm-ss", Locale.ROOT).format(new Date());
            File file = new File(DIR, stamp + ".csv");
            for (int k = 2; file.exists(); k++) file = new File(DIR, stamp + "-" + k + ".csv");   // never overwrite
            out = new BufferedWriter(new OutputStreamWriter(new FileOutputStream(file), StandardCharsets.UTF_8), 1 << 16);
            t0 = System.nanoTime();
            lastFrame = t0;
            out.write("# PrexPilot PandaRecorder (como grabar.py), modo silencioso; inicio " + stamp.replace('_', ' ') + "\n");
            out.write("# panda: " + serial + "\n");
            out.write("# tension inicial mV: " + h.voltageMv + "\n");
            out.write("# descartadas al empezar: " + dropped + " tramas que la panda tenía en cola, de antes de grabar\n");
            out.write("# t_s de cada trama = System.nanoTime al RECIBIR su lote USB, menos el del inicio; no es la hora del coche ni quita la cola USB/FIFO\n");
            out.write("# reloj,t_s,nano_ns,wall_ms,ancho_ns: nano_ns es el punto medio de dos nanoTime adyacentes a la lectura de wall_ms; ancho_ns su separación\n");
            clock(out, t0);
            out.write("t_s,bus,id,data\n");
            activeSession=java.util.UUID.randomUUID().toString();
            napIo = new NapPandaIo(c, canOut);
            this.napIo = napIo;
            ai.flow.common.nap.NapLoop.pandaAttached(napIo, serial);
            CanStatus.startFile(file.getName());
            event("can_graba", file.getName());
            toast("CAN: grabando");

            long lastCheck = t0;
            beat = System.nanoTime();
            int errors = 0;
            boolean warned = false;
            while (!stoppedForGood) {
                serviceInfo(g,serial,out,t0);
                long bulkStart = System.nanoTime();
                int n = c.bulkTransfer(in, buf, buf.length, 100);
                long now = System.nanoTime();
                List<PandaProtocol.Frame> fs = java.util.Collections.emptyList();
                // Con NAP mandando, el latido es el suyo (10 Hz, «engaged» real): uno con engaged=0 le quitaría los controles.
                if (now - beat >= HEARTBEAT_NS) { if (!napIo.expectDriving) g.out(PandaProtocol.HEARTBEAT, 0); beat = now; }
                if (n > 0) {
                    errors = 0;
                    try { fs = u.feed(buf, n); }
                    catch (PandaProtocol.ChecksumException e) { cause = "suma de control incorrecta en el USB: nuevo fichero"; throw e; }
                    if (!fs.isEmpty()) {
                        String prefix = PandaProtocol.time4(secs(now - t0));
                        for (PandaProtocol.Frame f : fs) {
                            if (f.sent()) {
                                // Eco de lo que mandó NAP: al CSV y nada más (no es CAN del coche). Rechazada por la
                                // seguridad de la panda: se apunta (NAP la ignora). Cualquier otra: parar para siempre.
                                if (napIo.expectedEcho(f)) { PandaProtocol.csvLine(sb, prefix, f); continue; }
                                if (napIo.rejectedWhileDriving(f)) { napRejected++; if (napRejected == 1 || napRejected % 100 == 0) event("can_rechazada", String.format(Locale.ROOT, "0x%X x%d", f.address, napRejected)); PandaProtocol.csvLine(sb, prefix, f); continue; }
                            }
                            refuseSent(f);
                            ai.flow.common.PreflightCanWindow w=ai.flow.common.PreflightCanWindow.active;
                            if(w!=null)w.frame(activeSession,now,f.bus,f.address,f.data);
                            boolean exitSoundStarted = f.bus == 0 && f.address == 0x370
                                    && f.data.length == 8 && steeringAudio.observe(f.data);
                            MotorShare.frame(context, f.bus, f.address, f.data, now, exitSoundStarted);
                            try { ai.flow.common.nap.NapLoop.frame(f.bus, (int) f.address, f.data); } catch (Throwable e) { ai.flow.common.nap.NapLoop.disable(e); }   // 1.48: NAP en sombra (no transmite)
                            if(f.bus==0&&f.address==0x155&&f.data.length>=8){double kmh=(((f.data[5]&255)<<8)|(f.data[6]&255))*.01;if(kmh<300)CanStatus.carSpeed((float)(kmh/3.6),now);}
                            if(f.bus==0&&f.address==0x370&&f.data.length==8)CanStatus.steering(f.data,now);
                            if(f.bus==0&&f.address==0x318&&f.data.length>=8)CanStatus.indicator((f.data[7]>>2)&3,(f.data[7]>>4)&3,now);
                            PandaProtocol.csvLine(sb, prefix, f);
                        }
                        lastFrame = now; CanStatus.frames(fs.size(), now);
                    }
                    if (sb.length() > 60_000) { out.write(sb.toString()); sb.setLength(0); }
                }
                account(fs, now, bulkStart);
                if (n < 0) {
                    // 100 ms timeouts also return -1 on Android; only a device that is gone keeps failing for long.
                    if (++errors > 50 && findPanda() == null) { cause = "panda desconectada"; throw new IllegalStateException(cause); }
                }
                if (!warned && now - lastFrame > 5_000_000_000L) {
                    out.write("# aviso," + PandaProtocol.time4(secs(now - t0)) + ",5 s sin tramas\n");
                    CanStatus.set("sin tramas", "5 s sin tramas (¿coche dormido o cable?)");
                    warned = true;
                } else if (warned && lastFrame > now - 1_000_000_000L) { warned = false; CanStatus.startFile(file.getName()); }
                if (now - lastCheck >= 1_000_000_000L) {
                    if (EpasActivity.lockActive()) { cause = "panda cedida a PrexPilot EPAS"; throw new IllegalStateException(cause); }
                    out.write(sb.toString()); sb.setLength(0);
                    PandaProtocol.Health hh = health(g);
                    if (lastHealthOverflow != lastLoggedOverflow) {
                        out.write("# desbordes_rx," + PandaProtocol.time4(secs(System.nanoTime() - t0)) + "," + lastHealthOverflow + "\n");
                        lastLoggedOverflow = lastHealthOverflow;
                    }
                    if (hh.powerSave != 0) {
                        // The heartbeat was late (thread stalled > 2 s): the panda went to power save and its
                        // transceivers may be off. Say so in the file and wake them again.
                        out.write("# aviso," + PandaProtocol.time4(secs(System.nanoTime() - t0)) + ",la panda entró en ahorro (latido tardío): se reactiva\n");
                        event("can_ahorro", "latido tardío");
                        g.out(PandaProtocol.SET_POWER_SAVE, 0);
                    }
                    out.write("# tension," + PandaProtocol.time4(secs(System.nanoTime() - t0)) + "," + hh.voltageMv + "\n");
                    clock(out, t0);   // A fresh pair, AFTER the health read
                    out.flush();
                    CanStatus.voltage(hh.voltageMv);
                    if (new StatFs(DIR).getAvailableBytes() < MIN_FREE_BYTES) { cause = "menos de 2 GB libres"; throw new IllegalStateException(cause); }
                    lastCheck = now;
                }
            }
            cause = "grabación parada";
        } catch (Throwable e) {
            if ("fin normal".equals(cause)) cause = String.valueOf(e);
            throw e;
        } finally {
            if (napIo != null) { napIo.valid = false; ai.flow.common.nap.NapLoop.pandaDetached(napIo); }
            this.napIo = null;
            steeringAudio.endSession();
            activeSession=null;noPandaInfo("Terminó la conexión CAN");
            if(runningJob!=null){InfoJob rj=runningJob;
                if(phase!=null)nextPhase(null,System.nanoTime());
                java.util.Map<String,Object> pd=stepper==null?new java.util.LinkedHashMap<>():stepper.partial();
                finishData(pd,null);pd.put("parcial",true);rj.data=pd;
                endInfo(rj,"Terminó la conexión CAN durante la consulta");}
            ai.flow.common.PreflightCanWindow window=ai.flow.common.PreflightCanWindow.active;
            if(window!=null)window.invalidate("Terminó la conexión de la Panda durante la captura");
            if (out != null) {
                // What was already received is kept, and the file says how and when it ended.
                try {
                    out.write(sb.toString());
                    long end = System.nanoTime();
                    out.write("# fin," + PandaProtocol.time4(secs(end - t0)) + ",ultima_trama_t_s=" + PandaProtocol.time4(secs(lastFrame - t0))
                            + "," + cause.replace('\n', ' ') + "\n");
                    clock(out, t0);
                } catch (Exception ignored) { }
                try { out.close(); } catch (Exception ignored) { }
            }
            try { c.releaseInterface(intf); } catch (Exception ignored) { }
            c.close();
        }
    }

    /** «# reloj» with nanoTime read just before and just after the wall clock: same observation, width declared. */
    private static void clock(BufferedWriter out, long t0) throws java.io.IOException {
        long a = System.nanoTime();
        long wall = System.currentTimeMillis();
        long b = System.nanoTime();
        long mid = a + (b - a) / 2;
        out.write("# reloj," + String.format(Locale.ROOT, "%.6f", secs(mid - t0)) + "," + mid + "," + wall + "," + (b - a) + "\n");
    }

    /** The panda this app may configure: the flag file's first line if it has one, else none: no panda is touched until its owner registers it. */
    static String expectedSerial() {
        try (java.io.BufferedReader r = new java.io.BufferedReader(new java.io.FileReader(FLAG))) {
            String line = r.readLine();
            if (line != null && !line.trim().isEmpty()) return line.trim();
        } catch (Exception ignored) { }
        return "";
    }

    private static double secs(long ns) { return ns / 1e9; }

    private long lastHealthOverflow = -1, lastLoggedOverflow = -1;
    /** Bytes of this panda's health packet, from its packet version (58 for 16, 59 for 18). */
    private int healthSize = 58;
    private volatile NapPandaIo napIo;
    private long napRejected;
    private PandaProtocol.Health health(Guard g) throws Stop {
        byte[] raw = g.in(PandaProtocol.HEALTH, healthSize);
        PandaProtocol.Health h = PandaProtocol.parseHealth(raw, healthSize);
        lastHealthOverflow = PandaInfoQuery.rxOverflow(raw);   // panda receive queue full count (health v16 offset 24)
        // Con NAP mandando (CONDUCIR) la panda está en ELM327 o teslaPreap a propósito.
        NapPandaIo io = napIo;
        boolean napMode = io != null && io.expectDriving && (h.safetyMode == 3 || h.safetyMode == 37);
        if (!h.listening() && !napMode) throw new Stop("la panda no está en silencio sin controles (modo " + h.safetyMode + ", controles " + h.controlsAllowed + ")");
        return h;
    }

    private static void refuseSent(PandaProtocol.Frame f) throws Stop {
        if (f.sent()) throw new Stop(String.format(Locale.ROOT, "la panda intentó transmitir 0x%X en el bus %d", f.address, f.bus));
    }

    /** Every control transfer goes through PandaProtocol.checkAllowed; there is no way to send a CAN frame here. */
    private static final class Guard {
        final UsbDeviceConnection c;
        long lastHeartbeatNs;
        Guard(UsbDeviceConnection c) { this.c = c; }
        void out(int request, int value) {
            PandaProtocol.checkAllowed(PandaProtocol.REQUEST_OUT, request, value, 0);
            int r;
            synchronized (c) { r = c.controlTransfer(PandaProtocol.REQUEST_OUT, request, value, 0, null, 0, CTRL_TIMEOUT_MS); }
            if (r < 0) throw new IllegalStateException(String.format(Locale.ROOT, "la panda no respondió a 0x%02X", request));
            if(request==PandaProtocol.HEARTBEAT)lastHeartbeatNs=System.nanoTime();
        }
        byte[] in(int request, int length) {
            PandaProtocol.checkAllowed(PandaProtocol.REQUEST_IN, request, 0, 0);
            byte[] b = new byte[length];
            int r;
            synchronized (c) { r = c.controlTransfer(PandaProtocol.REQUEST_IN, request, 0, 0, b, length, CTRL_TIMEOUT_MS); }
            if (r != length) throw new IllegalStateException(String.format(Locale.ROOT, "respuesta 0x%02X de %d bytes, se esperaban %d", request, r, length));
            return b;
        }
    }

    /** Ends recording for good (the panda is not silent, or tried to send): needs a restart of the app. Only these
     * two safety causes; bootstub, unexpected serial, other firmware and low space retry with the 30 s backoff. */
    static final class Stop extends Exception { Stop(String m) { super(m); } }

    private static void sleep(long ms) { try { Thread.sleep(ms); } catch (InterruptedException ignored) { } }

    private void toast(String text) { main.post(() -> Toast.makeText(context, text, Toast.LENGTH_LONG).show()); }

    private static void event(String name, String reason) {
        try { ai.flow.android.debug.DebugRuntime.event(name, reason); } catch (Throwable ignored) { }
        System.out.println("PREXPILOT " + name + ": " + reason);
    }
}
