package ai.flow.modeld;

import ai.flow.common.ParamsInterface;
import ai.flow.common.transformations.Camera;
import ai.flow.definitions.Definitions;
import ai.flow.modeld.messages.MsgCameraOdometery;
import ai.flow.modeld.messages.MsgModelDataV2;
import messaging.ZMQPubHandler;
import messaging.ZMQSubHandler;
import org.capnproto.PrimitiveList;
import org.nd4j.linalg.api.ndarray.INDArray;
import org.nd4j.linalg.factory.Nd4j;
import org.opencv.core.Core;

import java.nio.ByteBuffer;
import java.util.Arrays;
import java.util.HashMap;
import java.util.Map;

import static ai.flow.common.utils.numElements;
import static ai.flow.sensor.messages.MsgFrameBuffer.updateImageBuffer;

public class ModelExecutorF2 extends ModelExecutor implements Runnable{

    public boolean stopped = true;
    boolean exit = false;
    public Thread thread;
    public final String threadName = "modeld";
    public boolean initialized = false;
    public ParsedOutputs outs;
    public long timePerIt = 0;
    // PrexPilot: per-phase timing of the model loop, logged every 5 s (logcat System.out, "PREXPILOT modelo").
    long[] stat = new long[5];
    long[] prepStat = new long[2];
    volatile long prepDropped = 0;
    int publishFrameId = -1;
    // Event.valid for modelV2/cameraOdometry comes from capture-time continuity, decided before publishing. Frame
    // IDs are no use for it: both cameras share them and they can go back. A gap over 2.5 periods at 10 Hz is a
    // real loss.
    static final long PUBLISH_MAX_GAP_NS = 250_000_000L;
    long lastPublishedCaptureNs = -1;
    boolean publishContinuous = true;
    volatile float lastFps = 0;

    @Override
    public float getFps() { return lastFps; }

    // Thermal admission skips before preparation. Credit scheduling limits the
    // mean inference rate, but leaves holes in the prepared image history.
    // TEMPORAL_SUPPORT recovers the actual ~200 ms predecessor independently.
    static final float REQUESTED_VISION_FPS = new java.io.File("/sdcard/flowpilot/vision-16fps-prueba").isFile() ? 16f : 0f;
    final FrameCadence preparationCadence = new FrameCadence();
    // Experimental, read once at start. No thermal cap is raised. Single physical camera only: with the real
    // ultra-wide (doble-camara) every item would be dropped as "unsupported_real_wide", so there it is off and
    // the usual pairing runs.
    static final boolean TEMPORAL_SUPPORT = new java.io.File("/sdcard/flowpilot/par-temporal-200ms-prueba").isFile()
            && !new java.io.File("/sdcard/flowpilot/doble-camara").isFile();
    V11Prepare supportNarrow, supportWide;
    final TemporalPairContext supportContext=new TemporalPairContext();
    long supportLastStatusNs;
    volatile long supportRecovered, supportReused, supportMissing, supportUnsupported, supportPrepNs;
    final TemporalPairHistory supportHistory = new TemporalPairHistory(f -> {
        V11Prepare n=f.support?supportNarrow:this.leanNarrow;
        V11Prepare w=f.support?supportWide:this.leanWideSynthetic;
        if (n!=null) n.recycle(f.narrow);
        if (w!=null) w.recycle(f.wide);
    });
    // This must run on the preparation thread: with no admissible inputs, the
    // inference-thread periodic report does not run at all.
    void reportTemporalWait(String reason) {
        long now=System.nanoTime();
        if(supportLastStatusNs==0 || now-supportLastStatusNs>=5_000_000_000L) {
            supportLastStatusNs=now;
            System.out.println("PREX_TEMPORAL_WAIT reason="+reason+" missing="+supportMissing+" unsupported="+supportUnsupported);
        }
    }

    /** Recover only the missing old image, under a camera read lease. Both crops
     * use today's same matrices. Separate preparers preserve current JPEG state.
     * Failure is a missed input, never permission to feed a short/zero pair.
     */
    boolean prepareTemporalSupport(long t, long epoch, INDArray mainWarp, INDArray wideWarp) {
        if (mainLease==null || curSofNs<=0 || msgFrameBuffer.getYWidth()!=FULL_FRAME_SIZE[0]
                || msgFrameBuffer.getYHeight()!=FULL_FRAME_SIZE[1]) {
            supportUnsupported++; reportTemporalWait("unsupported_source_geometry_or_clock"); return false;
        }
        float[] geometry=new float[18];
        for(int i=0;i<9;i++) {
            geometry[i]=mainWarp.getFloat(i/3,i%3);
            geometry[9+i]=wideWarp.getFloat(i/3,i%3);
        }
        for(float f:geometry)if(!Float.isFinite(f)){supportUnsupported++;reportTemporalWait("nonfinite_warp");return false;}
        if (supportContext.observe(mainLease.source(),epoch,t,mainLease.sequence,geometry)) supportHistory.clear();
        supportHistory.trim(t);
        if (supportHistory.previous(t)!=null) { supportReused++; return true; }
        try (ai.flow.common.FrameRing.Lease old=mainLease.previous(TemporalPairHistory.GAP_NS,
                TemporalPairHistory.TOLERANCE_NS,supportContext.notBeforeNs(),supportContext.notBeforeSequence())) {
            if (old==null) { supportMissing++; reportTemporalWait("no_200ms_history"); return false; }
            if (supportNarrow==null) {
                supportNarrow=new V11Prepare(FULL_FRAME_SIZE[0],FULL_FRAME_SIZE[1],"main");
                supportWide=new V11Prepare(FULL_FRAME_SIZE[0],FULL_FRAME_SIZE[1],"wide");
            }
            float[] n=null,w=null; boolean transferred=false;
            long begin=System.nanoTime();
            try {
                n=supportNarrow.prepare(old.pixels(),mainWarp);
                w=supportWide.prepare(old.pixels(),wideWarp);
                supportHistory.put(new TemporalPairHistory.Frame(old.captureNs,n,w,true),t);
                transferred=true;
                supportRecovered++;
            } finally {
                supportPrepNs+=System.nanoTime()-begin;
                if(!transferred) { supportNarrow.recycle(n); supportWide.recycle(w); }
            }
        }
        return supportHistory.previous(t)!=null;
    }
    volatile long thermalSkipped = 0;
    boolean thermalSkip() {
        float cap = FrameCadence.effectiveCap(thermalFpsCap, REQUESTED_VISION_FPS);
        long sof = curSofNs;
        return preparationCadence.skip(sof > 0 ? sof : System.nanoTime(), cap);
    }

    static final class Prepared {
        final INDArray input;
        final int frameId;
        final String resetTrace; final long previousCaptureNs; final int stateFrameId;
        final long contextEpoch;   // immutable epoch of the inputs, captured before preparation
        java.nio.FloatBuffer[] v11In;   // 0.11.1 vision inputs (img, big_img) in NC4HW4, from c4Free, or null
        final long tNs;                 // immutable capture time of the current image
        long leaseAcquiredNs, preparedAtNs, queuedAtNs, observedAtNs, wideSkewNs;
        // Exact camera frames it was prepared from, leased: the camera cannot rewrite them until close. Closed
        // when the model is done with the item (or it is dropped).
        ai.flow.common.FrameRing.Lease mainLease, wideLease;
        int wideW, wideH;                       // geometry of its ultra-wide frame (not the global one)
        float uiRoll,uiPitch,uiYaw; // immutable after enqueue; only used by optional UI consumer
        boolean wideReal;               // big_img prepared from the real wide camera
        long narrowPairNs=-1, widePairNs=-1;
        boolean temporalSupport;
        float[][] v11Nchw;              // same inputs in plain NCHW (diagnosis path, /sdcard/flowpilot/v11-nchw)
        Prepared(INDArray input, int frameId, long captureNs, long epoch, String trace, long previous, int stateId) { this.input = input; this.frameId = frameId; this.tNs = captureNs; this.contextEpoch = epoch; resetTrace=trace; previousCaptureNs=previous; stateFrameId=stateId; }
    }

    // PrexPilot: with /sdcard/flowpilot/modelo-nuevo present, openpilot 0.11.1 (vision on the GPU, policy on
    // the CPU, both through MNN) replaces F2 entirely: its outputs are written into F2's output layout (lane
    // lines, edges, plan, pose for calibration), so the parser, drawing, calibrationd and planner work
    // unchanged. F2 itself is not run.
    static final String V11_FLAG = "/sdcard/flowpilot/modelo-nuevo";
    static final boolean SCARAB = ai.flow.common.ModeloElegido.SCARAB;   // 1.76: Scarab (openpilot 1.0) con las salidas en el orden de 0.11.1
    static final String V11_DIR = SCARAB ? ai.flow.common.ModeloElegido.DIR : "/sdcard/flowpilot/selfdrive/assets/models/v0111/";
    /** Memoria de la política: 25 rasgos a 5 Hz en 0.11.1, 33 en Scarab. */
    static final int HIST = SCARAB ? 33 : 25;
    static final int V11_OUT = 1576, POLICY_OUT = SCARAB ? 1151 : 1000, IMG = 12 * 128 * 256, FEAT = 512;
    // 0.11.1 vision output slices (modern-output-slices.json)
    static final int V_POSE = 87, V_WIDE_EULER = 99, V_LANES = 117, V_LANE_PROBS = 645, V_EDGES = 653, V_LEAD = 917, V_LEAD_PROB = 1061, V_HIDDEN = 1064;
    volatile MnnModel v11;
    MnnModel policy;
    // Trip review: every 10th frame, what the model saw and where it put the lines, so the trip can be
    // checked afterwards on the PC instead of watching the screen while driving.
    int reviewTick = 0;
    java.io.File reviewDir;
    java.io.Writer reviewLog;

    // Event capture: full-resolution colour frames of the main (and ultra-wide) camera plus the model outputs,
    // when the model loses its own lane, an edge jumps or an edge crosses into the lane, while moving and
    // calibrated. At most one every 2 s and 300 per trip. Bounded: if storage is slow, drop and count instead of
    // piling up frames in memory.
    static final java.util.concurrent.atomic.AtomicInteger eventDropped = new java.util.concurrent.atomic.AtomicInteger();
    static final java.util.concurrent.ThreadPoolExecutor eventIo = new java.util.concurrent.ThreadPoolExecutor(1, 1, 0L,
            java.util.concurrent.TimeUnit.MILLISECONDS, new java.util.concurrent.ArrayBlockingQueue<>(4), r -> {
        Thread t = new Thread(r, "prexpilot-eventos"); t.setDaemon(true); t.setPriority(Thread.MIN_PRIORITY); return t; },
            (r, ex) -> eventDropped.incrementAndGet());
    static final boolean EVENT_TEST = new java.io.File("/sdcard/flowpilot/eventos-prueba").isFile();
    static final boolean CALIB_CAPTURE = new java.io.File("/sdcard/flowpilot/captura-calibracion").isFile();
    long lastCalibShotMs = 0;
    long lastEventMs = 0; int eventCount = 0; float lastEdgeL = Float.NaN, lastEdgeR = Float.NaN;

    static float sigm(float x) { return (float) (1 / (1 + Math.exp(-x))); }
    float lineAt(int base, int line, float x) {   // lateral position (m) of a 33-point line at distance x
        float prevX = 0, prevY = v11Out[base + line * 66];
        for (int i = 0; i < 33; i++) {
            float xi = (float) (192.0 * (i / 32.0) * (i / 32.0)), yi = v11Out[base + line * 66 + i * 2];
            if (xi >= x) return i == 0 ? yi : prevY + (yi - prevY) * (x - prevX) / (xi - prevX);
            prevX = xi; prevY = yi;
        }
        return prevY;
    }

    /** «Mirada»: NAP se soltó sin que el conductor lo pidiera → la foto exacta que vio el modelo + su salida + el estado
     * de NAP, guardadas en miradas/ y mandadas al móvil del conductor (NapMirada). */
    void mirada(Prepared item, String estado) {
        final java.io.File dir = reviewDir;
        if (dir == null || item.mainLease == null || !item.mainLease.isOpen()) return;
        final int w = FULL_FRAME_SIZE[0], h = FULL_FRAME_SIZE[1];
        final byte[] main = new byte[w * h * 3 / 2];
        java.nio.ByteBuffer src = item.mainLease.pixels(); src.get(main, 0, Math.min(main.length, src.remaining()));
        StringBuilder b = new StringBuilder(estado).append(",\"frame\":").append(item.frameId);
        float pL = sigm(v11Out[V_LANE_PROBS + 3]), pR = sigm(v11Out[V_LANE_PROBS + 5]);
        b.append(String.format(java.util.Locale.ROOT, ",\"prob_lineas_izq_der\":[%.2f,%.2f]", pL, pR));
        if (Math.min(pL, pR) < 0.3f) b.append(String.format(java.util.Locale.ROOT, ",\"lineas\":\"el modelo apenas ve la línea %s (%.0f %%)\"",
                pL < pR ? "izquierda" : "derecha", 100 * Math.min(pL, pR)));
        appendArrStatic(b, "coche_delante", v11Out, V_LEAD, 4);
        final String json = b.append('}').toString();
        final String name = String.format(java.util.Locale.ROOT, "%08d_mirada", item.frameId);
        eventIo.execute(() -> {
            java.io.File d = new java.io.File(dir, "miradas"); d.mkdirs();
            java.io.File jpg = new java.io.File(d, name + ".jpg");
            if (!writeJpeg(main, w, h, jpg)) return;
            try (java.io.FileWriter fw = new java.io.FileWriter(new java.io.File(dir, "miradas.jsonl"), true)) { fw.write(json + "\n"); }
            catch (Exception e) { System.out.println("PREXPILOT mirada: " + e); }
            ai.flow.common.nap.NapMirada.enviar(jpg, json);
        });
    }

