package ai.flow.android.sensor;

import android.hardware.Sensor;
import android.hardware.SensorEvent;
import android.hardware.SensorEventListener;
import android.hardware.SensorManager;
import android.os.Handler;
import java.util.ArrayDeque;

/** Collector for an explicitly started shadow session. One instance per session. */
public final class ShadowImuCapture implements SensorEventListener, AutoCloseable {
    private static final int PERIOD_US = 10_000;
    private static final int CAPACITY = 256;
    private final SensorManager manager;
    private final ArrayDeque<Sample> pending = new ArrayDeque<>(CAPACITY);
    private Sensor accel, gyro;
    private boolean started, active;
    private long accelTime, gyroTime;
    private String reason;

    public static final class Sample {
        public final int type, accuracy;
        public final long elapsedNs;
        public final float x, y, z;
        Sample(SensorEvent event) {
            type = event.sensor.getType();
            accuracy = event.accuracy;
            elapsedNs = event.timestamp;
            x = event.values[0];
            y = event.values[1];
            z = event.values[2];
        }
    }

    public ShadowImuCapture(SensorManager manager) { this.manager = manager; }

    public synchronized boolean start(Handler handler) {
        if (started || reason != null || handler == null) return false;
        started = true;
        try {
            accel = manager.getDefaultSensor(Sensor.TYPE_ACCELEROMETER);
            gyro = manager.getDefaultSensor(Sensor.TYPE_GYROSCOPE_UNCALIBRATED);
            if (accel == null || gyro == null ||
                    !manager.registerListener(this, accel, PERIOD_US, 0, handler) ||
                    !manager.registerListener(this, gyro, PERIOD_US, 0, handler)) {
                stop("sensor unavailable");
                return false;
            }
            active = true;
            return true;
        } catch (RuntimeException e) {
            stop("registration failed");
            throw e;
        }
    }

    @Override public synchronized void onSensorChanged(SensorEvent event) {
        if (!active) return;
        boolean accelerometer = event.sensor == accel;
        if (!accelerometer && event.sensor != gyro) return;
        if (event.timestamp <= (accelerometer ? accelTime : gyroTime) || event.values.length < 3) {
            stop("invalid sensor event");
            return;
        }
        Sample sample = new Sample(event);
        if (!Float.isFinite(sample.x) || !Float.isFinite(sample.y) || !Float.isFinite(sample.z)) {
            stop("nonfinite sensor event");
            return;
        }
        if (pending.size() >= CAPACITY) {
            stop("IMU queue overflow");
            return;
        }
        if (accelerometer) accelTime = event.timestamp;
        else gyroTime = event.timestamp;
        pending.addLast(sample);
    }

    public synchronized Sample poll() { return pending.pollFirst(); }
    public synchronized String closedReason() { return reason; }
    @Override public void onAccuracyChanged(Sensor sensor, int accuracy) { }
    @Override public synchronized void close() { stop("session closed"); }
    private void stop(String cause) {
        if (reason != null) return;
        reason = cause;
        active = false;
        pending.clear();
        if (started) manager.unregisterListener(this);
    }
}
