package ai.flow.android.sensor;

import android.content.Context;
import android.hardware.Sensor;
import android.hardware.SensorEvent;
import android.hardware.SensorEventListener;
import android.os.Handler;
import android.os.HandlerThread;

import ai.flow.common.PhoneImu;

/** Feeds PhoneImu (1.06) from the gyroscope, gravity and linear acceleration at ~50 Hz on its own thread. */
public final class ImuRecorder implements SensorEventListener {
    private final android.hardware.SensorManager sm;

    public ImuRecorder(Context context) {
        sm = context.getSystemService(android.hardware.SensorManager.class);
    }

    public void start() {
        HandlerThread thread = new HandlerThread("prexpilot-imu");
        thread.start();
        Handler handler = new Handler(thread.getLooper());
        StringBuilder found = new StringBuilder();
        for (int type : new int[]{Sensor.TYPE_GYROSCOPE, Sensor.TYPE_GYROSCOPE_UNCALIBRATED, Sensor.TYPE_GRAVITY, Sensor.TYPE_LINEAR_ACCELERATION}) {
            Sensor s = sm.getDefaultSensor(type);
            if (s != null && sm.registerListener(this, s, android.hardware.SensorManager.SENSOR_DELAY_GAME, handler))
                found.append(' ').append(s.getStringType());
            else found.append(" (falta tipo ").append(type).append(')');
        }
        android.util.Log.i("PREXPILOT", "imu:" + found);
    }

    @Override
    public void onSensorChanged(SensorEvent e) {
        float[] v = e.values;
        switch (e.sensor.getType()) {
            case Sensor.TYPE_GYROSCOPE: PhoneImu.gyro(v[0], v[1], v[2], e.timestamp); break;
            case Sensor.TYPE_GYROSCOPE_UNCALIBRATED: if (v.length >= 6) PhoneImu.gyroUncal(v[0], v[1], v[2], v[3], v[4], v[5], e.timestamp); break;
            case Sensor.TYPE_GRAVITY: PhoneImu.gravity(v[0], v[1], v[2], System.nanoTime()); break;
            case Sensor.TYPE_LINEAR_ACCELERATION: PhoneImu.linear(v[0], v[1], v[2]); break;
            default: break;
        }
    }

    @Override
    public void onAccuracyChanged(Sensor sensor, int accuracy) { }
}