    void checkAnomaly(Prepared item) {
        int frameId = item.frameId;
        String mir = ai.flow.common.nap.NapMirada.tomar();
        if (mir != null) mirada(item, mir);
        float v = ai.flow.common.CarSpeed.mps();
        // Centrado (solo graba, interruptor en Opciones): líneas 1 y 2 = las de nuestro carril, a 10 m.
        if (ai.flow.common.nap.NapCentrado.activo())
            ai.flow.common.nap.NapCentrado.muestra(System.currentTimeMillis(), lineAt(V_LANES, 1, 10), lineAt(V_LANES, 2, 10),
                    sigm(v11Out[V_LANE_PROBS + 3]), sigm(v11Out[V_LANE_PROBS + 5]));
        float eL = lineAt(V_EDGES, 0, 20), eR = lineAt(V_EDGES, 1, 20);
        float jump = Float.isNaN(lastEdgeL) ? 0 : Math.max(Math.abs(eL - lastEdgeL), Math.abs(eR - lastEdgeR));
        lastEdgeL = eL; lastEdgeR = eR;
        // /sdcard/flowpilot/eventos-prueba: capture at the desk too (no speed or calibration needed), for testing.
        boolean test = EVENT_TEST;
        if ((!test && (!(v > 25 / 3.6f) || JavaCalibrator.shownStatus != 1)) || eventCount >= 300) return;
        long now = System.currentTimeMillis();
        if (now - lastEventMs < 2000) return;
        float pL = sigm(v11Out[V_LANE_PROBS + 3]), pR = sigm(v11Out[V_LANE_PROBS + 5]);
        String why = null;
        if (Math.min(pL, pR) < 0.3f) why = String.format(java.util.Locale.ROOT, "carril_dudoso_%.2f_%.2f", pL, pR);
        else if (jump > 1.0f) why = String.format(java.util.Locale.ROOT, "borde_salta_%.1fm", jump);
        else if (lineAt(V_EDGES, 0, 15) > lineAt(V_LANES, 1, 15) + 0.3f || lineAt(V_EDGES, 1, 15) < lineAt(V_LANES, 2, 15) - 0.3f)
            why = "borde_dentro_del_carril";
        if (why == null) return;
        lastEventMs = now; eventCount++;
        final String name = String.format(java.util.Locale.ROOT, "%08d_%s", frameId, why);
        final java.io.File dir = reviewDir;
        if (dir == null) return;
        // The exact images the model saw for these outputs (review : not a later frame). The main one is
        // still in its FrameRing slot (rewritten after 8 frames), the ultra-wide in its own ring slot.
        StringBuilder b = new StringBuilder(8192).append("{\"t\":").append(now).append(",\"evento\":\"").append(name)
                .append("\",\"frame\":").append(frameId).append(",\"captura_ns\":").append(item.tNs)
                .append(",\"descartados\":").append(eventDropped.get())
                .append(",\"kmh\":").append(Math.round(v * 3.6f));
        appendArrStatic(b, "lanes", v11Out, V_LANES, 264); appendArrStatic(b, "lane_probs", v11Out, V_LANE_PROBS, 8);
        appendArrStatic(b, "edges", v11Out, V_EDGES, 132); appendArrStatic(b, "lead", v11Out, V_LEAD, 4);
        // One job per event: photos and their log line are kept or dropped together.
        saveFramesOf(item, name, new java.io.File(dir, "eventos"), b, new java.io.File(dir, "eventos.jsonl"));
    }

    static void appendArrStatic(StringBuilder b, String key, float[] a, int off, int n) {
        b.append(",\"").append(key).append("\":[");
        for (int i = 0; i < n; i++) { if (i > 0) b.append(','); b.append(String.format(java.util.Locale.ROOT, "%.3f", a[off + i])); }
        b.append(']');
    }

    /** Copies the exact frames of a prepared item from its leases (the camera cannot rewrite them meanwhile),
     *  then encodes them and writes the optional log line with the result, as ONE job on the bounded io thread. */
    void saveFramesOf(Prepared item, String name, java.io.File dir, StringBuilder json, java.io.File jsonFile) {
        final int w = FULL_FRAME_SIZE[0], h = FULL_FRAME_SIZE[1];
        byte[] mainCopy = null, wideCopy = null;
        if (item.mainLease != null && item.mainLease.isOpen()) {
            mainCopy = new byte[w * h * 3 / 2];
            java.nio.ByteBuffer src = item.mainLease.pixels(); src.get(mainCopy, 0, Math.min(mainCopy.length, src.remaining()));
        }
        final int ww = item.wideW, wh = item.wideH;
        if (item.wideLease != null && item.wideLease.isOpen() && ww > 0 && wh > 0) {
            wideCopy = new byte[ww * wh * 3 / 2];
            java.nio.ByteBuffer src = item.wideLease.pixels(); src.get(wideCopy, 0, Math.min(wideCopy.length, src.remaining()));
        }
        final byte[] main = mainCopy, wide = wideCopy;
        final boolean wantedWide = item.wideLease != null;
        final int mainId = item.mainLease != null ? item.mainLease.frameId : -1;
        eventIo.execute(() -> {
            dir.mkdirs();
            boolean okMain = main != null && writeJpeg(main, w, h, new java.io.File(dir, name + ".jpg"));
            boolean okWide = wide != null && writeJpeg(wide, ww, wh, new java.io.File(dir, name + "_amplia.jpg"));
            if (json == null) return;
            json.append(",\"foto_frame\":").append(mainId);
            json.append(",\"foto_principal\":\"").append(main == null ? "sin_imagen" : okMain ? "ok" : "fallo_escritura").append('"');
            if (wantedWide) json.append(",\"foto_amplia\":\"").append(wide == null ? "sin_imagen" : okWide ? "ok" : "fallo_escritura").append('"');
            try (java.io.FileWriter fw = new java.io.FileWriter(jsonFile, true)) { fw.write(json.append("}\n").toString()); }
            catch (Exception e) { System.out.println("PREXPILOT eventos: " + e); }
        });
    }

    static boolean writeJpeg(byte[] nv21, int w, int h, java.io.File f) {
        org.opencv.core.Mat yuv = new org.opencv.core.Mat(h * 3 / 2, w, org.opencv.core.CvType.CV_8UC1);
        yuv.put(0, 0, nv21);
        org.opencv.core.Mat bgr = new org.opencv.core.Mat();
        org.opencv.imgproc.Imgproc.cvtColor(yuv, bgr, org.opencv.imgproc.Imgproc.COLOR_YUV2BGR_NV21);
        boolean ok = org.opencv.imgcodecs.Imgcodecs.imwrite(f.getPath(), bgr, new org.opencv.core.MatOfInt(org.opencv.imgcodecs.Imgcodecs.IMWRITE_JPEG_QUALITY, 85));
        yuv.release(); bgr.release();
        return ok;
    }

    static final class ReviewImageRequest {
        final String name;
        final int loggedFrame;
        ReviewImageRequest(String name, int loggedFrame) { this.name=name; this.loggedFrame=loggedFrame; }
    }
    final java.util.concurrent.atomic.AtomicReference<ReviewImageRequest> reviewImageRequest =
            new java.util.concurrent.atomic.AtomicReference<>();

    void saveReview(int frameId) {
        try {
            if (reviewDir == null) {
                reviewDir = new java.io.File("/sdcard/Download/prexpilot/viajes/v11/"
                        + new java.text.SimpleDateFormat("yyyy-MM-dd_HH-mm", java.util.Locale.ROOT).format(new java.util.Date()));
            }
            if (reviewLog == null) {   // 1.36: after a write error, reopen in the SAME session folder
                reviewDir.mkdirs();
                reviewLog = new java.io.BufferedWriter(new java.io.FileWriter(new java.io.File(reviewDir, "salidas.jsonl"), true));
            }
            StringBuilder b = new StringBuilder(4096);
            b.append("{\"t\":").append(System.currentTimeMillis()).append(",\"frame\":").append(frameId)
             .append(",\"kmh\":\"").append(ai.flow.common.PhoneSpeed.text(true)).append("\"")
             .append(",\"cal_pct\":").append(JavaCalibrator.shownPct).append(",\"cal_status\":").append(JavaCalibrator.shownStatus)
             .append(",\"cal_yaw_deg\":").append(Float.isFinite(JavaCalibrator.shownYawDeg) ? Float.toString(JavaCalibrator.shownYawDeg) : "null")
             .append(",\"cal_roll_deg\":").append(Float.isFinite(JavaCalibrator.shownRollDeg) ? Float.toString(JavaCalibrator.shownRollDeg) : "null")
             .append(",\"rodar_gravedad_deg\":").append(Float.isFinite(JavaCalibrator.shownRodarDeg) ? Float.toString(JavaCalibrator.shownRodarDeg) : "null")
             .append(",\"rodar_corrige\":").append(RodarGravedad.activo()).append(",\"cal_pitch_deg\":").append(Float.isFinite(JavaCalibrator.shownPitchDeg) ? Float.toString(JavaCalibrator.shownPitchDeg) : "null")
             .append(",\"vision_congelada\":").append(visionFrozen).append(",\"vision_recreada\":").append(visionRebuilds)
             .append(",\"cal_py_pct\":").append(calPct).append(",\"cal_py_status\":").append(calStatus);
            b.append(",\"gps_fuente\":\"movil\",\"gps_edad_ms\":").append(ai.flow.common.PhoneSpeed.ageMs());
            // The CAN state in every row, so a trip without CAN can be explained afterwards (logcat rotates within
            // hours).
            float canMps = ai.flow.common.CanStatus.carSpeedMps();
            b.append(",\"can\":\"").append(ai.flow.common.CanStatus.shortText()).append("\",\"can_kmh\":")
             .append(Float.isFinite(canMps) ? String.format(java.util.Locale.ROOT, "%.1f", canMps * 3.6f) : "null")
             .append(",\"can_tramas\":").append(ai.flow.common.CanStatus.frames());
            ai.flow.common.PhoneSpeed.Fix fix = ai.flow.common.PhoneSpeed.position();   // 1.04: which road each row is on
            if (fix == null) b.append(",\"gps\":null");
            else b.append(String.format(java.util.Locale.ROOT, ",\"gps\":{\"lat\":%.6f,\"lon\":%.6f,\"precision_m\":%s,\"rumbo\":%s,"
                    + "\"alt_m\":%s,\"v_precision\":%s,\"hora_gnss_ms\":%d,\"reloj_desfase_ms\":%d}",
                    fix.lat, fix.lon, Float.isFinite(fix.accuracyM) ? String.format(java.util.Locale.ROOT, "%.1f", fix.accuracyM) : "null",
                    Float.isFinite(fix.bearingDeg) ? String.format(java.util.Locale.ROOT, "%.0f", fix.bearingDeg) : "null",
                    Double.isFinite(fix.altitudeM) ? String.format(java.util.Locale.ROOT, "%.1f", fix.altitudeM) : "null",
                    Float.isFinite(fix.speedAccuracy) ? String.format(java.util.Locale.ROOT, "%.2f", fix.speedAccuracy) : "null",
                    fix.gnssUtcMs, fix.clockOffsetMs));
            b.append(",\"imu\":").append(ai.flow.common.PhoneImu.takeJson(System.nanoTime()));   // 1.06: real turn, not the model's pose
            b.append(",\"cal_diag\":").append(JavaCalibrator.diagJson());   // 0.59: why the calibration does (not) move
            appendArr(b, "lanes", v11Out, V_LANES, 264);        // 4 lines x 33 points x (y, z), means
            appendArr(b, "lane_probs", v11Out, V_LANE_PROBS, 8);
            appendArr(b, "edges", v11Out, V_EDGES, 132);        // 2 edges x 33 x (y, z), means
            PlanReviewSnapshot reviewPlan = new PlanReviewSnapshot(activePlan, v11 == null, modelPlanValid, lastOutputNs, lastFrameTNs, System.nanoTime(), PLAN_MAX_AGE_NS);
            PlanEpochGate.Selection selectionReview = planSelection;
            b.append(",\"plan_seleccion\":").append(selectionReview == null ? "null" : selectionReview.json());
            b.append(",\"plan_pantalla_vinculo\":").append(publishedPlans.json());
            b.append(",\"edge_std\":[").append(String.format(java.util.Locale.ROOT, "%.3f,%.3f",
                    Math.exp(v11Out[V_EDGES + 132]), Math.exp(v11Out[V_EDGES + 132 + 66]))).append("]")
             .append(",\"gran_angular\":").append(usedWideReal)
             .append(",\"plan_valido\":").append(reviewPlan.valid)
             .append(",\"contexto_epoca\":").append(usedContextEpoch)
             .append(",\"plan_generacion\":").append(planGeneration)
             .append(",\"plan_edad_ms\":").append(reviewPlan.captureAgeMs)
             .append(",\"sin_par_reciente\":").append(System.currentTimeMillis() - lastNoPairMs < 1000)
             .append(",\"fps\":").append(String.format(java.util.Locale.ROOT, "%.1f", lastFps));
            b.append(",\"perfil_camaras\":\"").append(!DUAL ? "principal" : WIDE_20_TEST ? "doble_20hz_prueba" : "doble_5hz").append('"')
             .append(",\"amplia_desfase_ns\":").append(usedWideReal ? Long.toString(usedWideSkewNs) : "null")
             .append(",\"amplia_reloj_comun_verificado\":false")
             .append(",\"frame_captura_ns\":").append(usedCaptureNs).append(",\"frame_captura_anterior_ns\":").append(usedPreviousCaptureNs)
             .append(",\"frame_estado\":").append(usedStateFrameId).append(",\"reset_preparacion\":").append(usedPreparationTrace)
             .append(",\"reset_politica\":").append(usedPolicyTrace)
             .append(",\"plan_edad_local_ms\":").append(reviewPlan.localAgeMs)
             .append(",\"plan_diagnostico_ns\":").append(reviewPlan.observedAtNs)
             .append(",\"plan_diagnostico_generacion\":").append(reviewPlan.generation)
             .append(",\"politica_tiempos\":").append(policyTiming)
             .append(",\"politica_solicitudes\":").append(policyRequested).append(",\"politica_sustituidas\":").append(policyOverwritten);
            b.append(",\"captura_adaptativa\":").append(ADAPTIVE_CAPTURE).append(",\"captura_adaptativa_estado\":").append(ADAPTIVE_CAPTURE ? capturePacer.json() : "null");
            appendArr(b, "lead", v11Out, V_LEAD, 4);            // now: x, y, v, a of the first point
            // Raw meta (55 logits: engaged/brake/gas/desire... in 0.11.1 semantics): logged silently so the
            // event candidates for PREX can be evaluated offline before anything is spoken.
            appendArr(b, "meta", v11Out, 0, 55);
            appendArr(b, "lead_prob", v11Out, V_LEAD_PROB, 3);  // logits for now, +2 s, +4 s
            synchronized (policyOut) { appendArr(b, "plan", policyOut, 0, 495); }   // 33 x 15 means
            b.append("}\n");
            reviewLog.write(b.toString());
            reviewLog.flush();
            // Publish name and identity together; preparation may run concurrently.
            reviewImageRequest.set(new ReviewImageRequest(
                    String.format(java.util.Locale.ROOT, "%08d.jpg", frameId), frameId));
        } catch (Exception e) {
            // 1.36: was reviewDir = null without closing: a new folder and a leaked writer every 10 frames.
            try { if (reviewLog != null) reviewLog.close(); } catch (Exception ignored) {}
            reviewLog = null;
        }
    }
    volatile int calPct = -1, calStatus = -1;   // last liveCalibration, for the trip review
    // Calibration in the app. Its estimate drives the warp as soon as it has one block; the Python one is
    // only used before that.
    final JavaCalibrator jcal = JavaCalibrator.load("/sdcard/Download/prexpilot/calibracion-java.txt");
    int jcalApplied = -1;
    double[] appliedCalibrationRpy;
    int appliedCalibrationStatus = -1;
    int appliedCalibrationEpoch = 0;
    static final boolean GROUP_CALIBRATION = new java.io.File("/sdcard/flowpilot/calibracion-agrupada-prueba").isFile();
    static boolean calibrationNeedsApplication(double[] applied, double[] proposed, int oldStatus, int newStatus) {
        if (applied == null || oldStatus != newStatus) return true;
        for (int i=0;i<3;i++) if (!Double.isFinite(proposed[i]) || Math.abs(proposed[i]-applied[i]) >= Math.toRadians(0.1)) return true;
        return false;
    }
    final float[] poseTrans = new float[3], poseRot = new float[3], poseTransStd = new float[3];
    // Frozen vision: the GPU read can fail silently and repeat the previous output to the last digit while the
    // camera image changes. Detect it, keep it out of the calibrator and the policy, and rebuild the GPU session
    // if it lasts ~1 s.
    final float[] lastVision = new float[V_EDGES - V_LANES + 132];
    int visionBad = 0, visionRebuilds = 0, visionFrozenTotal = 0;
    long lastRebuildNs = 0;
    int diagN = 0;
    static final boolean DUMP = new java.io.File("/sdcard/flowpilot/v11-dump").isFile();
    static final boolean MODULE = new java.io.File("/sdcard/flowpilot/v11-module").isFile();
    static final boolean NCHW = MODULE || new java.io.File("/sdcard/flowpilot/v11-nchw").isFile();
    volatile boolean visionFrozen = false;

