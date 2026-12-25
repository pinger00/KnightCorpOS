package ai.flow.modeld;

import java.io.File;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.Writer;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.channels.FileChannel;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Locale;

/**
 * Black box. Keeps the last ~13 s of exactly what the models saw in RAM: both prepared images of every frame
 * (uint8, lossless), vision outputs, every policy run (desire, feature history, plan) and every plan selection,
 * with their clocks. Nothing is written in normal driving; when a plan is lost (valid → invalid), on a manual
 * request (/sdcard/flowpilot/caja-negra-ahora) or every 10 min as a reference sample, the window around that
 * moment (2 s after it included) is written to
 * Download/prexpilot/caja-negra/ for paired replay on the PC. Off unless /sdcard/flowpilot/caja-negra exists.
 *
 * The frame ring is one preallocated direct buffer (no Java heap, no per-frame garbage). While a window is
 * being written, recording pauses instead of copying ~100 MB under a lock.
 * */
final class CajaNegra {
    static final int PLANE = 6 * 128 * 256;              // one prepared frame of one camera, uint8 values
    static final int SLOT = 2 * PLANE;                    // narrow + wide
    static final long WINDOW_NS = 13_000_000_000L, AFTER_NS = 2_000_000_000L;
    static final long MIN_GAP_NS = 45_000_000_000L, SAMPLE_EVERY_NS = 600_000_000_000L, BLINK_AFTER_NS = 6_000_000_000L;
    static final long MIN_FREE_BYTES = 20L << 30;

    interface Clock { long now(); }

    private final int slots;
    private final ByteBuffer ring;
    private final byte[] scratch = new byte[SLOT];
    private final long[] slotT, slotWideT, slotObserved, slotEpoch;
    private final long[] slotNarrowPrevious,slotWidePrevious;
    private final boolean[] slotTemporalSupport;
    private final int[] slotFrame; private final boolean[] slotWideReal;
    private final double[][] slotRpy; private final float[] slotSpeed;
    private int head, count;                              // next slot to write, slots in use
    private final ArrayDeque<Rec> vision = new ArrayDeque<>(), policy = new ArrayDeque<>();
    private final ArrayDeque<String[]> selections = new ArrayDeque<>();   // {timeNs, json}
    // ~176 KiB of primitive metadata, bounded even if the model floods or the writer stalls.
    private final PipelineTrace pipeline = new PipelineTrace(2048);
    private volatile boolean frozen;
    private boolean lastValid;
    private long pendingAt = -1, lastDumpAt = Long.MIN_VALUE / 2, lastSampleAt;
    private String pendingReason;
    private long dumps;
    private final File root; private final Clock clock;
    String lastWritten;                                   // for tests and the log
    // /sdcard/flowpilot/caja-negra-continua writes back-to-back windows (every frame prepared for the model, ~30 GB/h; the
    // 20 GB free-space floor still stops it). Frames prepared while a window is being written are lost.
    static final long CONTINUOUS_EVERY_NS = 11_000_000_000L;
    boolean continuous = new File("/sdcard/flowpilot/caja-negra-continua").exists();
    // 1.37: /sdcard/flowpilot/plan-continuo streams every policy plan (1000 floats, ~150 MB/h) to plan-continuo/<start>/
    // for an offline NAP shadow of whole trips. Queued here, written by the writer thread in tick(); bounded.
    boolean planStream = new File("/sdcard/flowpilot/plan-continuo").exists();
    private final ArrayDeque<Rec> planQueue = new ArrayDeque<>();
    private long planDropped;
    private File planDir;
    // capture_ns is the camera clock (elapsedRealtime-like, -1394 s from nanoTime on); the pipeline gives its
    // nanoTime observation, so each streamed plan carries observed_ns and its age is rec_ns - observed_ns.
    private final java.util.LinkedHashMap<Long, Long> observedByCapture = new java.util.LinkedHashMap<Long, Long>(512, .75f, false) {
        protected boolean removeEldestEntry(java.util.Map.Entry<Long, Long> e) { return size() > 256; } };

    static final class Rec { final long t; final String json; final float[] data; Rec(long t, String json, float[] data) { this.t = t; this.json = json; this.data = data; } }

