package ai.flow.android.sensor;

import android.content.Context;
import android.hardware.Sensor;
import android.hardware.SensorManager;
import android.os.Handler;
import android.os.HandlerThread;
import android.os.SystemClock;

import java.io.BufferedWriter;
import java.io.File;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.StandardOpenOption;

/** Bounded stationary diagnostic capture, with both phone-clock domains recorded. */
public final class ShadowImuFile implements AutoCloseable {
    private static final long DURATION_NS = 120_000_000_000L;
    private static final long CLOCK_PERIOD_NS = 1_000_000_000L;
    private static final long MAX_SAMPLES = 30_000;
    private final ShadowImuCapture capture;
    private final HandlerThread sensors = new HandlerThread("prex-imu-shadow-events");
    private final Thread writer;

    private final String session;

    public ShadowImuFile(Context context, String session) {
        this.session = session;
        capture = new ShadowImuCapture(context.getSystemService(SensorManager.class));
        writer = new Thread(this::write, "prex-imu-shadow-file");
        writer.setDaemon(true);
        writer.start();
    }

    private void write() {
        sensors.start();
        String folder = "/sdcard/Download/prexpilot";
        File file = new File(folder, "imu-sombra-" + session + ".jsonl");
        long accel = 0, gyro = 0;
        try {
            if (Thread.currentThread().isInterrupted() || !capture.start(new Handler(sensors.getLooper()))) return;
            Files.createDirectories(new File(folder).toPath());
            try (BufferedWriter out = Files.newBufferedWriter(file.toPath(), StandardCharsets.UTF_8,
                    StandardOpenOption.CREATE_NEW, StandardOpenOption.WRITE)) {
                out.write("{\"event\":\"session\",\"session\":\"" + session + "\"}\n");
                boolean usbBench = ai.flow.common.ShadowUsbBench.configured();
                long start = System.nanoTime();
                long lastClock = -CLOCK_PERIOD_NS;
                // USB: run while the session lasts and write only the first MAX_SAMPLES to the file. Without USB,
                // the original bounded capture.
                while (!Thread.currentThread().isInterrupted() && capture.closedReason() == null &&
                        (usbBench ? ai.flow.common.ShadowUsbBench.configured()
                                  : System.nanoTime() - start < DURATION_NS && accel + gyro < MAX_SAMPLES)) {
                    boolean toFile = accel + gyro < MAX_SAMPLES;
                    long before = System.nanoTime();
                    if (toFile && before - lastClock >= CLOCK_PERIOD_NS) {
                        long elapsed = SystemClock.elapsedRealtimeNanos();
                        long after = System.nanoTime();
                        out.write("{\"event\":\"clock\",\"nano_before_ns\":" + before +
                                ",\"elapsed_ns\":" + elapsed + ",\"nano_after_ns\":" + after + "}\n");
                        out.flush();
                        lastClock = before;
                    }
                    ShadowImuCapture.Sample sample = capture.poll();
                    if (sample == null) {
                        Thread.sleep(5);
                        continue;
                    }
                    long sequence = sample.type == Sensor.TYPE_ACCELEROMETER ? ++accel : ++gyro;
                    if (toFile) out.write("{\"event\":\"imu\",\"type\":" + sample.type + ",\"sequence\":" + sequence
                            + ",\"elapsed_ns\":" + sample.elapsedNs + ",\"accuracy\":" + sample.accuracy
                            + ",\"values\":[" + sample.x + "," + sample.y + "," + sample.z + "]}\n");
                    if (ai.flow.common.ShadowUsbBench.active()) {
                        long nanoBefore = System.nanoTime();
                        long elapsed = SystemClock.elapsedRealtimeNanos();
                        long nanoAfter = System.nanoTime();
                        ai.flow.common.ShadowUsbBench.offer(() -> "{\"kind\":\"imu\",\"session\":\"" + session
                                + "\",\"sensor\":" + sample.type + ",\"sequence\":" + sequence
                                + ",\"sensor_ns\":" + sample.elapsedNs + ",\"elapsed_ns\":" + elapsed
                                + ",\"before_ns\":" + nanoBefore + ",\"after_ns\":" + nanoAfter
                                + ",\"accuracy\":" + sample.accuracy + ",\"vector\":["
                                + sample.x + "," + sample.y + "," + sample.z + "]}");
                    }
                }
            }
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        } catch (IOException | RuntimeException e) {
            System.out.println("PREX_IMU_SHADOW_ERROR " + e.getClass().getSimpleName());
        } finally {
            capture.close();
            sensors.quitSafely();
            System.out.println("PREX_IMU_SHADOW " + file.getName() + " accel=" + accel + " gyro=" + gyro
                    + " reason=" + capture.closedReason());
        }
    }

    @Override public void close() {
        writer.interrupt();
        capture.close();
    }
}