    static void appendArr(StringBuilder b, String name, float[] a, int off, int n) {
        b.append(",\"").append(name).append("\":[");
        for (int i = 0; i < n; i++) { if (i > 0) b.append(','); b.append(Math.round(a[off + i] * 1000) / 1000f); }
        b.append(']');
    }
    V11Prepare leanNarrow, leanWide;
    // Real wide camera for big_img. With /sdcard/flowpilot/doble-camara the app publishes the P30 Pro
    // ultra-wide (camera 3: 2.35 mm lens on a 6.6 mm-wide sensor, no factory calibration) at 640x480; big_img
    // is then warped from it instead of being cut out of the main camera, which leaves black borders where the
    // model expects a ~120° view. Same calibration rotation; the small rotation between the two cameras (model
    // output wide_from_device_euler) is not applied yet.
    static final boolean WIDE_20_TEST = new java.io.File("/sdcard/flowpilot/amplia-20hz").isFile();
    static final boolean DUAL = new java.io.File("/sdcard/flowpilot/doble-camara").isFile();
    public static boolean dualRequestedAtStart() { return DUAL; }
    public static boolean wide20RequestedAtStart() { return WIDE_20_TEST; }
    static final double WIDE_FOCAL_MM = 2.35, WIDE_SENSOR_W_MM = 6.6;
    java.nio.ByteBuffer wideImg;
    volatile boolean wideReal = false;
    long wideAtNs = 0;                  // when the last ultra-wide frame arrived
    long wideTsNs = 0;                  // its capture time (camera clock), or arrival if unknown
    long wideSofNs = 0;                 // last capture time published by the ultra-wide (wideRoadCameraState)
    long frameT, wideFrameT;            // capture times of the frames being prepared (prep thread)
    static final long WIDE_MAX_AGE_NS = 300_000_000L;   // older than this: back to the synthetic wide view
    V11Prepare leanWideSynthetic, leanWideReal;
    boolean lastUsedReal = false;
    INDArray wideIntrinsics;
    final INDArray[] wrapWideReal = {null};
    int wideW, wideH;
    String wideJpegPending;
    ai.flow.common.FrameRing wideFR;            // fallback private ring of ultra-wide copies (copy mode only)
    ai.flow.common.FrameRing wideSource;        // ring the latest ultra-wide lives in (camera's "wide" or wideFR)
    long lastWideAddr = 0; int wideSeq = 0, wideGeomGen = 0;
    ai.flow.common.FrameRing.Lease mainLease, pendingWideLease;   // prep thread: leases not yet handed to an item

    static void closeLeases(Prepared p) {
        if (p == null) return;
        if (p.mainLease != null) { p.mainLease.close(); p.mainLease = null; }
        if (p.wideLease != null) { p.wideLease.close(); p.wideLease = null; }
    }

    /** Latest ultra-wide frame (copied: it arrives inside the message) and, the first time, its geometry. */
    void updateWideCamera() {
        if (!DUAL) return;
        if (sh.updated("wideRoadCameraState")) sh.recv("wideRoadCameraState");   // drained; identity comes from the ring slot
        if (sh.updated("wideRoadCameraBuffer")) {
            Definitions.FrameBuffer.Reader wb = sh.recv("wideRoadCameraBuffer").getWideRoadCameraBuffer();
            int w = wb.getYWidth(), h = wb.getYHeight();
            long addr = wb.getImageAddress();
            // Validate the frame before using it.
            boolean valid = w > 0 && h > 0 && w % 2 == 0 && h % 2 == 0
                    && (addr != 0 || (wb.hasImage() && wb.getImage().size() == w * h * 3 / 2));
            if (valid) {
                if (wideImg == null || wideW != w || wideH != h) {
                    wideW = w; wideH = h;
                    wideGeomGen++;
                    lastWideAddr = 0;
                    double f = w * WIDE_FOCAL_MM / WIDE_SENSOR_W_MM;   // nominal: square pixels, centred, no distortion model
                    wideIntrinsics = Nd4j.createFromArray(new float[][]{{(float) f, 0, w / 2f}, {0, (float) f, h / 2f}, {0, 0, 1}});
                    leanWideReal = new V11Prepare(w, h, "wide");
                    v11Wide.clear();   // new geometry: never pair images of two different set-ups (review)
                    wrapWideReal[0] = Preprocess.getWrapMatrix(augmentRot, fcam_intrinsics, wideIntrinsics, true, true);   // new geometry
                    System.out.println(String.format(java.util.Locale.ROOT, "PREXPILOT 0.11.1: gran angular real %dx%d, focal %.1f px", w, h, f));
                }
                if (addr != 0) {
                    // Camera's own leased ring: frameId and capture time are stored WITH the pixels, read atomically.
                    wideSource = ai.flow.common.FrameRing.named("wide");
                    ai.flow.common.FrameRing.Lease peek = wideSource == null ? null : wideSource.lease(addr, -1);
                    if (peek != null) {
                        lastWideAddr = addr; wideSeq = peek.frameId; wideTsNs = peek.captureNs; wideAtNs = System.nanoTime();
                        wideImg = peek.pixels();   // marks that a frame exists (not read through this reference)
                        peek.close();
                    }
                } else {
                    // Fallback (copy mode): our own ring; capture time = arrival.
                    if (wideFR == null || wideFR != wideSource) { wideFR = new ai.flow.common.FrameRing(w * h * 3 / 2, false); wideSource = wideFR; }
                    java.nio.ByteBuffer slot = wideFR.beginWrite();
                    if (slot != null) {
                        slot.put(wb.getImage().asByteBuffer());
                        wideAtNs = System.nanoTime(); wideTsNs = wideAtNs;
                        lastWideAddr = wideFR.writingAddress();
                        wideFR.endWrite(++wideSeq, wideTsNs);
                        wideImg = slot;
                    }
                }
            }
        }
        // Fresh only: if the ultra-wide stops, the last frame must not stand in for minutes.
        wideReal = wideImg != null && System.nanoTime() - wideAtNs < WIDE_MAX_AGE_NS;
    }
    int leanCheck = 0;   // created with the model (OpenCV must already be loaded)
    // Flags read once at start: /sdcard/flowpilot/cache-amplia-verifica (compare every reuse with a fresh preparation)
    // and /sdcard/flowpilot/sin-cache-amplia (A/B without the cache).
    final WidePrepareCache wideCache = new WidePrepareCache();
    {
        wideCache.verify = new java.io.File("/sdcard/flowpilot/cache-amplia-verifica").exists();
        wideCache.disabled = new java.io.File("/sdcard/flowpilot/sin-cache-amplia").exists();
    }
    final java.util.concurrent.ExecutorService wideExec = java.util.concurrent.Executors.newSingleThreadExecutor(r -> {
        Thread t = new Thread(r, "modeld-prep-wide"); t.setDaemon(true); t.setPriority(Thread.MAX_PRIORITY); return t; });
    static final boolean ADAPTIVE_CAPTURE = new java.io.File("/sdcard/flowpilot/captura-adaptativa-prueba").isFile();
    public static boolean adaptiveCaptureAtStart() { return ADAPTIVE_CAPTURE; }
    final AdaptiveCapturePacer capturePacer = new AdaptiveCapturePacer();
    final Object policyLock = new Object();
    // 0.63: policy has normal priority. Low-priority replay is available only for desk comparisons.
    static final boolean POLICY_LOW_TEST = new java.io.File("/sdcard/flowpilot/policy-prioridad-baja").isFile();
    static final boolean POLICY_SAME_TEST = new java.io.File("/sdcard/flowpilot/policy-prioridad-igual-prueba").isFile();
    volatile String policyTiming = "null";
    long policyQueuedNs, policyLeaseNs, policyRequested, policyOverwritten;

    final PolicyInputBuffer pendingPolicyInputs = new PolicyInputBuffer(HIST * FEAT,HIST * 8,2);
    final float[] policyOutNext = new float[POLICY_OUT];
    boolean policyPending = false;
    int policyTick = 0;
    // Bench-only: schedule policy independently of the unchanged 200 ms image/history spacing.
    // Black box: last ~13 s of model inputs/outputs in RAM, written only around a lost plan. Off by default.
    static final boolean CAJA_NEGRA = new java.io.File("/sdcard/flowpilot/caja-negra").isFile();
    final CajaNegra caja = CAJA_NEGRA ? new CajaNegra(new java.io.File("/sdcard/Download/prexpilot/caja-negra"), 260, System::nanoTime) : null;
    static final boolean POLICY_10HZ_TEST = new java.io.File("/sdcard/flowpilot/policy-10hz-prueba").isFile();
    static final boolean POLICY_NATIVE_RATE_TEST = new java.io.File("/sdcard/flowpilot/shadow-policy-20hz").isFile();
    final CaptureClock policyClock = new CaptureClock(
            POLICY_NATIVE_RATE_TEST ? 50_000_000L : POLICY_10HZ_TEST ? 100_000_000L : PAIR_GAP_NS,
            500_000_000L);
    static final boolean PLAN_CONTINUITY_AUDIT = new java.io.File("/sdcard/flowpilot/plan-continuidad-prueba").isFile();
    final PlanContinuityAudit planContinuityAudit = new PlanContinuityAudit();
    final ResetAudit preparationAudit = new ResetAudit(), policyAudit = new ResetAudit();
    String usedPreparationTrace="null", usedPolicyTrace="null";
    long usedCaptureNs, usedPreviousCaptureNs; int usedStateFrameId;
    final PreparationEpoch preparationEpoch = new PreparationEpoch(500_000_000L);
    final PlanEpochGate planGate = new PlanEpochGate();
    PlanEpochGate.Request pendingPlanRequest;
    static final boolean POLICY_UI_TEST = !new java.io.File("/sdcard/flowpilot/policy-consumidor-ui-desactivar").isFile();
    static final boolean POLICY_DISPLAY_AUDIT = new java.io.File("/sdcard/flowpilot/policy-consumidor-ui-auditoria").isFile();
    static final boolean POLICY_SNAPSHOT_TEST = new java.io.File("/sdcard/flowpilot/policy-snapshot-prueba").isFile();
    final PublishedPolicySnapshot policySnapshots = (POLICY_SNAPSHOT_TEST || POLICY_UI_TEST)
            ? new PublishedPolicySnapshot(java.util.UUID.randomUUID().toString()) : null;
    final VisionShadowExport shadowVision = new java.io.File("/sdcard/flowpilot/shadow-vision-capture").isFile()
            ? new VisionShadowExport() : null;
    final PolicyDisplayBridge policyDisplay = POLICY_UI_TEST ? new PolicyDisplayBridge(policySnapshots,16) : null;
    long policyDisplayWorkToken,policyDisplayContext,policyDisplayObservedNs;
    float policyDisplayRoll,policyDisplayPitch,policyDisplayYaw;
    PublishedPolicySnapshot.Context pendingPolicySnapshotContext;
    static final boolean POLICY_SNAPSHOT_PROBE_TEST = new java.io.File("/sdcard/flowpilot/policy-snapshot-sonda").isFile();
    final java.util.concurrent.atomic.AtomicBoolean snapshotProbeStarted=new java.util.concurrent.atomic.AtomicBoolean();
    long planGeneration;
    volatile boolean modelPlanValid;
    volatile PlanEpochGate.Plan activePlan;
    volatile PlanEpochGate.Selection planSelection;
    final PublishedPlanLedger publishedPlans = new PublishedPlanLedger(16);
    long outputPublicationToken;
    // Experimental publication cutoff, aligned with the temporal reset gap; not a validated control budget.
    static final long PLAN_MAX_AGE_NS = 500_000_000L;
    long usedContextEpoch;
    long usedWideSkewNs; boolean usedWideReal;
    volatile long policyReqTNs = 0, planTNs = 0, lastFrameTNs = 0;   // capture times: plan age = frame - plan context
    volatile long policyLastNs = 0;
    volatile long lastOutputNs = 0;   // stall watchdog
    Thread policyThread;