    CajaNegra(File root, int slots, Clock clock) {
        this.root = root; this.slots = slots; this.clock = clock;
        ring = ByteBuffer.allocateDirect(slots * SLOT);
        slotT = new long[slots]; slotWideT = new long[slots]; slotObserved = new long[slots]; slotEpoch = new long[slots];
        slotNarrowPrevious=new long[slots]; slotWidePrevious=new long[slots]; slotTemporalSupport=new boolean[slots];
        slotFrame = new int[slots]; slotWideReal = new boolean[slots]; slotRpy = new double[slots][]; slotSpeed = new float[slots];
        lastSample(clock.now());
    }
    private void lastSample(long now) { lastSampleAt = now; }

    synchronized void pipeline(int stage,long captureNs,long epoch,long observedNs,long preparedNs,
                           long queuedNs,long dequeuedNs,long eventNs,int rejected,int frame) {
        if (planStream && captureNs > 0 && observedNs > 0) observedByCapture.putIfAbsent(captureNs, observedNs);
        if (!frozen) pipeline.add(clock.now(),stage,captureNs,epoch,observedNs,preparedNs,
                queuedNs,dequeuedNs,eventNs,rejected,frame);
    }

    /** Prep thread, right after both images are prepared. Values are 0..255 (V11Prepare), stored as bytes. */
    void frame(float[] narrow, float[] wide, long tNs, long wideTNs, int frameId, long epoch, boolean wideReal,
               long observedNs, double[] rpy, float speed) {
        frame(narrow,wide,tNs,wideTNs,frameId,epoch,wideReal,observedNs,rpy,speed,-1,-1,false);
    }
    /** Exact identities used by vision packing, distinct from previous prepared-frame time.
     * Extra support pixels are not stored separately; these fields prove timing,
     * not that every historical input is recoverable from frames.bin. */
    void frame(float[] narrow, float[] wide, long tNs, long wideTNs, int frameId, long epoch, boolean wideReal,
               long observedNs, double[] rpy, float speed,long narrowPreviousNs,long widePreviousNs,boolean temporalSupport) {
        if (frozen || narrow == null || wide == null) return;
        synchronized (this) {
            if (frozen) return;   // the writer froze the ring after our first check
            // Bulk copy through one reused array: a per-byte put on a direct buffer cost ~3 fps on the P30.
            for (int i = 0; i < PLANE; i++) { scratch[i] = (byte) (int) narrow[i]; scratch[PLANE + i] = (byte) (int) wide[i]; }
            ByteBuffer slot = ring.duplicate(); slot.position(head * SLOT);
            slot.put(scratch, 0, SLOT);
            slotT[head] = tNs; slotWideT[head] = wideTNs; slotFrame[head] = frameId; slotEpoch[head] = epoch;
            slotWideReal[head] = wideReal; slotObserved[head] = observedNs; slotRpy[head] = rpy == null ? null : rpy.clone();
            slotSpeed[head] = speed;
            slotNarrowPrevious[head]=narrowPreviousNs; slotWidePrevious[head]=widePreviousNs; slotTemporalSupport[head]=temporalSupport;
            head = (head + 1) % slots; if (count < slots) count++;
        }
    }

    /** Network thread, after a vision run: its full output (pose, lanes, hidden state...). */
    void vision(long tNs, long epoch, float[] out) {
        if (frozen) return;
        add(vision, new Rec(clock.now(), "{\"t_ns\":" + tNs + ",\"epoch\":" + epoch + "}", out.clone()));
    }

