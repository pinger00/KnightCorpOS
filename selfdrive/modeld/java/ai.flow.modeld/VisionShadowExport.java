package ai.flow.modeld;

import java.io.BufferedWriter;
import java.io.File;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.StandardOpenOption;
import java.util.UUID;

/** Opt-in diagnostic export. The model only takes one bounded private float copy. */
final class VisionShadowExport {
    private static final long MAX_SAMPLE_AGE_NS = 500_000_000L;
    private static final long CAPTURE_NS = 120_000_000_000L;
    private static final long MAX_FILE_BYTES = 32_000_000;
    private final String session = System.getProperty("prex.shadow.run", UUID.randomUUID().toString());
    private final PublishedVisionSnapshot store = new PublishedVisionSnapshot(session);
    private boolean running, started, qualified, finished;

    synchronized void resume() {
        if (finished) return;
        store.pause();
        running = true;
        qualified = false;
        if (started) return;
        started = true;
        Thread writer = new Thread(this::write, "prex-vision-shadow-export");
        writer.setDaemon(true);
        writer.start();
    }

    synchronized void pause() {
        running = false;
        qualified = false;
        store.pause();
    }

    synchronized PublishedVisionSnapshot.Token begin(int frameId, long captureNs, long observedNs,
                                                       boolean wideReal, long generation, long context) {
        if (!running || !qualified) return null;
        return store.begin(frameId, captureNs, observedNs, wideReal, generation, context);
    }

    synchronized void qualifiedContext(long generation, long context, boolean reset) {
        if (!running || (qualified && !reset)) return;
        try {
            store.activate(System::nanoTime, generation, context);
            qualified = true;
        } catch (IllegalStateException e) {
            pause();
        }
    }

    void record(PublishedVisionSnapshot.Token token, float[] raw, long startedNs, long finishedNs) {
        if (token != null) store.record(token, raw, startedNs, finishedNs, System::nanoTime, MAX_SAMPLE_AGE_NS);
    }

    private void write() {
        File directory = new File("/sdcard/Download/prexpilot");
        File capture = new File(directory, "vision-sombra-" + session + ".jsonl");
        try {
            if (!directory.isDirectory() && !directory.mkdirs() && !directory.isDirectory())
                throw new java.io.IOException("No se pudo crear Downloads/prexpilot");
            boolean usbBench = ai.flow.common.ShadowUsbBench.configured();
            long start = System.nanoTime();
            long bytes = 0, last = 0;
            try (BufferedWriter out = Files.newBufferedWriter(capture.toPath(), StandardCharsets.UTF_8,
                    StandardOpenOption.CREATE_NEW, StandardOpenOption.WRITE)) {
                // USB: stream while the session lasts; the file keeps only its first MAX_FILE_BYTES (a trip would
                // be ~1,2 GB/h). Without USB, the original bounded capture.
                while (usbBench ? ai.flow.common.ShadowUsbBench.configured() : System.nanoTime() - start < CAPTURE_NS) {
                    PublishedVisionSnapshot.Ticket ticket = store.latest(System::nanoTime, MAX_SAMPLE_AGE_NS);
                    if (ticket != null && ticket.sequence > last) {
                        String wire = store.json(ticket, System::nanoTime, MAX_SAMPLE_AGE_NS);
                        if (wire != null) {
                            // ASCII JSON by the wire contract.
                            bytes += wire.length() + 1;
                            if (bytes <= MAX_FILE_BYTES) {
                                out.write(wire);
                                out.write('\n');
                            } else if (!usbBench) break;
                            ai.flow.common.ShadowUsbBench.offer(() -> "{\"kind\":\"vision\",\"data\":" + wire + "}");
                            last = ticket.sequence;
                            if (last % 20 == 0) out.flush();
                        }
                    }
                    Thread.sleep(15);
                }
                System.out.println("PREX_VISION_SHADOW " + capture.getName() + " last_sequence=" + last);
            }
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        } catch (java.io.IOException | RuntimeException e) {
            System.out.println("PREX_VISION_SHADOW_ERROR " + e.getClass().getSimpleName());
        } finally {
            synchronized (this) {
                finished = true;
                pause();
            }
        }
    }
}