    void startPolicyThread() {
        policyThread = new Thread(() -> {
            System.out.println("PREXPOLICY_CONFIG priority_java=" + Thread.currentThread().getPriority()
                    + " kernel=" + PolicyThreadConfig.currentKernelJson());
            PolicyInputBuffer runningPolicyInputs = new PolicyInputBuffer(HIST * FEAT,HIST * 8,2);
            PlanEpochGate.Request request = null;
            PublishedPolicySnapshot.Context snapshotContext = null;
            long sequence=0;
            while (!exit) {
                long queuedNs, leaseNs;
                synchronized (policyLock) {
                    while (!policyPending && !exit) { try { policyLock.wait(200); } catch (InterruptedException e) { return; } }
                    if (exit) return;
                    runningPolicyInputs.copyFrom(pendingPolicyInputs); policyPending = false;
                    request = pendingPlanRequest; queuedNs=policyQueuedNs; leaseNs=policyLeaseNs;
                    snapshotContext = pendingPolicySnapshotContext;
                }
                PolicyRuntimeStats.Sample runtimeStart = PolicyRuntimeStats.take();
                long t = System.nanoTime();
                int admissionRejected=planGate.rejectBeforeRun(request,t,PLAN_MAX_AGE_NS);
                if (admissionRejected != 0) {
                    if (caja != null) caja.pipeline(PipelineTrace.POLICY_DROP,request==null?-1:request.captureNs,
                            request==null?-1:request.generation,request==null?Long.MIN_VALUE:request.observedNs,
                            0,queuedNs,t,t,admissionRejected,-1);
                    policyTiming=PolicyTiming.json(++sequence,request==null?-1:request.generation,
                            request==null?-1:request.captureNs,leaseNs,queuedNs,t,t,false,false,Thread.currentThread().getPriority());
                    policyTiming=policyTiming.substring(0,policyTiming.length()-1)+",\"admision_rechazos\":"+admissionRejected+"}";
                    System.out.println("PREXPOLICY " + policyTiming);
                    // No inference, completion record, or pacer sample for work that did not run.
                    continue;
                }
                if (caja != null) caja.pipeline(PipelineTrace.POLICY_START,request.captureNs,request.generation,
                        request.observedNs,0,queuedNs,t,t,0,-1);
                if (ADAPTIVE_CAPTURE) capturePacer.started(t);
                boolean ran=SCARAB
                        ? policy.run(new String[]{"desire_pulse", "traffic_convention", "features_buffer", "action_t"},
                        new float[][]{runningPolicyInputs.desire, runningPolicyInputs.traffic, runningPolicyInputs.features,
                                ai.flow.common.ModeloElegido.ACTION_T}, policyOutNext)
                        : policy.run(new String[]{"desire_pulse", "traffic_convention", "features_buffer"},
                        new float[][]{runningPolicyInputs.desire, runningPolicyInputs.traffic, runningPolicyInputs.features}, policyOutNext);
                long finish=System.nanoTime();
                PlanEpochGate.Plan completion=ran
                        ? planGate.publishLiveAndRead(request,policyOutNext,System.nanoTime(),PLAN_MAX_AGE_NS) : null;
                boolean published=completion!=null;
                if(policySnapshots!=null)policySnapshots.record(snapshotContext,completion,
                        queuedNs,t,finish,System.nanoTime(),PLAN_MAX_AGE_NS);
                if (caja != null) caja.pipeline(PipelineTrace.POLICY_END,request.captureNs,request.generation,
                        request.observedNs,0,queuedNs,t,finish,0,-1);
                if (caja != null) caja.policy(request==null?-1:request.captureNs, request==null?-1:request.generation, t, finish, ran, published,
                        runningPolicyInputs.desire, runningPolicyInputs.features, policyOutNext);
                // 1.45: NAP's steering chain in Java, shadow only (no CAN out), when /sdcard/flowpilot/nap-sombra exists.
                // Never let the shadow stop the model: any failure turns it off for the rest of the session.
                if (published && ai.flow.common.NapSombra.ENABLED) {
                    try { ai.flow.common.NapSombra.plan(request.captureNs, System.nanoTime(), policyOutNext); }
                    catch (Throwable e) { ai.flow.common.NapSombra.disable(e); }
                }
                // El lazo de control de NAP en sombra recibe cada plan publicado.
                if (published && ai.flow.common.nap.NapLoop.ENABLED) {
                    try { ai.flow.common.nap.NapLoop.plan(System.nanoTime(), policyOutNext); } catch (Throwable e) { ai.flow.common.nap.NapLoop.disable(e); }
                }
                if (ADAPTIVE_CAPTURE) capturePacer.finished(finish);
                PolicyRuntimeStats.Sample runtimeEnd = PolicyRuntimeStats.take();
                policyLastNs = finish - t;
                policyTiming=PolicyTiming.json(++sequence,request==null?-1:request.generation,
                        request==null?-1:request.captureNs,leaseNs,queuedNs,t,finish,ran,published,Thread.currentThread().getPriority());
                policyTiming = policyTiming.substring(0, policyTiming.length()-1) + ",\"runtime_hilo\":" + PolicyRuntimeStats.json(runtimeStart, runtimeEnd) + "}";
                System.out.println("PREXPOLICY " + policyTiming);
                if (ADAPTIVE_CAPTURE && sequence % 25 == 0) System.out.println("PREX_CAPTURE_PACER " + capturePacer.json());
            }
        }, "modeld-policy");
        policyThread.setDaemon(true);
        // Normal priority avoids starving fresh plans behind preparation; no model or expiry change.
        policyThread.setPriority(PolicyThreadConfig.priority(POLICY_LOW_TEST, POLICY_SAME_TEST));
        policyThread.start();
        startSnapshotProbe();
    }

    private void startSnapshotProbe(){
        if(!POLICY_SNAPSHOT_PROBE_TEST||policySnapshots==null||!snapshotProbeStarted.compareAndSet(false,true))return;
        PolicySnapshotProbe.Source source=new PolicySnapshotProbe.Source(){
            public PublishedPolicySnapshot.Ticket latest(){return latestPolicySnapshot();}
            public String json(PublishedPolicySnapshot.Ticket t){return policySnapshotJson(t);}
            public long lastOutputNs(){return ModelExecutorF2.this.lastOutputNs;}
            public boolean running(){return !stopped&&!exit;}
            public void stop(){ModelExecutorF2.this.stop();}
        };
        PolicySnapshotProbe.Output output=new PolicySnapshotProbe.Output(){
            public void log(String json){System.out.println("PREX_POLICY_SNAPSHOT_PROBE "+json);}
            public void fixture(String session,String json)throws Exception{
                java.io.File dir=new java.io.File("/sdcard/Download/prexpilot");
                if(!dir.isDirectory()&&!dir.mkdirs())throw new java.io.IOException("probe directory");
                java.io.File file=new java.io.File(dir,"policy-snapshot-prueba-"+session+".json");
                if(!file.createNewFile())throw new java.io.IOException("probe output already exists");
                try(java.io.FileOutputStream out=new java.io.FileOutputStream(file)){
                    out.write(json.getBytes(java.nio.charset.StandardCharsets.UTF_8));
                }
                System.out.println("PREX_POLICY_SNAPSHOT_FIXTURE "+file.getAbsolutePath());
            }
        };
        Thread probe=new Thread(new PolicySnapshotProbe(source,output,System::nanoTime,Thread::sleep,
                90_000_000_000L,20),"prex-policy-snapshot-probe");
        probe.setDaemon(true);probe.start();
    }
    final long[] v11Stat = new long[2];
    int v11StatN = 0;
    final float[] v11Out = new float[V11_OUT], policyOut = new float[POLICY_OUT];
    final java.util.ArrayDeque<TF> featQ = new java.util.ArrayDeque<>();   // hidden states with their capture time
    // Ráfagas de entradas/salidas de visión para comparar GPU y NPU en casa (RafagasNpu).
    final RafagasNpu rafagas = RafagasNpu.activo() && !SCARAB ? new RafagasNpu(new java.io.File("/sdcard/Download/prexpilot/rafagas-npu")) : null;
    final float[] featBuf = new float[HIST * FEAT], desireBuf = new float[HIST * 8], traffic = {1f, 0f};   // is_rhd = false: wheel on the left, driving on the right (openpilot traffic_convention[int(is_rhd)] = 1)
    static final float[] ZERO_FEAT = new float[FEAT];

    /** DesireHelper de NAP (NapDesire, igual que el Python en evals/nap-control/NapDesireTest). Como modeld: tras cada
     *  plan, la probabilidad de cambio de carril del modelo (softmax de desire_state) y carState actualizan el estado;
     *  el deseo resultante entra como pulso en la imagen siguiente. dt real entre imágenes. */
    final ai.flow.common.nap.NapDesire napDesire = new ai.flow.common.nap.NapDesire();
    long napDesireTNs = Long.MIN_VALUE;
    void napDesireUpdate(boolean havePlan, long tNs) {
        double dt = napDesireTNs == Long.MIN_VALUE ? 0.05 : Math.max(0, Math.min(0.2, (tNs - napDesireTNs) / 1e9));
        napDesireTNs = tNs;
        double prob;
        synchronized (policyOut) { prob = havePlan ? ai.flow.common.nap.NapDesire.laneChangeProb(policyOut, 990) : 1.0; }
        ai.flow.common.nap.NapLoop.Car c = ai.flow.common.nap.NapLoop.car();
        int before = napDesire.laneChangeState;
        if (c == null) napDesire.update(false, false, false, 0, 0, false, false, false, prob, dt);
        else napDesire.update(c.leftBlinker, c.rightBlinker, c.steeringPressed, c.steeringTorque, c.vEgo, false, false, c.latActive, prob, dt);
        if (napDesire.laneChangeState != before)
            System.out.println("PREXNAPDESIRE cambio de carril: estado " + before + " → " + napDesire.laneChangeState + " (dir " + napDesire.laneChangeDirection + ", prob " + String.format(java.util.Locale.ROOT, "%.3f", prob) + ")");
    }

    /** Openpilot 0.11.1 policy context: 25 hidden states 0.2 s apart (5 Hz, 4.8 s), chosen by capture time:
     *  «every 4th frame» was 0.2 s only at 20 Hz; at ~16 fps the context covered ~6 s. */
    void pushFeatures(float[] vision, long tNs) {
        float[] h = new float[FEAT];
        System.arraycopy(vision, V_HIDDEN, h, 0, FEAT);
        featQ.addLast(new TF(h, tNs));
        while (featQ.size() > 2 && featQ.peekFirst().t < tNs - (HIST * PAIR_GAP_NS + PAIR_GAP_NS)) featQ.removeFirst();
        for (int k = 0; k < HIST; k++) {
            long target = tNs - (HIST - 1 - k) * PAIR_GAP_NS;
            float[] best = ZERO_FEAT; long err = Long.MAX_VALUE;
            for (TF f : featQ) { long e = Math.abs(f.t - target); if (e < err) { err = e; best = f.d; } }
            if (err > PAIR_GAP_NS * 3 / 4) best = ZERO_FEAT;   // nothing near that moment yet (start)
            System.arraycopy(best, 0, featBuf, k * FEAT, FEAT);
        }
    }

    /** Writes the 0.11.1 outputs into F2's raw output layout (what PrexPilot's parser expects). */
    void fillF2Outputs(float[] out) {
        Arrays.fill(out, 0f);
        int g = CommonModelF2.PLAN_MHP_GROUP_SIZE;
        synchronized (policyOut) {
            System.arraycopy(policyOut, 0, out, CommonModelF2.PLAN_IDX, 990);   // hypothesis 0: 33x15 means, then stds
            System.arraycopy(policyOut, 990, out, CommonModelF2.DESIRE_STATE_IDX, 8);
            if (SCARAB) {   // coche de delante: lo da la política; sin plan vigente, ninguno (0 sería un 50 %)
                System.arraycopy(policyOut, 1000, v11Out, V_LEAD, 147);
                if (planTNs == 0) Arrays.fill(v11Out, V_LEAD_PROB, V_LEAD_PROB + 3, -10f);
            }
        }
        for (int i = 0; i < CommonModelF2.PLAN_MHP_N; i++) out[CommonModelF2.PLAN_IDX + (i + 1) * g - 1] = i == 0 ? 10f : -10f;
        System.arraycopy(v11Out, V_LANES, out, CommonModelF2.LL_IDX, CommonModelF2.LL_PROB_IDX - CommonModelF2.LL_IDX);
        System.arraycopy(v11Out, V_LANE_PROBS, out, CommonModelF2.LL_PROB_IDX, CommonModelF2.RE_IDX - CommonModelF2.LL_PROB_IDX);
        System.arraycopy(v11Out, V_EDGES, out, CommonModelF2.RE_IDX, CommonModelF2.LEAD_IDX - CommonModelF2.RE_IDX);
        // Lead car: 0.11.1 gives one trajectory per time offset (now, +2 s, +4 s: 6 points x [x, y, v, a]
        // means, then log-stds) and a probability logit per offset. F2 expects 5 hypotheses of [24 means, 24
        // log-stds, 3 selection logits] and picks, per offset, the hypothesis with the highest logit:
        // trajectory k goes into hypothesis k, which wins offset k. Checked against the old model on the
        // driver's videos (motorway: same car at 47-55 m vs 47-70 m, same side).
        int lg = CommonModelF2.LEAD_MHP_GROUP_SIZE, lv = CommonModelF2.LEAD_MHP_VALS;
        for (int h = 0; h < CommonModelF2.LEAD_MHP_N; h++) {
            int b = CommonModelF2.LEAD_IDX + h * lg;
            for (int k = 0; k < CommonModelF2.LEAD_MHP_SELECTION; k++) out[b + 2 * lv + k] = -10f;
            if (h < 3) {
                System.arraycopy(v11Out, V_LEAD + h * lv, out, b, lv);
                System.arraycopy(v11Out, V_LEAD + 3 * lv + h * lv, out, b + lv, lv);
                out[b + 2 * lv + h] = 10f;
            }
        }
        System.arraycopy(v11Out, V_LEAD_PROB, out, CommonModelF2.LEAD_PROB_IDX, 3);
        for (int i = CommonModelF2.META_IDX; i < CommonModelF2.POSE_IDX; i++) out[i] = -10f;  // no brake/alert probabilities
        // Pose: same order (trans, rot, log-std trans, log-std rot); F2 rotations are in degrees, 0.11.1 in radians.
        float deg = (float) (180.0 / Math.PI), logDeg = (float) Math.log(deg);
        for (int i = 0; i < 3; i++) {
            out[CommonModelF2.POSE_IDX + i] = v11Out[V_POSE + i];
            out[CommonModelF2.POSE_IDX + 3 + i] = v11Out[V_POSE + 3 + i] * deg;
            out[CommonModelF2.POSE_IDX + 6 + i] = v11Out[V_POSE + 6 + i];
            out[CommonModelF2.POSE_IDX + 9 + i] = v11Out[V_POSE + 9 + i] + logDeg;
        }
    }
    final java.util.ArrayDeque<TF> v11Narrow = new java.util.ArrayDeque<>(), v11Wide = new java.util.ArrayDeque<>();

    /** Current frame (channels 6..11) of a prepared F2-style tensor, as floats. */
    static float[] currentFrame(INDArray prepared) {
        // Channels 6..11 are the second half of the contiguous [1,12,128,256] buffer: copy that range
        // directly (ND4J slicing + dup cost ~80 ms per frame and left the model waiting).
        int half = 6 * 128 * 256;
        float[] out = new float[half];
        java.nio.FloatBuffer fb = prepared.data().asNioFloat();
        fb.position(half);
        fb.get(out, 0, half);
        return out;
    }

    /** A prepared frame (or hidden state) and when its camera image was taken. */
    static final class TF { final float[] d; final long t; TF(float[] d, long t) { this.d = d; this.t = t; } }
    static final long PAIR_GAP_NS = 200_000_000L;   // openpilot pairs the current image with the one 0.2 s before
    static final float[] ZERO_FRAME = new float[6 * 128 * 256];
    static volatile long pairGapSumNs = 0; static volatile int pairGapN = 0;   // measured image gap, for the log
    static final long PAIR_TOLERANCE_NS = 75_000_000L;   // at 10 fps the nearest frame is within 50 ms
    static volatile long pairErrMaxNs = 0; static volatile int pairMisses = 0, pairMissesWide = 0;
    static volatile V11Prepare widePrepForStats;
    static volatile long lastNoPairMs = 0;   // to tell wide-history misses apart in the log
    static long gapOf(java.util.ArrayDeque<TF> hist, float[] d, long tNs) { for (TF f : hist) if (f.d == d) return tNs - f.t; return 0; }