    /** Policy thread, after each run: the exact inputs and the plan, and whether it was published. */
    void policy(long captureNs, long generation, long startNs, long endNs, boolean ran, boolean published,
                float[] desire, float[] features, float[] plan) {
        Long observed; synchronized (this) { observed = observedByCapture.get(captureNs); }
        if (planStream) synchronized (planQueue) {
            if (planQueue.size() >= 600) { planQueue.removeFirst(); planDropped++; }
            planQueue.addLast(new Rec(clock.now(), String.format(Locale.ROOT, "{\"capture_ns\":%d,\"observed_ns\":%d,\"generation\":%d,\"end_ns\":%d,\"published\":%b,\"wall_ms\":%d}",
                    captureNs, observed == null ? -1 : observed, generation, endNs, published, System.currentTimeMillis()), plan.clone()));
        }
        if (published && observed != null && ai.flow.common.ShadowUsbBench.active()) {
            float[] snapshot = plan.clone();
            ai.flow.common.ShadowUsbBench.offer(() -> "{\"kind\":\"plan\",\"session\":\""
                    + System.getProperty("prex.shadow.run", "") + "\",\"generation\":" + generation
                    + ",\"capture_ns\":" + captureNs + ",\"observed_ns\":" + observed
                    + ",\"end_ns\":" + endNs + ",\"values\":" + java.util.Arrays.toString(snapshot) + "}");
        }
        if (frozen) return;
        float[] d = new float[desire.length + features.length + plan.length];
        System.arraycopy(desire, 0, d, 0, desire.length);
        System.arraycopy(features, 0, d, desire.length, features.length);
        System.arraycopy(plan, 0, d, desire.length + features.length, plan.length);
        add(policy, new Rec(clock.now(), String.format(Locale.ROOT,
                "{\"capture_ns\":%d,\"generation\":%d,\"start_ns\":%d,\"end_ns\":%d,\"ran\":%b,\"published\":%b,\"desire\":%d,\"features\":%d,\"plan\":%d}",
                captureNs, generation, startNs, endNs, ran, published, desire.length, features.length, plan.length), d));
    }

    /** Network thread, after each plan selection. A valid → invalid change asks for a window. */
    void selection(long atNs, long frameNs, boolean valid, int rejected, long planCaptureNs, long localAgeNs) {
        long now = clock.now();
        String json = String.format(Locale.ROOT, "{\"at_ns\":%d,\"frame_ns\":%d,\"valid\":%b,\"rejected\":%d,\"plan_capture_ns\":%d,\"local_age_ns\":%d}",
                atNs, frameNs, valid, rejected, planCaptureNs, localAgeNs);
        synchronized (this) {
            if (!frozen) { selections.addLast(new String[]{Long.toString(now), json}); prune(now); }
            if (lastValid && !valid) request("plan_perdido_" + rejected, false);
            lastValid = valid;
        }
    }

    /** true when accepted (1.36: so an indicator onset is only forgotten once its window is really due). */
    synchronized boolean request(String reason, boolean manual) {
        long now = clock.now();
        if (pendingAt >= 0) return false;
        if (!manual && now - lastDumpAt < MIN_GAP_NS) return false;
        pendingAt = now; pendingReason = reason;
        return true;
    }

    private synchronized void add(ArrayDeque<Rec> q, Rec r) { if (frozen) return; q.addLast(r); prune(r.t); }

    private void prune(long now) {
        long limit = now - WINDOW_NS;
        while (!vision.isEmpty() && vision.peekFirst().t < limit) vision.removeFirst();
        while (!policy.isEmpty() && policy.peekFirst().t < limit) policy.removeFirst();
        while (!selections.isEmpty() && Long.parseLong(selections.peekFirst()[0]) < limit) selections.removeFirst();
    }

    /** Writer thread, about once a second: manual request, periodic sample, and writing a due window. */
    void tick(File manualFlag) throws IOException {
        long now = clock.now();
        if (manualFlag != null && manualFlag.isFile() && manualFlag.delete()) request("manual", true);
        // 1.35: a window around each indicator use at >=50 km/h, 6 s after its onset (written at +8 s, so it holds
        // -5 s .. +8 s): real inputs to test the lane-change desire offline. Before the periodic sample on purpose.
        // 1.36: peek, and forget the onset only if the window was accepted (it was lost when another window was
        // pending or within 45 s). It keeps trying while the onset is still inside a window (CanStatus TTL 10 s).
        char side = ai.flow.common.CanStatus.peekIndicatorOnset(BLINK_AFTER_NS, System.nanoTime());
        if (side != 0 && request(side == 'I' ? "intermitente_izq" : "intermitente_dcha", false))
            ai.flow.common.CanStatus.clearIndicatorOnset();
        writePlans();
        if (continuous && now - lastDumpAt >= CONTINUOUS_EVERY_NS) request(String.format(Locale.ROOT, "continua%05d", dumps), true);   // numbered: unique names even within one second
        if (now - lastSampleAt >= SAMPLE_EVERY_NS) { lastSample(now); request("muestra", false); }
        String reason; long at;
        synchronized (this) {
            if (pendingAt < 0 || now - pendingAt < AFTER_NS) return;
            reason = pendingReason; at = pendingAt; pendingAt = -1; lastDumpAt = now; dumps++;
            frozen = true;
        }
        try { write(reason, at); } finally { frozen = false; }
    }

