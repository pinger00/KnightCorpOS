package ai.flow.android.sensor;

import android.annotation.SuppressLint;
import android.content.Context;
import android.content.pm.PackageManager;
import android.location.Location;
import android.location.LocationListener;
import android.location.LocationManager;
import android.os.Bundle;
import android.os.Looper;
import android.os.SystemClock;

import java.util.Arrays;

import ai.flow.definitions.Definitions;
import ai.flow.definitions.MessageBase;
import messaging.ZMQPubHandler;

/** PrexPilot: publish the phone's GPS as openpilot's gpsLocationExternal. Without a panda there is no
 *  car speed, and calibration needs it; the simulated car (dummy_publishers) takes its speed from here.
 *  Positions stay on the phone: they are only published locally over ZMQ. */
public class GpsPublisher implements LocationListener {
    static final String TOPIC = "gpsLocationExternal";
    final Context context;
    final ZMQPubHandler ph = new ZMQPubHandler();
    final MsgGps msg = new MsgGps();

    static class MsgGps extends MessageBase {
        Definitions.GpsLocationData.Builder gps;
        org.capnproto.PrimitiveList.Float.Builder vNED;
        MsgGps() {
            super();
            event = messageBuilder.initRoot(Definitions.Event.factory);
            gps = event.initGpsLocationExternal();
            vNED = gps.initVNED(3);
            bytesSerializedForm = computeSerializedMsgBytes();
            initSerializedBuffer();
        }
    }

    public GpsPublisher(Context context) {
        this.context = context;
        ph.createPublishers(Arrays.asList(TOPIC));
    }

    @SuppressLint("MissingPermission")
    public boolean start() {
        if (context.checkSelfPermission(android.Manifest.permission.ACCESS_FINE_LOCATION) != PackageManager.PERMISSION_GRANTED) {
            System.out.println("PREXPILOT gps: sin permiso de ubicación; la velocidad será la simulada");
            return false;
        }
        LocationManager lm = context.getSystemService(LocationManager.class);
        lm.requestLocationUpdates(LocationManager.GPS_PROVIDER, 100, 0, this, Looper.getMainLooper());
        System.out.println("PREXPILOT gps: escuchando el GPS");
        return true;
    }

    public void stop() {
        context.getSystemService(LocationManager.class).removeUpdates(this);
    }

    @Override
    public void onLocationChanged(Location l) {
        // A missing/stale velocity must never be published as a stationary fix.
        long ageNanos = SystemClock.elapsedRealtimeNanos() - l.getElapsedRealtimeNanos();
        ai.flow.common.DebugSignals.gps(ageNanos/1e9,l.hasAccuracy()?l.getAccuracy():Double.NaN,l.hasSpeed()?l.getSpeed():Double.NaN);
        if (!l.hasSpeed() || !Float.isFinite(l.getSpeed()) || l.getSpeed() < 0
                || ageNanos < 0 || ageNanos > 3_000_000_000L) return;
        double bearing = Math.toRadians(l.getBearing());
        float speed = l.hasSpeed() ? l.getSpeed() : 0f;
        // Standing still the GPS reports a few km/h of noise (2 km/h seen indoors): below its own speed
        // error, or below 3 km/h, the car is stopped.
        float speedError = (android.os.Build.VERSION.SDK_INT >= 26 && l.hasSpeedAccuracy()) ? l.getSpeedAccuracyMetersPerSecond() : 0f;
        if (speed < 0.83f || speed < speedError) speed = 0f;
        ai.flow.common.PhoneSpeed.update(speed);
        // Phone clock at the moment of the fix, minus the fix's GNSS time (1.06).
        long wallAtFixMs = System.currentTimeMillis() - ageNanos / 1_000_000;
        ai.flow.common.PhoneSpeed.updatePosition(l.getLatitude(), l.getLongitude(),
                l.hasAccuracy() ? l.getAccuracy() : Float.NaN, l.hasBearing() ? l.getBearing() : Float.NaN,
                l.hasAltitude() ? l.getAltitude() : Double.NaN,
                (android.os.Build.VERSION.SDK_INT >= 26 && l.hasSpeedAccuracy()) ? l.getSpeedAccuracyMetersPerSecond() : Float.NaN,
                l.getTime(), wallAtFixMs - l.getTime());
        msg.gps.setFlags((short) 1);
        msg.gps.setLatitude(l.getLatitude());
        msg.gps.setLongitude(l.getLongitude());
        msg.gps.setAltitude(l.getAltitude());
        msg.gps.setSpeed(speed);
        msg.gps.setBearingDeg(l.getBearing());
        msg.gps.setAccuracy(l.getAccuracy());
        if (android.os.Build.VERSION.SDK_INT >= 26 && l.hasSpeedAccuracy())
            msg.gps.setSpeedAccuracy(l.getSpeedAccuracyMetersPerSecond());
        msg.gps.setUnixTimestampMillis(l.getTime());
        msg.gps.setSource(Definitions.GpsLocationData.SensorSource.ANDROID);
        msg.vNED.set(0, (float) (speed * Math.cos(bearing)));
        msg.vNED.set(1, (float) (speed * Math.sin(bearing)));
        msg.vNED.set(2, 0f);
        ph.publishBuffer(TOPIC, msg.serialize(true));
    }

    @Override public void onStatusChanged(String provider, int status, Bundle extras) {}
    @Override public void onProviderEnabled(String provider) {}
    @Override public void onProviderDisabled(String provider) {}
}