    /** Writes [image from ~0.2 s ago, current image] (12 channels) into dst in MNN's GPU layout NC4HW4. By capture
     *  time, not by frame count: the model was trained at 20 Hz, where 0.2 s is 4 frames; at our ~16 fps four
     *  frames are 0.25 s and the model saw everything ~27 % faster than it was. */
    static long pairC4(java.util.ArrayDeque<TF> hist, float[] cur, long tNs, java.nio.FloatBuffer dst, float[] nchwOut, V11Prepare recycler) {
        hist.addLast(new TF(cur, tNs));
        while (hist.size() > 2 && hist.peekFirst().t < tNs - 3 * PAIR_GAP_NS) {   // keep ~0.6 s
            float[] d = hist.removeFirst().d;
            if (d != ZERO_FRAME && recycler != null) recycler.recycle(d);
        }
        float[] old = ZERO_FRAME;
        long best = Long.MAX_VALUE, target = tNs - PAIR_GAP_NS;
        for (TF f : hist) {
            if (f.d == cur || f.t > tNs - PAIR_GAP_NS / 2) continue;
            long e = Math.abs(f.t - target);
            if (e < best) { best = e; old = f.d; }
        }
        // Explicit tolerance: after a stall the nearest image can be far older than 0.2 s; then there is
        // no valid previous image, as at start-up, instead of a wrong time base.
        if (old != ZERO_FRAME && best > PAIR_TOLERANCE_NS) { old = ZERO_FRAME; pairMisses++; if (recycler == widePrepForStats) pairMissesWide++; }
        if (old == ZERO_FRAME) lastNoPairMs = System.currentTimeMillis();   // marked in the trip log: those outputs are evaluated apart
        if (old != ZERO_FRAME) {
            long gap = gapOf(hist, old, tNs);
            pairGapSumNs += gap; pairGapN++;
            pairErrMaxNs = Math.max(pairErrMaxNs, Math.abs(gap - PAIR_GAP_NS));
        }
        long previousNs=old==ZERO_FRAME?-1:tNs-gapOf(hist,old,tNs);
        packC4(old,cur,dst,nchwOut);
        return previousNs;
    }
    /** The caller owns the arrays throughout packing; no reference escapes. */
    static void packC4(float[] old,float[] cur,java.nio.FloatBuffer dst,float[] nchwOut) {
        int hw = 128 * 256;
        if (nchwOut != null) { System.arraycopy(old, 0, nchwOut, 0, 6 * hw); System.arraycopy(cur, 0, nchwOut, 6 * hw, 6 * hw); }
        if (!NativeC4Packing.pack(old, cur, dst, hw)) {
            float[] tmp = c4Tmp.get();
            if (C4_ORIGINAL) C4Packing.original(old, cur, tmp, hw);
            else C4Packing.tiled(old, cur, tmp, hw);
            dst.clear(); dst.put(tmp, 0, 12 * hw); dst.flip();
        }
    }
    static final boolean C4_ORIGINAL = new java.io.File("/sdcard/flowpilot/c4-pack-original").isFile();
    static final ThreadLocal<float[]> c4Tmp = ThreadLocal.withInitial(() -> new float[12 * 128 * 256]);
    final java.util.concurrent.ArrayBlockingQueue<java.nio.FloatBuffer[]> c4Free = new java.util.concurrent.ArrayBlockingQueue<>(3);
    static java.nio.FloatBuffer directFloats(int n) {
        return java.nio.ByteBuffer.allocateDirect(n * 4).order(java.nio.ByteOrder.nativeOrder()).asFloatBuffer();
    }
    long statN = 0, statStart = System.nanoTime();
    public long iterationNum = 1;

    public static final int[] imgTensorShape = {1, 12, 128, 256};
    public static final int[] desireTensorShape = {1, 8};
    public static final int[] trafficTensorShape = {1, 2};
    public static final int[] stateTensorShape = {1, 512};
    public static final int[] outputTensorShape = {1, 6609};

    public static final Map<String, int[]> inputShapeMap = new HashMap<>();
    public static final Map<String, int[]> outputShapeMap = new HashMap<>();
    public final INDArray desireNDArr = Nd4j.zeros(desireTensorShape);
    public final INDArray trafficNDArr = Nd4j.zeros(trafficTensorShape);
    public final INDArray stateNDArr = Nd4j.zeros(stateTensorShape);
    public final float[] netOutputs = new float[(int)numElements(outputTensorShape)];
    public final INDArray augmentRot = Nd4j.zeros(3);
    public final INDArray augmentTrans = Nd4j.zeros(3);
    public final float[]prevDesire = new float[CommonModelF2.DESIRE_LEN];
    public final float[]desireIn = new float[CommonModelF2.DESIRE_LEN];
    public final Map<String, INDArray> inputMap =  new HashMap<>();
    public final Map<String, float[]> outputMap =  new HashMap<>();
    public final Parser parser = new Parser();

    public final ParamsInterface params = ParamsInterface.getInstance();

    public static final int[] FULL_FRAME_SIZE = Camera.frameSize;
    public static INDArray fcam_intrinsics = Camera.fcam_intrinsics.dup();
    public final ZMQPubHandler ph = new ZMQPubHandler();
    public final ZMQSubHandler sh = new ZMQSubHandler(true);
    public Definitions.LiveCalibrationData.Reader liveCalib;

    public long start, end, timestamp;
    public int lastFrameID = -1;
    public int firstFrameID = -1;
    public int totalFrameDrops = 0;
    public int frameDrops = 0; // per iteration
    public ModelRunner modelRunner;
    Definitions.FrameData.Reader frameData;
    Definitions.FrameBuffer.Reader msgFrameBuffer;
    public MsgCameraOdometery msgCameraOdometery = new MsgCameraOdometery();
    public MsgModelDataV2 msgModelDataV2 = new MsgModelDataV2();
    ByteBuffer imgBuffer;
    int desire;


    public ModelExecutorF2(ModelRunner modelRunner){
        this.modelRunner = modelRunner;
    }

    public boolean isIntrinsicsValid(PrimitiveList.Float.Reader intrinsics){
        // TODO: find better ways to check validity.
        return intrinsics.get(0)!=0 & intrinsics.get(2)!=0 & intrinsics.get(4)!=0 & intrinsics.get(5)!=0 & intrinsics.get(8)!=0;
    }

    public void updateCameraMatrix(PrimitiveList.Float.Reader intrinsics){
        if (!isIntrinsicsValid(intrinsics))
            return;
        for (int i=0; i<3; i++){
            for (int j=0; j<3; j++){
                fcam_intrinsics.put(i, j, intrinsics.get(i*3 + j));
            }
        }
    }

    final ai.flow.common.FrameRing.Viewer frameViews = new ai.flow.common.FrameRing.Viewer();
    long mainLeaseAcquiredNs;
    long leaseStatNs, leaseMaxNs, queueStatNs; int leaseStatCount;
    int curFrameId; long curSofNs;   // identity of the frame in imgBuffer (from its ring slot when there is one)

    public void updateCameraState(){
        frameData = sh.recv("roadCameraState").getRoadCameraState();
        msgFrameBuffer = sh.recv("roadCameraBuffer").getRoadCameraBuffer();
        long frameAddr = msgFrameBuffer.getImageAddress();   // shared frame (FrameRing), no copy
        if (mainLease != null) { mainLease.close(); mainLease = null; }   // a frame that never became an item
        curFrameId = frameData.getFrameId(); curSofNs = frameData.getTimestampSof();
        if (frameAddr != 0) {
            // The identity comes from the slot itself (frameId + capture time written with the pixels). roadCameraState
            // and roadCameraBuffer are two «keep last» sockets: once read one frame apart they stay one apart for good,
            // and checking the slot against the state's frameId would then skip every frame.
            mainLease = ai.flow.common.FrameRing.acquire(frameAddr, -1);
            if (mainLease != null) { curFrameId = mainLease.frameId; curSofNs = mainLease.captureNs; mainLeaseAcquiredNs = System.nanoTime(); }
            imgBuffer = mainLease != null ? mainLease.pixels() : null;   // null: being written -> skip
        } else imgBuffer = updateImageBuffer(msgFrameBuffer, imgBuffer);
        if (imgBuffer == null) return;
        // PrexPilot: «camera covered or dirty» check on the luminance (samples one frame in five).
        if (msgFrameBuffer.getEncoding() != Definitions.FrameBuffer.Encoding.RGB)
            ai.flow.common.CameraBlockage.feed(imgBuffer, msgFrameBuffer.getYWidth(), msgFrameBuffer.getYHeight(),
                    msgFrameBuffer.getStride(), Math.max(1, msgFrameBuffer.getYPixelStride()));
    }