    private void write(String reason, long at) throws IOException {
        List<Rec> vis, pol; List<String[]> sel; String pipe; long pipeOverwritten; int n, first;
        synchronized (this) {   // the frame recorder is paused (frozen); metadata are only references
            vis = new ArrayList<>(vision); pol = new ArrayList<>(policy); sel = new ArrayList<>(selections);
            pipe = pipeline.snapshot(clock.now()-WINDOW_NS);
            pipeOverwritten = pipeline.overwritten();
            n = count; first = (head - count + slots) % slots;
        }
        makeRoom();
        String name = new java.text.SimpleDateFormat("yyyyMMdd-HHmmss", Locale.ROOT).format(new java.util.Date()) + "-" + reason;
        File finalDir = new File(root, name);
        File dir = new File(root, ".partial-" + name);
        if (finalDir.exists() || !dir.mkdirs()) throw new IOException("no se pudo crear ventana " + dir);
        try (FileChannel ch = new FileOutputStream(new File(dir, "frames.bin")).getChannel();
             Writer meta = new java.io.FileWriter(new File(dir, "frames.jsonl"))) {
            for (int k = 0; k < n; k++) {
                int s = (first + k) % slots;
                ByteBuffer view = ring.duplicate(); view.position(s * SLOT).limit(s * SLOT + SLOT);
                while (view.hasRemaining()) ch.write(view);
                double[] r = slotRpy[s];
                meta.write(String.format(Locale.ROOT, "{\"index\":%d,\"t_ns\":%d,\"wide_t_ns\":%d,\"frame\":%d,\"epoch\":%d,\"wide_real\":%b,\"observed_ns\":%d,\"rpy\":%s,\"speed_mps\":%s,\"narrow_previous_ns\":%d,\"wide_previous_ns\":%d,\"temporal_support\":%b}\n",
                        k, slotT[s], slotWideT[s], slotFrame[s], slotEpoch[s], slotWideReal[s], slotObserved[s],
                        jsonDoubles(r), Float.isFinite(slotSpeed[s]) ? String.format(Locale.ROOT, "%.2f", slotSpeed[s]) : "null",
                        slotNarrowPrevious[s],slotWidePrevious[s],slotTemporalSupport[s]));
            }
        }
        writeRecs(new File(dir, "vision"), vis);
        writeRecs(new File(dir, "policy"), pol);
        try (Writer w = new java.io.FileWriter(new File(dir, "pipeline.jsonl"))) { w.write(pipe); }
        try (Writer w = new java.io.FileWriter(new File(dir, "pipeline-info.json"))) {
            w.write("{\"schema\":1,\"capacity\":2048,\"overwritten_total\":"+pipeOverwritten
                    +",\"stages\":{\"1\":\"prepared\",\"2\":\"vision_start\",\"3\":\"vision_end\","
                    +"\"4\":\"policy_start\",\"5\":\"policy_end\",\"6\":\"policy_drop\",\"7\":\"vision_drop\"},"
                    +"\"clock\":\"Java monotonic call boundaries; not GPU kernel time\"}\n");
        }
        try (Writer w = new java.io.FileWriter(new File(dir, "selections.jsonl"))) { for (String[] s : sel) w.write(s[1] + "\n"); }
        try (Writer w = new java.io.FileWriter(new File(dir, "info.json"))) {
            w.write(String.format(Locale.ROOT, "{\"reason\":\"%s\",\"trigger_ns\":%d,\"written_ns\":%d,\"wall_ms\":%d,\"frames\":%d,\"plane\":%d,"
                    + "\"layout\":\"por fotograma: principal %d bytes + amplia %d bytes, uint8, 6x128x256 como V11Prepare\",\"flags\":%s,\"quota_bytes\":null,\"max_windows\":null,\"minimum_free_bytes\":%d,\"minimum_gap_ns\":%d}\n",
                    reason, at, clock.now(), System.currentTimeMillis(), n, PLANE, PLANE, PLANE, flags(), MIN_FREE_BYTES, MIN_GAP_NS));
        }
        if (!dir.renameTo(finalDir)) throw new IOException("no se pudo finalizar ventana; se conserva " + dir);
        lastWritten = finalDir.getPath();
    }

