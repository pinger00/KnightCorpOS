package com.castla.mirror.prex

import android.Manifest
import android.annotation.SuppressLint
import android.content.Context
import android.content.pm.PackageManager
import android.location.Location
import android.location.LocationListener
import android.location.LocationManager
import android.os.Bundle
import android.os.Looper
import android.os.SystemClock
import android.util.Log
import androidx.core.content.ContextCompat
import java.util.Locale
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicBoolean

/**
 * The phone's GPS to PREX as source «gps». The radar, limit and traffic warnings need the car's position; it
 * came only from the panda's chassis CAN (0x3D8), and day to day only the OBD (powertrain bus, no position)
 * is plugged in, so they never spoke. One fix a second while casting, to PREX only (data stays home). A post
 * in flight makes the next fix wait: a stale position is never sent late.
 * */
class PhoneGpsUplink(
    private val context: Context,
    private val origin: String,
    private val token: String,
    private val post: (url: String, token: String, body: String) -> Int = SalpicaderoUplink.Companion::httpPost,
) : LocationListener {
    private val worker = Executors.newSingleThreadExecutor { Thread(it, "gps").apply { isDaemon = true } }
    private val busy = AtomicBoolean(false)
    @Volatile var sent = 0; private set
    @Volatile var errors = 0; private set

    /** False when there is no permission or no GPS: the warnings then stay quiet, as before. */
    @SuppressLint("MissingPermission")
    fun start(): Boolean {
        if (ContextCompat.checkSelfPermission(context, Manifest.permission.ACCESS_FINE_LOCATION) != PackageManager.PERMISSION_GRANTED) {
            Log.i(TAG, "Sin permiso de ubicación: los avisos de radar necesitan otra fuente de posición")
            return false
        }
        val lm = context.getSystemService(LocationManager::class.java) ?: return false
        if (!lm.isProviderEnabled(LocationManager.GPS_PROVIDER)) {
            Log.i(TAG, "La ubicación del teléfono está desactivada")
        }
        return try {
            lm.requestLocationUpdates(LocationManager.GPS_PROVIDER, PERIOD_MS, 0f, this, Looper.getMainLooper())
            true
        } catch (e: Exception) {
            Log.w(TAG, "GPS no disponible: ${e.message}"); false
        }
    }

    fun stop() {
        try { context.getSystemService(LocationManager::class.java)?.removeUpdates(this) } catch (_: Exception) {}
        worker.shutdownNow()
    }

    override fun onLocationChanged(loc: Location) {
        if (!busy.compareAndSet(false, true)) return
        val nowMs = System.currentTimeMillis()
        val ageMs = (SystemClock.elapsedRealtimeNanos() - loc.elapsedRealtimeNanos) / 1_000_000
        val body = body(loc.latitude, loc.longitude,
            if (loc.hasBearing()) loc.bearing.toDouble() else null,
            if (loc.hasSpeed()) loc.speed.toDouble() else null,
            if (loc.hasAccuracy()) loc.accuracy.toDouble() else null, nowMs - ageMs, nowMs) ?: run { busy.set(false); return }
        try {
            worker.execute {
                try {
                    val ok = try { post(origin.trimEnd('/') + PATH, token, body) in 200..299 } catch (_: Exception) { false }
                    if (ok) sent++ else if (errors++ % 30 == 0) Log.w(TAG, "PREX no recibe la posición")
                } finally { busy.set(false) }
            }
        } catch (_: Exception) { busy.set(false) }
    }

    @Deprecated("Deprecated in Java")
    override fun onStatusChanged(provider: String?, status: Int, extras: Bundle?) {}
    override fun onProviderEnabled(provider: String) {}
    override fun onProviderDisabled(provider: String) {}

    companion object {
        private const val TAG = "PhoneGpsUplink"
        const val PATH = "/api/salpicadero/fuente/gps"
        const val PERIOD_MS = 1000L
        /** Heading from the GPS is noise when crawling; below this (m/s, ~11 km/h) it is not sent. */
        const val MIN_HEADING_SPEED = 3.0
        /** A fix worse than this (m) is not worth a radar warning. */
        const val MAX_ACCURACY_M = 50.0

        /** {"campos":{lat,lon,gpsAcc,gpsSpeed(km/h),heading?},"t":s,"ahora":s}, or null if not usable. */
        fun body(lat: Double, lon: Double, bearing: Double?, speedMs: Double?, accuracyM: Double?,
                 fixMs: Long, nowMs: Long): String? {
            if (lat.isNaN() || lon.isNaN() || (lat == 0.0 && lon == 0.0)) return null
            if (accuracyM != null && accuracyM > MAX_ACCURACY_M) return null
            val f = { x: Double, d: Int -> String.format(Locale.US, "%.${d}f", x) }
            val campos = buildList {
                add("\"lat\":${f(lat, 6)}"); add("\"lon\":${f(lon, 6)}")
                if (accuracyM != null) add("\"gpsAcc\":${f(accuracyM, 1)}")
                if (speedMs != null) add("\"gpsSpeed\":${f(speedMs * 3.6, 1)}")
                if (bearing != null && speedMs != null && speedMs >= MIN_HEADING_SPEED) add("\"heading\":${f(bearing, 1)}")
            }.joinToString(",")
            return "{\"campos\":{$campos},\"t\":${f(fixMs / 1000.0, 3)},\"ahora\":${f(nowMs / 1000.0, 3)}}"
        }
    }
}