    public void run(){
        Thread.currentThread().setPriority(Thread.MAX_PRIORITY);
        System.loadLibrary(Core.NATIVE_LIBRARY_NAME);

        INDArray netInputBuffer;

        ph.createPublishers(Arrays.asList("modelV2", "cameraOdometry"));
        sh.createSubscribers(Arrays.asList("roadCameraState", "roadCameraBuffer", "lateralPlan", "liveCalibration"));
        if (DUAL) sh.createSubscribers(Arrays.asList("wideRoadCameraBuffer", "wideRoadCameraState"));

        inputShapeMap.put("input_imgs", imgTensorShape);
        inputShapeMap.put("initial_state", stateTensorShape);
        inputShapeMap.put("desire", desireTensorShape);
        inputShapeMap.put("traffic_convention", trafficTensorShape);
        outputShapeMap.put("outputs", outputTensorShape);

        inputMap.put("initial_state", stateNDArr);
        inputMap.put("desire", desireNDArr);
        inputMap.put("traffic_convention", trafficNDArr);
        outputMap.put("outputs", netOutputs);

        modelRunner.init(inputShapeMap, outputShapeMap);
        modelRunner.warmup();


        try {
            updateCameraState();
            updateCameraMatrix(frameData.getIntrinsics());
        } finally {
            // This startup probe needs geometry only. Holding its pixels while MNN loads
            // pins the ring's next writable slot after one turn and stalls camera delivery.
            if (mainLease != null) { mainLease.close(); mainLease = null; }
            mainLeaseAcquiredNs = 0;
            imgBuffer = null; // preparation must acquire a current frame after model loading
        }
        // Build the first crop only after accepting camera intrinsics from the startup probe.
        INDArray wrapMatrix = Preprocess.getWrapMatrix(augmentRot, fcam_intrinsics, fcam_intrinsics, false, false);

        desireNDArr.put(0, 0, 1);

        // TODO:Clean this shit.
        ImagePrepare imagePrepare;
        boolean rgb = msgFrameBuffer.getEncoding() == Definitions.FrameBuffer.Encoding.RGB;
        imagePrepare = new ImagePrepareCPU(FULL_FRAME_SIZE[0], FULL_FRAME_SIZE[1], rgb, msgFrameBuffer.getYWidth(), msgFrameBuffer.getYHeight(),
                msgFrameBuffer.getYPixelStride(), msgFrameBuffer.getUvWidth(), msgFrameBuffer.getUvHeight(), msgFrameBuffer.getUvPixelStride(),
                msgFrameBuffer.getUOffset(), msgFrameBuffer.getVOffset(), msgFrameBuffer.getStride());

        lastFrameID = frameData.getFrameId();

        initialized = true;
        params.putBool("ModelDReady", true);
        // PrexPilot pipeline: a preparation thread warps frame N+1 on the CPU while this thread runs the
        // network on frame N on the GPU, so a cycle costs max(warp, network) instead of their sum.
        // Only the preparation thread reads messages (SubMaster is not thread-safe); this one only runs
        // the network and publishes.
        java.util.concurrent.ArrayBlockingQueue<Prepared> ready = new java.util.concurrent.ArrayBlockingQueue<>(1);
        // Three fixed input buffers (one being written, one waiting, one in the network) instead of a fresh
        // copy per frame: a new native buffer every frame grew the process by ~35 MB per 30 s until JavaCPP's
        // 1.5 GB limit closed the app after ~20 minutes.
        java.util.concurrent.ArrayBlockingQueue<INDArray> free = new java.util.concurrent.ArrayBlockingQueue<>(3);
        for (int i = 0; i < 3; i++) free.offer(Nd4j.zeros(imgTensorShape));
        final INDArray[] wrap = {wrapMatrix};   // updated by the preparation thread only
        final INDArray[] wrapWide = {Preprocess.getWrapMatrix(augmentRot, fcam_intrinsics, fcam_intrinsics, false, true)};
        ImagePrepare imagePrepareWide = null;
        if (new java.io.File(V11_FLAG).isFile()) {
            try {
                v11 = new java.io.File("/sdcard/flowpilot/v11-module").isFile()
                        ? MnnModel.module(V11_DIR + "vision.mnn", !new java.io.File("/sdcard/flowpilot/v11-cpu").isFile(), new String[]{"img", "big_img"}, "outputs")
                        : new MnnModel(V11_DIR + "vision.mnn", !new java.io.File("/sdcard/flowpilot/v11-cpu").isFile(), "outputs");
                policy = new MnnModel(V11_DIR + "policy.mnn", false, "outputs");
                int cvRequested = OpenCvThreadConfig.read(new java.io.File("/sdcard/flowpilot/opencv-hilos-prueba"));
                if (cvRequested > 0) org.opencv.core.Core.setNumThreads(cvRequested);
                leanNarrow = new V11Prepare(FULL_FRAME_SIZE[0], FULL_FRAME_SIZE[1], "main");
                System.out.println("PREX_OPENCV threads=" + org.opencv.core.Core.getNumThreads()
                        + " available_cpus=" + org.opencv.core.Core.getNumberOfCPUs()
                        + " requested_threads=" + cvRequested);
                for (int i = 0; i < 3; i++) c4Free.offer(new java.nio.FloatBuffer[]{directFloats(IMG), directFloats(IMG)});
                leanWide = leanWideSynthetic = new V11Prepare(FULL_FRAME_SIZE[0], FULL_FRAME_SIZE[1], "wide");
                imagePrepareWide = new ImagePrepareCPU(FULL_FRAME_SIZE[0], FULL_FRAME_SIZE[1], rgb, msgFrameBuffer.getYWidth(), msgFrameBuffer.getYHeight(),
                        msgFrameBuffer.getYPixelStride(), msgFrameBuffer.getUvWidth(), msgFrameBuffer.getUvHeight(), msgFrameBuffer.getUvPixelStride(),
                        msgFrameBuffer.getUOffset(), msgFrameBuffer.getVOffset(), msgFrameBuffer.getStride());
                System.out.println("PREXPILOT modelo nuevo " + ai.flow.common.ModeloElegido.nombre() + ": activo (sustituye a F2)");
            } catch (Throwable e) {
                v11 = null;
                System.out.println("PREXPILOT modelo nuevo " + ai.flow.common.ModeloElegido.nombre() + ": no disponible: " + e);
            }
        }
        final ImagePrepare prepWide = imagePrepareWide;
        Thread prep = new Thread(() -> {
            PreparationTiming detail = new PreparationTiming();
            System.out.println("PREXPILOT cadencia: solicitado=" + REQUESTED_VISION_FPS + " fps; se aplica el limite mas restrictivo con la proteccion termica");
            System.out.println("PREX_CAPTURE_PACER enabled=" + ADAPTIVE_CAPTURE + " max_sleep_ms=20");
            System.out.println("PREX_CALIBRATION_GROUP enabled=" + GROUP_CALIBRATION + " threshold_deg=0.1");
            System.out.println("PREX_TEMPORAL_SUPPORT enabled="+TEMPORAL_SUPPORT+" target_ms=200 tolerance_ms=25 single_camera_only=true");
            long stage;
            while (!exit) {
                if (stopped) {
                    try { Thread.sleep(500); } catch (InterruptedException e) { return; }
                    continue;
                }
                if (ADAPTIVE_CAPTURE && v11 != null && mainLease == null && !isThermalPaused()) {
                    long delay = capturePacer.delayNs(System.nanoTime());
                    if (delay > 0) try { Thread.sleep(delay / 1_000_000L, (int)(delay % 1_000_000L)); }
                    catch (InterruptedException e) { Thread.currentThread().interrupt(); return; }
                    if (stopped || exit || isThermalPaused()) continue;
                }
                // Reserve capacity before choosing pixels: never hold a camera lease while this pool blocks.
                long reserveStartNs=System.nanoTime();
                INDArray input;
                try { input=free.take(); } catch (InterruptedException e) { Thread.currentThread().interrupt(); return; }
                long reserveEndNs=System.nanoTime();
                Prepared item=null;
                java.util.concurrent.Future<float[]> wideFrame=null;
                java.nio.FloatBuffer[] packingBuffers=null;
                boolean handedOff=false;
                try {
                if (stopped || exit) continue;
                long p0 = System.nanoTime();
                updateCameraState();
                long observedAtNs = mainLease != null ? mainLeaseAcquiredNs : System.nanoTime();
                updateWideCamera();
                if (imgBuffer == null) continue;   // camera frame rewritten before we could lease it: skip
                if (thermalSkip()) { thermalSkipped++; continue; }
                long p1 = System.nanoTime();
                detail.begin(reserveStartNs);
                detail.add(PreparationTiming.INPUT_POOL,reserveEndNs-reserveStartNs);
                detail.add(PreparationTiming.CAMERA, p1-p0);
                stage=p1;
                if (sh.updated("liveCalibration")) {
                    liveCalib = sh.recv("liveCalibration").getLiveCalibration();
                    calPct = liveCalib.getCalPerc(); calStatus = liveCalib.getCalStatus();
                    if (!jcal.hasEstimate()) {
                        PrimitiveList.Float.Reader rpy = liveCalib.getRpyCalib();
                        for (int i = 0; i < 3; i++)
                            augmentRot.putScalar(i, rpy.get(i));
                        wrap[0] = Preprocess.getWrapMatrix(augmentRot, fcam_intrinsics, fcam_intrinsics, false, false);
                        wrapWide[0] = Preprocess.getWrapMatrix(augmentRot, fcam_intrinsics, fcam_intrinsics, false, true);
                        if (wideIntrinsics != null) wrapWideReal[0] = Preprocess.getWrapMatrix(augmentRot, fcam_intrinsics, wideIntrinsics, true, true);
                    }
                }
                JavaCalibrator.Estimate calibration = jcal.estimate();
                if (calibration.blocks > 0 && (calibration.version != jcalApplied
                        || (GROUP_CALIBRATION && calibration.status != appliedCalibrationStatus))
                        && (!GROUP_CALIBRATION || calibrationNeedsApplication(appliedCalibrationRpy,
                                calibration.copyRpy(), appliedCalibrationStatus, calibration.status))) {
                    double[] r = calibration.copyRpy();
                    // Build every candidate before publishing any part of the applied geometry.
                    // If construction throws, the previous warps and calibration revision stay intact.
                    INDArray candidateRotation = augmentRot.dup();
                    for (int i = 0; i < 3; i++) candidateRotation.putScalar(i, r[i]);
                    INDArray candidateMain = Preprocess.getWrapMatrix(candidateRotation, fcam_intrinsics, fcam_intrinsics, false, false);
                    INDArray candidateWide = Preprocess.getWrapMatrix(candidateRotation, fcam_intrinsics, fcam_intrinsics, false, true);
                    INDArray candidateReal = wideIntrinsics == null ? null : Preprocess.getWrapMatrix(candidateRotation, fcam_intrinsics, wideIntrinsics, true, true);
                    augmentRot.assign(candidateRotation);
                    wrap[0] = candidateMain;
                    wrapWide[0] = candidateWide;
                    if (candidateReal != null) wrapWideReal[0] = candidateReal;
                    appliedCalibrationRpy = r.clone();
                    appliedCalibrationStatus = calibration.status;
                    jcalApplied = calibration.version;
                    if (GROUP_CALIBRATION) appliedCalibrationEpoch = Math.addExact(appliedCalibrationEpoch, 1);
                    System.out.println(String.format(java.util.Locale.ROOT, "PREXPILOT calibracion Java: %d %% estado %d, cabeceo %.2f°, giro %.2f°",
                            JavaCalibrator.shownPct, JavaCalibrator.shownStatus, Math.toDegrees(r[1]), Math.toDegrees(r[2])));
                }
                // The prepared tensor holds the previous and the current frame; hand over a copy so the next
                // warp can start while the network still reads this one.
                detail.add(PreparationTiming.CALIBRATION, System.nanoTime()-stage);
                // 0.11.1: both fields of view through the lean preparer, the wide one on another core.
                float[] narrowFrame = null;
                boolean strictTemporalItem=false;
                long itemEpoch = 0, previousCaptureNs = -1; String itemTrace="null";
                if (v11 != null) {
                    final ByteBuffer frame = imgBuffer;
                    final INDArray wideT = wrapWide[0];
                    boolean useWideNow = wideReal && wideSource != null;
                    if (pendingWideLease != null) { pendingWideLease.close(); pendingWideLease = null; }
                    if (useWideNow) {
                        pendingWideLease = wideSource.lease(lastWideAddr, wideSeq);   // the latest ultra-wide, owned until the item is done
                        if (pendingWideLease == null) useWideNow = false;
                    }
                    final boolean useWide = useWideNow;
                    long sof = curSofNs;
                    frameT = sof > 0 ? sof : System.nanoTime();
                    wideFrameT = useWide ? wideTsNs : frameT;
                    if (useWide != lastUsedReal) {
                        // Different optics: never pair a frame of one with a frame of the other (review).
                        v11Wide.clear();
                        lastUsedReal = useWide;
                        System.out.println("PREXPILOT 0.11.1: vista amplia " + (useWide ? "gran angular real" : "recortada de la principal"));
                    }
                    PreparationEpoch.Decision epoch = preparationEpoch.accept(GROUP_CALIBRATION ? appliedCalibrationEpoch : jcalApplied, wideGeomGen,
                            msgFrameBuffer.getYWidth(), msgFrameBuffer.getYHeight(), msgFrameBuffer.getStride(),
                            useWide, curSofNs > 0, frameT);
                    itemEpoch = epoch.generation; previousCaptureNs=epoch.previousNs;
                    itemTrace=preparationAudit.record(epoch.reasons,epoch.generation,frameT,epoch.previousNs,curFrameId,jcalApplied,epoch.reset&&appliedCalibrationRpy!=null?appliedCalibrationRpy.clone():null);
                    if (epoch.reset) { v11Narrow.clear(); v11Wide.clear(); wideExec.execute(wideCache::clear); }
                    final ByteBuffer wideSrc = useWide ? pendingWideLease.pixels() : frame;
                    final INDArray wideM = useWide ? wrapWideReal[0] : wideT;
                    final V11Prepare wideP = useWide ? leanWideReal : leanWideSynthetic;
                    leanWide = wideP;
                    if (TEMPORAL_SUPPORT) {
                        // No silent fallback to a different protocol or time base.
                        // The existing freshness gate will expire the previous plan
                        // if there is no admissible new image pair.
                        if (useWide) { supportUnsupported++; reportTemporalWait("unsupported_real_wide"); continue; }
                        if (!prepareTemporalSupport(frameT,itemEpoch,wrap[0],wideM)) continue;
                        strictTemporalItem=true;
                    }
                    if (useWide) {
                        // 0.65: the ultra-wide comes at 5 Hz; reuse its preparation for the identical image and matrix.
                        final Object wRing = wideSource; final long wAddr = lastWideAddr;
                        final int wId = pendingWideLease.frameId; final long wCap = pendingWideLease.captureNs;
                        final float[] wM = new float[9];
                        for (int i = 0; i < 9; i++) wM[i] = (float) wideM.getDouble(i / 3, i % 3);
                        wideFrame = wideExec.submit(() -> wideCache.prepare(wideP, wRing, wAddr, wId, wCap, wM,
                                () -> wideP.prepare(wideSrc, wideM), n -> wideP.obtain(), wideP::recycle));
                    } else {
                        wideFrame = wideExec.submit(() -> wideP.prepare(wideSrc, wideM));
                    }
                    stage=System.nanoTime();
                    narrowFrame = leanNarrow.prepare(frame, wrap[0]);
                    detail.add(PreparationTiming.NARROW, System.nanoTime()-stage);
                    ReviewImageRequest imageRequest = reviewDir == null ? null : reviewImageRequest.getAndSet(null);
                    if (imageRequest != null) {   // next prepared image, explicitly identified below
                        String reviewFrameName = imageRequest.name;
                        stage=System.nanoTime();
                        leanNarrow.saveLuma(new java.io.File(reviewDir, reviewFrameName).getPath());
                        try (java.io.FileWriter imageIndex = new java.io.FileWriter(new java.io.File(reviewDir, "imagenes.jsonl"), true)) {
                            imageIndex.write("{\"image\":\"" + reviewFrameName + "\",\"logged_frame\":" + imageRequest.loggedFrame
                                    + ",\"prepared_frame\":" + curFrameId + ",\"capture_ns\":" + frameT
                                    + ",\"epoch\":" + itemEpoch + ",\"wide_real\":" + lastUsedReal
                                    + ",\"wide_capture_ns\":" + (lastUsedReal ? Long.toString(pendingWideLease.captureNs) : "null")
                                    + ",\"wide_frame\":" + (lastUsedReal ? Integer.toString(pendingWideLease.frameId) : "null") + "}\n");
                        } catch (java.io.IOException imageIndexError) {
                            System.err.println("PREXPILOT review image index: " + imageIndexError.getClass().getSimpleName());
                        }
                        detail.add(PreparationTiming.JPEG, System.nanoTime()-stage);
                        if (lastUsedReal) wideJpegPending = new java.io.File(reviewDir, reviewFrameName.replace(".jpg", "_w.jpg")).getPath();
                    }
                    if (++leanCheck == 30) {   // one-off: lean packing must equal the original ImagePrepareCPU path
                        stage=System.nanoTime();
                        float[] ref = currentFrame(imagePrepare.prepare(frame, wrap[0]));
                        float d = 0; for (int i = 0; i < ref.length; i++) d = Math.max(d, Math.abs(ref[i] - narrowFrame[i]));
                        String msg = "PREXPILOT 0.11.1: preparación nueva vs original, diferencia máxima " + d;
                        System.out.println(msg);
                        try (java.io.FileWriter fw = new java.io.FileWriter("/sdcard/Download/prexpilot/v11-check.txt", true)) { fw.write(new java.util.Date() + " " + msg + "\n"); }
                        catch (Exception ignored) {}
                        detail.add(PreparationTiming.REFERENCE, System.nanoTime()-stage);
                    }
                } else {
                    stage=System.nanoTime();
                    input.assign(imagePrepare.prepare(imgBuffer, wrap[0]));
                    detail.add(PreparationTiming.NARROW, System.nanoTime()-stage);
                }
                long p2 = System.nanoTime();
                prepStat[0] += p1 - p0; prepStat[1] += p2 - p1;
                item = new Prepared(input, curFrameId, frameT, itemEpoch, itemTrace, previousCaptureNs, frameData.getFrameId());
                item.leaseAcquiredNs = mainLease != null ? mainLeaseAcquiredNs : 0;
                item.observedAtNs = observedAtNs;
                if(POLICY_UI_TEST){item.uiRoll=augmentRot.getFloat(0);item.uiPitch=augmentRot.getFloat(1);item.uiYaw=augmentRot.getFloat(2);}
                item.wideSkewNs = lastUsedReal ? wideFrameT - frameT : 0;
                item.mainLease = mainLease; mainLease = null;    // ownership moves to the item
                item.wideLease = pendingWideLease; pendingWideLease = null;
                item.wideW = wideW; item.wideH = wideH;
                item.wideReal = v11 != null && lastUsedReal;
                if (wideFrame != null) {
                    java.nio.FloatBuffer[] bufs;
                    stage=System.nanoTime();
                    try { bufs = c4Free.take(); packingBuffers=bufs; }
                    catch (InterruptedException e) { Thread.currentThread().interrupt(); return; }
                    detail.add(PreparationTiming.C4_POOL, System.nanoTime()-stage);
                    try {
                        float[][] nchw = (NCHW || DUMP) ? new float[][]{new float[12 * 128 * 256], new float[12 * 128 * 256]} : null;
                        stage=System.nanoTime();
                        TemporalPairHistory.Frame temporalOld=strictTemporalItem?supportHistory.previous(frameT):null;
                        if (strictTemporalItem) {
                            if (temporalOld==null) throw new IllegalStateException("lost temporal support");
                            packC4(temporalOld.narrow,narrowFrame,bufs[0],nchw==null?null:nchw[0]);
                            item.narrowPairNs=temporalOld.captureNs;
                        } else item.narrowPairNs=pairC4(v11Narrow, narrowFrame, frameT, bufs[0], nchw == null ? null : nchw[0], leanNarrow);
                        detail.add(PreparationTiming.HISTORY_PACK, System.nanoTime()-stage);
                        stage=System.nanoTime();
                        float[] wideOut = wideFrame.get();
                        detail.add(PreparationTiming.WIDE_WAIT, System.nanoTime()-stage);
                        if (wideJpegPending != null) { stage=System.nanoTime(); leanWide.saveLuma(wideJpegPending); detail.add(PreparationTiming.JPEG, System.nanoTime()-stage); wideJpegPending = null; }   // after prepare finished
                        widePrepForStats = leanWide;
                        stage=System.nanoTime();
                        if (strictTemporalItem) {
                            packC4(temporalOld.wide,wideOut,bufs[1],nchw==null?null:nchw[1]);
                            item.widePairNs=temporalOld.captureNs;
                            supportHistory.put(new TemporalPairHistory.Frame(frameT,narrowFrame,wideOut,false),frameT);
                            item.temporalSupport=true;
                        } else item.widePairNs=pairC4(v11Wide, wideOut, wideFrameT, bufs[1], nchw == null ? null : nchw[1], leanWide);
                        detail.add(PreparationTiming.HISTORY_PACK, System.nanoTime()-stage);
                        if (caja != null) caja.frame(narrowFrame, wideOut, frameT, wideFrameT, curFrameId, itemEpoch, item.wideReal,
                                observedAtNs, appliedCalibrationRpy, (float) ai.flow.common.PhoneSpeed.mps(),
                                item.narrowPairNs,item.widePairNs,item.temporalSupport);
                        item.v11Nchw = nchw;
                        item.v11In = bufs;
                    } catch (Exception e) {
                        PreparationCleanup.awaitReader(wideFrame);
                        c4Free.offer(bufs); packingBuffers=null;
                        System.err.println("PREXPILOT preparation abandoned: "+e.getClass().getSimpleName());
                        if(e instanceof InterruptedException) { Thread.currentThread().interrupt(); return; }
                        continue;
                    }
                }
                item.preparedAtNs = System.nanoTime();
                Prepared stale = ready.poll();   // the network fell behind: drop the older frame
                if (stale != null) { closeLeases(stale); free.offer(stale.input); if (stale.v11In != null) c4Free.offer(stale.v11In); prepDropped++; }
                item.queuedAtNs = System.nanoTime();
                if (caja != null) caja.pipeline(PipelineTrace.PREPARED,item.tNs,item.contextEpoch,item.observedAtNs,
                        item.preparedAtNs,item.queuedAtNs,0,item.preparedAtNs,0,item.frameId);
                if (!ready.offer(item)) throw new IllegalStateException("preparation queue ownership");
                handedOff=true;
                String preparationReport=detail.finish(System.nanoTime());
                if(preparationReport!=null) System.out.println("PREXPILOT prep_detalle " + preparationReport);
                } finally {
                    if (!handedOff) {
                        // The wide worker can still be reading leased pixels. Join before allowing camera reuse.
                        PreparationCleanup.awaitReader(wideFrame);
                        closeLeases(item);
                        if (mainLease!=null) { mainLease.close(); mainLease=null; }
                        if (pendingWideLease!=null) { pendingWideLease.close(); pendingWideLease=null; }
                        if (packingBuffers!=null && !c4Free.offer(packingBuffers))
                            throw new IllegalStateException("C4 pool ownership");
                        if (!free.offer(input)) throw new IllegalStateException("input pool ownership");
                    }
                }
            }
        }, "modeld-prep");
        prep.setPriority(Thread.MAX_PRIORITY);
        prep.start();
        // Stall watchdog: if no model output for 5 s, print where every modeld/camera thread is (the app is not
        // debuggable).
        Thread watchdog = new Thread(() -> {
            long reported = 0;
            while (!exit) {
                try { Thread.sleep(1000); } catch (InterruptedException e) { return; }
                long idle = System.nanoTime() - lastOutputNs;
                if (stopped || lastOutputNs == 0 || idle < 5_000_000_000L) continue;
                if (lastOutputNs == reported) {   // still stalled: only the rings, every 5 s
                    if ((idle / 1_000_000_000L) % 5 == 0) {
                        ai.flow.common.FrameRing m = ai.flow.common.FrameRing.current(), w = ai.flow.common.FrameRing.named("wide");
                        System.out.println("PREXPILOT atasco sigue " + idle / 1_000_000 + " ms; principal " + (m == null ? "null" : m.describe()) + " | amplio " + (w == null ? "null" : w.describe()));
                    }
                    continue;
                }
                reported = lastOutputNs;
                StringBuilder sb = new StringBuilder("PREXPILOT atasco: sin salida del modelo hace " + idle / 1_000_000 + " ms; ready=" + ready.size()
                        + " free=" + free.size() + " c4Free=" + c4Free.size() + " policyPending=" + policyPending
                        + "\n  anillo principal: " + (ai.flow.common.FrameRing.current() == null ? "null" : ai.flow.common.FrameRing.current().describe())
                        + "\n  anillo amplio: " + (ai.flow.common.FrameRing.named("wide") == null ? "null" : ai.flow.common.FrameRing.named("wide").describe())
                        + "\n  prep: mainLease=" + (mainLease != null) + " pendingWideLease=" + (pendingWideLease != null));
                for (java.util.Map.Entry<Thread, StackTraceElement[]> e : Thread.getAllStackTraces().entrySet()) {
                    String n = e.getKey().getName();
                    if (!(n.startsWith("modeld") || n.toLowerCase().contains("camera") || n.startsWith("prex"))) continue;
                    sb.append("\n  [").append(n).append(" ").append(e.getKey().getState()).append("]");
                    StackTraceElement[] st = e.getValue();
                    for (int i = 0; i < Math.min(12, st.length); i++) sb.append("\n    at ").append(st[i]);
                }
                for (String line : sb.toString().split("\n")) System.out.println(line);
            }
        }, "prex-watchdog");
        watchdog.setDaemon(true);
        watchdog.start();
        if (caja != null) {
            Thread writer = new Thread(() -> {
                java.io.File manual = new java.io.File("/sdcard/flowpilot/caja-negra-ahora");
                System.out.println("PREXPILOT caja negra activa: 260 fotogramas en RAM, volcado al perder el plan");
                while (!exit) {
                    try {
                        Thread.sleep(1000);
                        if (stopped) continue;
                        caja.tick(manual);
                        if (caja.lastWritten != null) { System.out.println("PREXPILOT caja negra escrita: " + caja.lastWritten); caja.lastWritten = null; }
                    } catch (InterruptedException e) { return; }
                    catch (Exception e) { System.out.println("PREXPILOT caja negra error: " + e); }
                }
            }, "prex-caja-negra");
            writer.setDaemon(true);
            writer.setPriority(Thread.MIN_PRIORITY);
            writer.start();
        }

        Prepared current = null;
        while (!exit) {
            long t0 = System.nanoTime();
            Prepared next;
            try { next = ready.take(); } catch (InterruptedException e) { break; }
            long dequeuedNs=System.nanoTime();
            outputPublicationToken=publishedPlans.token();
            usedWideSkewNs=next.wideSkewNs; usedWideReal=next.wideReal;
            usedPreparationTrace=next.resetTrace; usedCaptureNs=next.tNs; usedPreviousCaptureNs=next.previousCaptureNs; usedStateFrameId=next.stateFrameId;
            long t1 = System.nanoTime();
            start = System.currentTimeMillis();

            inputMap.put("input_imgs", next.input);
            if (v11 != null) {
                if(policyDisplay!=null)policyDisplayWorkToken=policyDisplay.token();
                long v0 = System.nanoTime();
                // Diagnosis (/sdcard/flowpilot/v11-dump): input/output fingerprints and one dumped frame, to compare
                // with the PC's ONNX. Off by default.
                double inSum = 0;
                if (DUMP && next.v11In != null) { java.nio.FloatBuffer fb = next.v11In[0]; for (int q = 0; q < fb.limit(); q += 997) inSum += fb.get(q) * (q % 7 + 1); }
                long inferenceStartNs=System.nanoTime();
                int inputRejected=PlanEpochGate.rejectLocalInput(next.observedAtNs,inferenceStartNs,PLAN_MAX_AGE_NS);
                if (inputRejected!=0) {
                    if (caja!=null) {
                        caja.pipeline(PipelineTrace.VISION_DROP,next.tNs,next.contextEpoch,next.observedAtNs,
                                next.preparedAtNs,next.queuedAtNs,dequeuedNs,inferenceStartNs,inputRejected,next.frameId);
                        // Discarding before selection must not hide the incident from the event recorder.
                        caja.request("vision_descartada_"+inputRejected,false);
                    }
                    // Preparation joined its wide reader before queuing. Vision has not touched these buffers.
                    closeLeases(next);
                    boolean c4Returned=next.v11In==null || c4Free.offer(next.v11In);
                    boolean inputReturned=free.offer(next.input);
                    if(!c4Returned || !inputReturned)throw new IllegalStateException("vision discard ownership");
                    // Do not feed old pixels to history/calibration or advance CaptureClock. A subsequent
                    // fresh capture still performs its normal gap/geometry reset. Cached plans keep expiring.
                    continue;
                }
                if (caja != null) caja.pipeline(PipelineTrace.VISION_START,next.tNs,next.contextEpoch,next.observedAtNs,
                        next.preparedAtNs,next.queuedAtNs,dequeuedNs,inferenceStartNs,0,next.frameId);
                PublishedVisionSnapshot.Token visionTicket = shadowVision == null ? null
                        : shadowVision.begin(next.frameId, next.tNs, next.observedAtNs, next.wideReal,
                        planGeneration, next.contextEpoch);
                boolean ok = (NCHW && next.v11Nchw != null) ? (MODULE ? v11.runModule(next.v11Nchw, v11Out) : v11.run(new String[]{"img", "big_img"}, next.v11Nchw, v11Out))
                        : next.v11In != null && v11.runVisionC4(next.v11In[0], next.v11In[1], v11Out);
                long inferenceEndNs=System.nanoTime();
                if (caja != null) caja.pipeline(PipelineTrace.VISION_END,next.tNs,next.contextEpoch,next.observedAtNs,
                        next.preparedAtNs,next.queuedAtNs,dequeuedNs,inferenceEndNs,0,next.frameId);
                double outSum = 0; if (DUMP) for (int q = V_LANES; q < V_HIDDEN; q += 3) outSum += v11Out[q];
                if (ok && next.v11Nchw != null && diagN == 200) {
                    try (java.io.DataOutputStream d = new java.io.DataOutputStream(new java.io.BufferedOutputStream(new java.io.FileOutputStream("/sdcard/Download/prexpilot/v11-dump.bin")))) {
                        for (float[] a : next.v11Nchw) for (float x : a) d.writeFloat(x);
                        for (float x : v11Out) d.writeFloat(x);
                    } catch (Exception e) { System.out.println("PREXDIAG dump: " + e); }
                    System.out.println("PREXDIAG dump escrito");
                }
                if (DUMP && diagN < 400) { diagN++; System.out.println(String.format(java.util.Locale.ROOT, "PREXDIAG f=%d ok=%b in=%.4f out=%.6f", next.frameId, ok, inSum, outSum)); }
                if (ok && rafagas != null) rafagas.entrada(System.nanoTime(), (int) next.frameId, next.tNs, ai.flow.common.CarSpeed.mps(),
                        next.v11In, next.v11Nchw, v11Out);   // antes de devolver los búferes de entrada
                if (next.v11In != null) c4Free.offer(next.v11In);
                boolean same = ok;
                if (ok) for (int i = 0; i < lastVision.length && same; i++) same = v11Out[V_LANES + i] == lastVision[i];
                if (ok && !same) System.arraycopy(v11Out, V_LANES, lastVision, 0, lastVision.length);
                visionFrozen = !ok || same;
                if (visionFrozen) {
                    visionFrozenTotal++;
                    // A black image (camera covered, phone on the desk) also repeats: rebuild only while moving,
                    // and at most every 30 s.
                    float vNow = ai.flow.common.CarSpeed.mps();
                    if (++visionBad >= 20 && vNow > 2f && System.nanoTime() - lastRebuildNs > 30_000_000_000L) {
                        lastRebuildNs = System.nanoTime();
                        visionRebuilds++;
                        System.out.println("PREXPILOT 0.11.1: visión congelada " + visionBad + " fotogramas (" + (ok ? "salida repetida" : "fallo GPU")
                                + "), recreo la sesión; recreaciones " + visionRebuilds + ", congelados en total " + visionFrozenTotal);
                        // 1.36: build the new session first; release the old one only if that worked (it was released first).
                        try { MnnModel fresh = new java.io.File("/sdcard/flowpilot/v11-module").isFile()
                                ? MnnModel.module(V11_DIR + "vision.mnn", !new java.io.File("/sdcard/flowpilot/v11-cpu").isFile(), new String[]{"img", "big_img"}, "outputs")
                                : new MnnModel(V11_DIR + "vision.mnn", !new java.io.File("/sdcard/flowpilot/v11-cpu").isFile(), "outputs");
                              MnnModel old = v11; v11 = fresh; old.release(); }
                        catch (Throwable e) { System.out.println("PREXPILOT 0.11.1: no se pudo recrear la visión: " + e); }
                        visionBad = 0;
                    }
                    if (!ok) { closeLeases(next); free.offer(next.input); continue; }
                    if (++reviewTick % 10 == 0) saveReview(next.frameId);   // logged as frozen, nothing else fed
                    closeLeases(next);
                    free.offer(next.input);
                    continue;
                }
                visionBad = 0;
                long v1 = System.nanoTime();
                // Policy schedule: 200 ms phase on capture time, one request at most per image, reset of the temporal
                // context on a new epoch (calibration, optics, ultra-wide geometry), a backwards clock or a gap > 500
                // ms.
                CaptureClock.Decision policyDue = policyClock.accept(Math.max(0, next.tNs),
                        next.contextEpoch);
                usedContextEpoch = next.contextEpoch;
                if (policyDue.reset) {
                    featQ.clear();
                    activePlan = null; modelPlanValid = false;
                    planGeneration = planGate.reset();
                    outputPublicationToken=publishedPlans.resetContext();
                    if(policySnapshots!=null)policySnapshots.resetContext();
                    if(policyDisplay!=null)policyDisplayWorkToken=policyDisplay.resetContext();
                    synchronized (policyLock) { policyPending = false; pendingPlanRequest = null; pendingPolicySnapshotContext = null; }
                }
                if (shadowVision != null) {
                    shadowVision.qualifiedContext(planGeneration, next.contextEpoch, policyDue.reset);
                    // A reset found after inference invalidates the pre-inference ticket.
                    if (!policyDue.reset) shadowVision.record(visionTicket, v11Out, inferenceStartNs, inferenceEndNs);
                }
                usedPolicyTrace=policyAudit.record(policyDue.reasons,planGeneration,next.tNs,policyDue.previousNs,next.frameId,-1,null);
                if (caja != null) caja.vision(next.tNs, next.contextEpoch, v11Out);
                pushFeatures(v11Out, next.tNs);
                if (ai.flow.common.nap.NapLoop.ENABLED) {   // intermitente → modelo (DesireHelper de NAP): pulso del deseo vigente
                    napDesire.push(napDesire.desire, next.tNs);
                    napDesire.fill(desireBuf, next.tNs);
                }
                // 0.11.1 pose, as openpilot's cameraOdometry: trans m/s, rot rad/s, stds = exp(raw log-std).
                for (int i = 0; i < 3; i++) {
                    poseTrans[i] = v11Out[V_POSE + i];
                    poseRot[i] = v11Out[V_POSE + 3 + i];
                    poseTransStd[i] = (float) Math.exp(v11Out[V_POSE + 6 + i]);
                }
                float[] wideEuler = null, wideEulerStd = null;
                if (next.wideReal) {   // only meaningful while big_img comes from the real wide camera
                    wideEuler = new float[3]; wideEulerStd = new float[3];
                    for (int i = 0; i < 3; i++) { wideEuler[i] = v11Out[V_WIDE_EULER + i]; wideEulerStd[i] = (float) Math.exp(v11Out[V_WIDE_EULER + 3 + i]); }
                }
                jcal.update(poseTrans, poseRot, poseTransStd, ai.flow.common.CarSpeed.mps(), wideEuler, wideEulerStd);
                // The policy runs in its own thread on the latest context while the GPU takes the next frame;
                // Plans are selected by capture age and generation; an old worker cannot republish after reset.
                // Context requests advance by capture time, independently of the camera frame rate.
                lastFrameTNs = next.tNs;
                if (policyDue.run)
                    synchronized (policyLock) {
                        PlanEpochGate.Request request = planGate.request(planGeneration, next.tNs, next.observedAtNs);
                        if (request != null) {
                            policyRequested++; if(policyPending)policyOverwritten++;
                            policyQueuedNs=System.nanoTime(); policyLeaseNs=next.leaseAcquiredNs;
                            if (ADAPTIVE_CAPTURE) capturePacer.prepared(policyQueuedNs-next.observedAtNs);
                            policyReqTNs = next.tNs; pendingPlanRequest = request;
                            pendingPolicySnapshotContext = policySnapshots==null ? null
                                    : policySnapshots.context(request,next.frameId,next.contextEpoch);
                            pendingPolicyInputs.copyFrom(featBuf,desireBuf,traffic);
                            policyPending = true; policyLock.notifyAll();
                        }
                    }
                if (policyThread == null) startPolicyThread();
                if (rafagas != null) rafagas.politica(featBuf, desireBuf, traffic);
                v11Stat[0] += v1 - v0; v11Stat[1] += policyLastNs; v11StatN++;
                if (v11StatN == 50) {
                    System.out.println(String.format(java.util.Locale.ROOT, "PREXPILOT " + ai.flow.common.ModeloElegido.nombre() + ": vision %.1f ms, politica %.1f ms, separación del par %.0f ms (error máx %.0f ms, sin par válido %d, de ellos amplia %d)",
                            v11Stat[0] / 1e6 / v11StatN, v11Stat[1] / 1e6 / v11StatN, pairGapN > 0 ? pairGapSumNs / 1e6 / pairGapN : 0,
                            pairErrMaxNs / 1e6, pairMisses, pairMissesWide));
                    pairGapSumNs = 0; pairGapN = 0; pairErrMaxNs = 0; pairMisses = 0; pairMissesWide = 0;
                    v11Stat[0] = v11Stat[1] = 0; v11StatN = 0;
                }
                PlanEpochGate.Selection selection = planGate.inspectLive(planGeneration, next.tNs, PLAN_MAX_AGE_NS, System.nanoTime(), PLAN_MAX_AGE_NS);
                planSelection = selection;
                if (caja != null) caja.selection(selection.atNs, next.tNs, selection.selected != null, selection.rejected,
                        selection.selected == null ? -1 : selection.selected.captureNs, selection.localAgeNs);
                PlanEpochGate.Plan selected = selection.selected;
                if (PLAN_CONTINUITY_AUDIT) {
                    String continuity = planContinuityAudit.observe(selection.atNs, selected != null, selection.rejected);
                    if (continuity != null) System.out.println("PREX_PLAN_CONTINUITY " + continuity);
                }
                activePlan = selected;
                modelPlanValid = selected != null;
                synchronized (policyOut) {
                    if (selected != null) { selected.copyInto(policyOut); planTNs = selected.captureNs; }
                    else { java.util.Arrays.fill(policyOut, 0f); planTNs = 0; }
                }
                if (ai.flow.common.nap.NapLoop.ENABLED) napDesireUpdate(selected != null, next.tNs);
                fillF2Outputs(netOutputs);
                if (ai.flow.common.nap.NapLoop.ENABLED) ai.flow.common.nap.NapLoop.lead(v11Out[V_LEAD_PROB], v11Out[V_LEAD], v11Out[V_LEAD + 2]);
                checkAnomaly(next);
                // Camera calibration session (chessboard on a screen): both cameras, full size, every 2 s.
                if (CALIB_CAPTURE && System.currentTimeMillis() - lastCalibShotMs >= 2000) {
                    lastCalibShotMs = System.currentTimeMillis();
                    saveFramesOf(next, String.format(java.util.Locale.ROOT, "%08d", next.frameId),
                            new java.io.File("/sdcard/Download/prexpilot/calibracion-camaras"), null, null);
                }
                if (++reviewTick % 10 == 0) saveReview(next.frameId);
            } else {
                modelRunner.run(inputMap, outputMap);
            }
            if (next.mainLease != null && next.leaseAcquiredNs > 0) {
                long held = System.nanoTime() - next.leaseAcquiredNs;
                leaseStatNs += held; leaseMaxNs = Math.max(leaseMaxNs, held); leaseStatCount++;
                if (next.queuedAtNs > 0) queueStatNs += Math.max(0, t1 - next.queuedAtNs);
                if (leaseStatCount >= 100) {
                    ai.flow.common.FrameRing ring = ai.flow.common.FrameRing.current();
                    System.out.println(String.format(java.util.Locale.ROOT,
                            "PREXPILOT leases: principal media %.1f ms, max %.1f ms, cola media %.1f ms, descartes camara acumulados %d",
                            leaseStatNs / 1e6 / leaseStatCount, leaseMaxNs / 1e6, queueStatNs / 1e6 / leaseStatCount,
                            ring == null ? -1 : ring.droppedFrames()));
                    leaseStatNs=leaseMaxNs=queueStatNs=0; leaseStatCount=0;
                }
            }
            closeLeases(next);   // the model and the event photos are done with its camera frames
            lastOutputNs = System.nanoTime();
            if (current != null) free.offer(current.input);
            current = next;
            long t3 = System.nanoTime();

            outs = parser.parser(netOutputs);

            for (int i=0; i<outs.state[0].length; i++)
                stateNDArr.put(0, i, outs.state[0][i]);

            // publish outputs
            timestamp = System.currentTimeMillis();
            publishFrameId = current.frameId;
            policyDisplayContext=current.contextEpoch;policyDisplayObservedNs=current.observedAtNs;
            policyDisplayRoll=current.uiRoll;policyDisplayPitch=current.uiPitch;policyDisplayYaw=current.uiYaw;
            publishContinuous = publishContinuous(lastPublishedCaptureNs, current.tNs);
            lastPublishedCaptureNs = current.tNs;
            long t4 = System.nanoTime();
            serializeAndPublish();
            long t5 = System.nanoTime();
            // Diagnostics count completed publications, including an explicitly invalid plan.
            // This is processing time (without queue wait), not GPU-only inference latency.
            ai.flow.common.DebugSignals.modelFrame((t5 - t1) / 1e6);
            stat[0] += t1 - t0; stat[2] += t3 - t1; stat[3] += t4 - t3; stat[4] += t5 - t4; statN++;
            if (t5 - statStart >= 5_000_000_000L) {
                System.out.println(String.format("PREXPILOT modelo: %.1f fps | espera %.1f ms, red %.1f, interpretar %.1f, enviar %.1f | preparación: imagen %.1f, enderezado %.1f, descartadas %d | límite térmico %.0f fps, saltadas %d | %s",
                        statN * 1e9 / (t5 - statStart), stat[0] / 1e6 / statN, stat[2] / 1e6 / statN, stat[3] / 1e6 / statN,
                        stat[4] / 1e6 / statN, prepStat[0] / 1e6 / statN, prepStat[1] / 1e6 / statN, prepDropped, thermalFpsCap, thermalSkipped, wideCache.report()));
                    System.out.println("PREXPILOT C4 packing: " + NativeC4Packing.report());
                    if(leanNarrow!=null&&leanWide!=null)System.out.println("PREXPILOT warp mapas: main "+leanNarrow.warpReport()+"; wide "+leanWide.warpReport());
                    if(TEMPORAL_SUPPORT)System.out.println("PREX_TEMPORAL_SUPPORT recovered="+supportRecovered+" reused="+supportReused
                            +" missing="+supportMissing+" unsupported="+supportUnsupported+" extra_prep_total_ms="+supportPrepNs/1_000_000L);
                lastFps = (float) (statN * 1e9 / (t5 - statStart));
                statStart = t5; statN = 0; java.util.Arrays.fill(stat, 0); java.util.Arrays.fill(prepStat, 0); prepDropped = 0; thermalSkipped = 0;
            }

            end = System.currentTimeMillis();
            // compute runtime stats.
            // skip 1st 10 reading to let it warm up.
            if (iterationNum > 10) {
                timePerIt += end - start;
                totalFrameDrops += (publishFrameId - lastFrameID) - 1;
            } else {
                firstFrameID = lastFrameID;
            }

            frameDrops = publishFrameId - lastFrameID - 1;
            lastFrameID = publishFrameId;
            iterationNum++;
        }
        prep.interrupt();
        wrapMatrix = wrap[0];

        // dispose
        wrapMatrix.close();

        for (String inputName : inputMap.keySet()) {
            inputMap.get(inputName).close();
        }
        modelRunner.dispose();
        imagePrepare.dispose();
        ph.releaseAll();
    }