    private static String jsonDoubles(double[] values) {
        if (values == null) return "null";
        StringBuilder b = new StringBuilder("[");
        for (int i=0; i<values.length; i++) {
            if (i>0) b.append(',');
            b.append(Double.isFinite(values[i]) ? Double.toString(values[i]) : "null");
        }
        return b.append(']').toString();
    }

    private static void writeRecs(File base, List<Rec> recs) throws IOException {
        try (FileChannel ch = new FileOutputStream(base.getPath() + ".bin").getChannel();
             Writer meta = new java.io.FileWriter(base.getPath() + ".jsonl")) {
            long offset = 0;
            for (Rec r : recs) {
                ByteBuffer b = ByteBuffer.allocate(r.data.length * 4).order(ByteOrder.LITTLE_ENDIAN);
                b.asFloatBuffer().put(r.data);
                while (b.hasRemaining()) ch.write(b);
                meta.write(r.json.substring(0, r.json.length() - 1) + ",\"rec_ns\":" + r.t + ",\"offset\":" + offset + ",\"floats\":" + r.data.length + "}\n");
                offset += r.data.length * 4L;
            }
        }
    }

    private static String flags() {
        String[] names = new File("/sdcard/flowpilot").list();
        if (names == null) return "[]";
        Arrays.sort(names);
        StringBuilder sb = new StringBuilder("[");
        for (String s : names) { if (sb.length() > 1) sb.append(','); sb.append('"').append(s.replace("\"", "")).append('"'); }
        return sb.append(']').toString();
    }

    /** 1.37: appends queued plans; little-endian float32, one plan.jsonl line per plan in the same order. */
    void writePlans() throws IOException {
        List<Rec> batch; long dropped;
        synchronized (planQueue) { if (planQueue.isEmpty()) return; batch = new ArrayList<>(planQueue); planQueue.clear(); dropped = planDropped; planDropped = 0; }
        File base = new File(root.getParentFile(), "plan-continuo");
        if (planDir == null) {
            planDir = new File(base, new java.text.SimpleDateFormat("yyyyMMdd-HHmmss", Locale.ROOT).format(new java.util.Date()));
            if (!planDir.isDirectory() && !planDir.mkdirs()) { planDir = null; throw new IOException("plan continuo: no se pudo crear carpeta"); }
        }
        if (base.getUsableSpace() < MIN_FREE_BYTES) return;   // keep the queue bounded; nothing else to do
        ByteBuffer bb = ByteBuffer.allocate(batch.size() * batch.get(0).data.length * 4).order(java.nio.ByteOrder.LITTLE_ENDIAN);
        for (Rec r : batch) for (float f : r.data) bb.putFloat(f);
        bb.flip();
        try (FileChannel ch = new FileOutputStream(new File(planDir, "plan.bin"), true).getChannel();
             Writer meta = new java.io.FileWriter(new File(planDir, "plan.jsonl"), true)) {
            while (bb.hasRemaining()) ch.write(bb);
            for (Rec r : batch) meta.write("{\"rec_ns\":" + r.t + "," + r.json.substring(1) + "\n");
            if (dropped > 0) meta.write("{\"descartados\":" + dropped + "}\n");
        }
    }

    /** Preserve evidence; no recording quota or session count limit. Keep space for Android. */
    private void makeRoom() throws IOException {
        if (!root.isDirectory() && !root.mkdirs()) throw new IOException("caja negra: no se pudo crear carpeta");
        long reserve = (long) slots * SLOT + (64L << 20);
        if (root.getUsableSpace() < MIN_FREE_BYTES + reserve)
            throw new IOException("caja negra: espacio de reserva insuficiente; capturas anteriores conservadas");
    }
}
