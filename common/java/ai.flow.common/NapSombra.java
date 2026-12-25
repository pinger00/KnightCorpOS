package ai.flow.common;

import java.io.File;
import java.io.FileWriter;
import java.io.IOException;
import java.io.Writer;
import java.util.ArrayDeque;
import java.util.Locale;

/**
 * NAP's steering in the phone, SHADOW ONLY (PrexPilot 1.45). For every published plan it works out what NAP would ask
 * the wheel for (NapLateral, checked against NAP's Python) with the car's speed from the CAN, and writes it next to
 * the real wheel angle. It sends nothing anywhere: no CAN, no panda, no actuator.
 *
 * On with /sdcard/flowpilot/nap-sombra (read at start). Output: Download/prexpilot/nap-sombra/<start>.jsonl, one line
 * per plan, in the format of sombra-coche/sombra_grabada.py, so analizar_grabada.py reads it as it is.
 * Without CAN speed or wheel angle (no panda, or older than 1 s / 0.5 s) the line is skipped and NAP's state reset, as
 * after a cut; also after 0.5 s without a plan. controlsd's 10 ms cycles are counted on the plans' arrival times.
 *
 * What it does NOT reproduce of live NAP: lagd's learned delay (fixed 0.35 s here), paramsd's learned steer ratio
 * (both 15 and 13.3 are written instead) and the road roll from locationd (0 here). Same as sombra_grabada.py.
 * Any exception disables it for the session (disable()); it must never stop the model thread.
 * */
public final class NapSombra {
    public static final boolean ENABLED = new File("/sdcard/flowpilot/nap-sombra").exists() || Boolean.getBoolean("prex.napsombra");
    static final long GAP_RESET_NS = 500_000_000L;
    static final File DIR = new File(System.getProperty("prex.napsombra.dir", "/sdcard/Download/prexpilot/nap-sombra"));

    private static final NapLateral nap15 = new NapLateral(15.0), nap133 = new NapLateral(13.3);
    private static long lastArrivalNs = Long.MIN_VALUE;
    private static final ArrayDeque<String> queue = new ArrayDeque<>();
    private static long dropped, lines, skipped;
    private static Thread writer;
    private static volatile boolean disabled;

    // «Sigue a NAP»: the latest result, for MotorShare to send to the PREX app's voicebox.
    public static final int SHARE_ID = 0xFFFE;
    private static volatile long shareAtNs = Long.MIN_VALUE;
    private static volatile short sharePedido, shareVolante;
    private static volatile byte shareFlags;

    private NapSombra() {}

    /** The PXM1 record for the PREX app (id 0xFFFE, 6 bytes: NAP's request and the EPAS wheel angle, both 0.1° signed
     *  big-endian, + = right; flags bit 0 = at the 3.0 m/s² limit, bit 1 = indicator on; one spare byte), or null if
     *  there is no result newer than {@code sentAtNs} and younger than 300 ms. */
    public static byte[] shareRecord(long nowNs, long sentAtNs) {
        long at = shareAtNs;
        if (at == Long.MIN_VALUE || at <= sentAtNs || nowNs - at > 300_000_000L) return null;
        short p = sharePedido, w = shareVolante;
        return new byte[]{(byte) (SHARE_ID >> 8), (byte) SHARE_ID, 6, (byte) (p >> 8), (byte) p, (byte) (w >> 8), (byte) w, shareFlags, 0};
    }
    public static long shareAtNs() { return shareAtNs; }