    public void init() {
        if (thread == null) {
            thread = new Thread(this, threadName);
            thread.setDaemon(false);
            thread.start();
        }
    }

    static boolean publishContinuous(long previousCaptureNs, long captureNs) {
        return previousCaptureNs < 0 || (captureNs > previousCaptureNs && captureNs - previousCaptureNs <= PUBLISH_MAX_GAP_NS);
    }

    public void serializeAndPublish(){
        msgModelDataV2.fill(outs, timestamp, publishFrameId, -1, getFrameDropPercent(), getIterationRate(), -1);
        msgCameraOdometery.fill(outs, timestamp, publishFrameId);

        PlanEpochGate.Plan publishedPlan = activePlan;
        boolean valid = publishContinuous && (v11 == null || (!stopped && !exit
                && modelPlanValid && publishedPlan != null
                && publishedPlan.isLocallyFresh(System.nanoTime(), PLAN_MAX_AGE_NS)));
        java.nio.ByteBuffer packet = msgModelDataV2.serialize(valid);
        if (v11 != null) publishedPlans.record(outputPublicationToken, publishFrameId,
                msgModelDataV2.event.getLogMonoTime(), publishedPlan, valid,
                System.nanoTime(), PLAN_MAX_AGE_NS);
        if(policyDisplay!=null && v11!=null)policyDisplay.record(policyDisplayWorkToken,
                publishFrameId,msgModelDataV2.event.getLogMonoTime(),policyDisplayContext,
                policyDisplayObservedNs,publishContinuous,System.nanoTime(),PLAN_MAX_AGE_NS,
                policyDisplayRoll,policyDisplayPitch,policyDisplayYaw);
        ph.publishBuffer("modelV2", packet);
        ph.publishBuffer("cameraOdometry", msgCameraOdometery.serialize(publishContinuous));
    };