    /** Policy thread, after a published plan, with the nanoTime it became available (what controlsd would see).
     *  controlsd runs every 10 ms on the latest plan it has: the ticks since the previous plan's arrival ran on the
     *  previous plan, and the new one counts from its arrival. Cheap: interpolation and <= 100 clips. */
    public static void plan(long captureNs, long arrivalNs, float[] policyOut) {
        if (disabled) return;
        String line;
        synchronized (NapSombra.class) {
            float v = CanStatus.carSpeedMps(), wheel = CanStatus.steeringDeg();
            long vAge = CanStatus.carSpeedAgeNs(arrivalNs), wheelAge = CanStatus.steeringAgeNs(arrivalNs);
            if (!(v >= 0) || Float.isNaN(wheel)) { lastArrivalNs = Long.MIN_VALUE; skipped++; return; }
            boolean fresh = lastArrivalNs == Long.MIN_VALUE || arrivalNs - lastArrivalNs > GAP_RESET_NS
                    || arrivalNs <= lastArrivalNs;
            if (fresh) { nap15.reset(); nap133.reset(); }
            int ticks = fresh ? 1 : (int) Math.max(1, Math.round((arrivalNs - lastArrivalNs) / 1e7));
            lastArrivalNs = arrivalNs;
            nap15.hold(v, ticks - 1); nap133.hold(v, ticks - 1);
            double desired;
            if (ModeloElegido.SCARAB) { desired = nap15.accion(policyOut[ModeloElegido.ACCION], v); nap133.accion(policyOut[ModeloElegido.ACCION], v); }
            else { desired = nap15.plan(policyOut, 0, v); nap133.plan(policyOut, 0, v); }
            double a15 = nap15.step(v, 1), a133 = nap133.step(v, 1);
            line = String.format(Locale.ROOT,
                    "{\"t_ns\":%d,\"capture_ns\":%d,\"wall_ms\":%d,\"v_mps\":%.4f,\"v_edad_ms\":%.1f,\"volante_deg\":%.1f,"
                    + "\"volante_edad_ms\":%.1f,\"pedido_deg\":%.4f,\"pedido_133_deg\":%.4f,\"curvatura\":%.7g,"
                    + "\"curvatura_recortada\":%.7g,\"tope\":%b,\"pasos\":%d,\"reinicio\":%b,\"intermitente\":%b,"
                    + "\"nap_activo\":false,\"tx\":false}",
                    arrivalNs, captureNs, System.currentTimeMillis(), v, vAge / 1e6, wheel, wheelAge / 1e6, a15, a133,
                    desired, nap15.curvature(), nap15.limited(), ticks, fresh, CanStatus.indicatorRecent(arrivalNs));
            sharePedido = (short) Math.max(-32000, Math.min(32000, Math.round(a133 * 10)));
            shareVolante = (short) Math.max(-32000, Math.min(32000, Math.round(wheel * 10)));
            shareFlags = (byte) ((nap15.limited() ? 1 : 0) | (CanStatus.indicatorRecent(arrivalNs) ? 2 : 0));
            shareAtNs = arrivalNs;
            if (queue.size() >= 2000) { queue.removeFirst(); dropped++; }
            queue.addLast(line);
            lines++;
            if (writer == null) startWriter();
        }
    }

    /** Turns the shadow off after a failure, logging it once. */
    public static void disable(Throwable e) {
        if (disabled) return;
        disabled = true;
        System.out.println("PREXNAPSOMBRA desactivada por error: " + e);
    }

    /** Short text for the screen/logs. */
    public static synchronized String text() {
        return ENABLED ? String.format(Locale.ROOT, "NAP sombra %d (sin CAN %d)", lines, skipped) : "";
    }

    private static void startWriter() {
        writer = new Thread(() -> {
            File file = new File(DIR, new java.text.SimpleDateFormat("yyyyMMdd-HHmmss", Locale.ROOT).format(new java.util.Date()) + ".jsonl");
            while (true) {
                try { Thread.sleep(1000); } catch (InterruptedException e) { return; }
                StringBuilder sb = new StringBuilder();
                long lost;
                synchronized (NapSombra.class) {
                    while (!queue.isEmpty()) sb.append(queue.removeFirst()).append('\n');
                    lost = dropped; dropped = 0;
                }
                if (lost > 0) System.out.println("PREXNAPSOMBRA cola llena: " + lost + " líneas descartadas");
                if (sb.length() == 0) continue;
                try {
                    if (!DIR.isDirectory() && !DIR.mkdirs()) throw new IOException("no se pudo crear " + DIR);
                    try (Writer w = new FileWriter(file, true)) { w.write(sb.toString()); }
                } catch (IOException e) {
                    System.out.println("PREXNAPSOMBRA error al escribir: " + e.getMessage());
                }
            }
        }, "nap-sombra");
        writer.setDaemon(true);
        writer.setPriority(Thread.MIN_PRIORITY);
        writer.start();
    }
}