    public long getIterationRate() {
        return timePerIt/iterationNum;
    }

    public float getFrameDropPercent() {
        return (float)100* totalFrameDrops /(lastFrameID-firstFrameID);
    }

    /** UI validity only; downstream control must additionally enforce full camera-to-actuator deadlines. */
    public boolean hasCurrentPlan() {
        PlanEpochGate.Plan plan = activePlan;
        return v11 == null || (modelPlanValid && plan != null && plan.isLocallyFresh(System.nanoTime(), PLAN_MAX_AGE_NS) && lastOutputNs != 0
                && System.nanoTime() - lastOutputNs <= PLAN_MAX_AGE_NS);
    }

    /** UI binds the received path to its exact packet; newer output cannot revive it. */
    public PublishedPlanLedger.Ticket bindPublishedPlan(int frameId, long publicationNs, boolean valid) {
        return publishedPlans.bind(frameId, publicationNs, valid, System.nanoTime(), PLAN_MAX_AGE_NS);
    }

    public boolean hasPublishedPlan(PublishedPlanLedger.Ticket ticket) {
        return v11 == null || (!stopped && !exit && publishedPlans.usable(ticket, System.nanoTime(), PLAN_MAX_AGE_NS));
    }

    public boolean isRunning() {
        return !stopped;
    }

    /** Optional local API only. No modelV2 retagging, transport or physical use. */
    public PublishedPolicySnapshot.Ticket latestPolicySnapshot(){
        return policySnapshots==null||stopped||exit ? null
                : policySnapshots.latest(System.nanoTime(),PLAN_MAX_AGE_NS);
    }
    public String policySnapshotJson(PublishedPolicySnapshot.Ticket ticket){
        return policySnapshots==null||stopped||exit ? null
                : policySnapshots.json(ticket,System::nanoTime,PLAN_MAX_AGE_NS);
    }

    /** Optional UI-only path. Does not alter modelV2, odometry or control readiness. */
    public boolean auditsPolicyUi(){return POLICY_DISPLAY_AUDIT && v11!=null;}
    public boolean usesImmediatePolicyUi(){return POLICY_UI_TEST && v11!=null;}
    public long policyDisplayBudgetNs(){return PLAN_MAX_AGE_NS;} // UI experimental deadline, not control approval
    public PolicyDisplayBridge policyDisplayBridge(){return usesImmediatePolicyUi()?policyDisplay:null;}
    public PolicyDisplayBridge.Projection bindPolicyProjection(int frameId,long publicationNs){
        return policyDisplay==null || stopped || exit ? null
                : policyDisplay.bind(frameId,publicationNs,System.nanoTime(),PLAN_MAX_AGE_NS);
    }

    public boolean isInitialized(){
        return initialized;
    }

    public void dispose(){
        if(shadowVision!=null)shadowVision.pause();
        if(policyDisplay!=null)policyDisplay.pause();
        if(policySnapshots!=null)policySnapshots.pause();
        publishedPlans.pause();
        exit = true;
    }

    public void start(){
        if(shadowVision!=null)shadowVision.resume();
        if(policySnapshots!=null)policySnapshots.resume(System.nanoTime());
        if(policyDisplay!=null)policyDisplay.resume(System.nanoTime());
        publishedPlans.resume(System.nanoTime());
        if (thread == null)
            init();
        stopped = false;
    }
    public void stop() {
        if(shadowVision!=null)shadowVision.pause();
        if(policyDisplay!=null)policyDisplay.pause();
        if(policySnapshots!=null)policySnapshots.pause();
        publishedPlans.pause();
        if (ADAPTIVE_CAPTURE) capturePacer.reset();
        stopped = true;
    }
}
