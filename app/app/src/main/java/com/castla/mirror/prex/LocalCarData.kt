package com.castla.mirror.prex

import org.json.JSONArray
import org.json.JSONObject
import kotlin.math.PI
import kotlin.math.roundToInt

/**
 * The OBD's powertrain frames decoded on the phone. The voicebox runs in this app's own WebViews (phone screen
 * and the Tesla's virtual display), so the dashboard and the FUEL turbine get the values straight from here,
 * without the round trip phone → PREX at home → phone. The frames still go to PREX too (history, Guardian).
 *
 * [Traccion] is a line-by-line port of the server's decoder (server/app/prex_salpicadero_fuentes.py, class
 * Traccion); LocalCarDataTest checks both give the same fields for the same frames.
 * */
object LocalCarData {
    /** A value older than this is not handed to the page (the server drops a source after 3 s too). */
    const val FRESH_MS = 3000L
    /** The ids the panda brings (the current model's [CarModel.pandaIds], on the panda's own bus). */
    val PANDA_IDS: Set<Int> get() = CarModels.current.pandaIds
    /** The OBD ids skipped while the panda is fresh ([CarModel.obdSkippedWithPanda]). */
    val OBD_SKIPPED: Set<Int> get() = CarModels.current.obdSkippedWithPanda
    /** For how long after the panda's last packet the OBD's copies of those ids are ignored. */
    const val PANDA_FRESH_MS = 1000L
    /** NAP's shadow request is only worth showing while it is current (the page also drops it after 0.5 s). */
    const val NAP_FRESH_MS = 500L

    private var decoder: CarDecoder = CarModels.current.decoder()
    private var pandaDecoder: CarDecoder = CarModels.current.pandaDecoder()
    private val values = HashMap<String, Pair<Any?, Long>>()
    private var version = 0L
    private var lastRpmAt = 0L
    /** Moving average of the time between two rpm values (ms), to measure the ELM327's turns in the car. */
    @Volatile var rpmEveryMs: Double? = null
        private set

    /** When the panda (PrexPilot's P30, [PandaMotorReceiver]) last brought the motor frames. */
    private var pandaAt = 0L

    /** The OBD's frames. The ones the panda also brings are skipped while the panda brings them, 100x fresher. */
    @Synchronized
    fun feed(frame: ObdLinkProtocol.Frame, tMs: Long) {
        if (frame.id in OBD_SKIPPED && tMs - pandaAt < PANDA_FRESH_MS) return
        decode(decoder, frame, tMs)
    }

    /** The panda's frames (its own bus, its own decoder: [CarModel.pandaDecoder]). */
    @Synchronized
    fun feedPanda(frame: ObdLinkProtocol.Frame, tMs: Long): Boolean? {
        if (frame.id !in PANDA_IDS) return null
        pandaAt = tMs
        return decode(pandaDecoder, frame, tMs)
    }

    /** NAP's request in shadow from PrexPilot («sigue a NAP»; [PandaMotorReceiver.NAP_ID]): NAP's wheel angle and the
     *  EPAS's, 0.1° signed big-endian, + = right; flags bit 0 = at the 3.0 m/s² limit, bit 1 = indicator. Display only. */
    @Synchronized
    fun feedNap(d: ByteArray, tMs: Long) {
        if (d.size < 5) return
        fun s16(i: Int) = ((d[i].toInt() shl 8) or (d[i + 1].toInt() and 0xFF)).toShort() / 10.0
        val flags = d[4].toInt()
        values["napPedido"] = s16(0) to tMs
        values["napVolante"] = s16(2) to tMs
        values["napTope"] = (flags and 1 != 0) to tMs
        values["napBlink"] = (flags and 2 != 0) to tMs
        version++
    }

    /** PrexPilot's adaptive cruise ([PandaMotorReceiver.ACC_ID]): state (0 off, 1 no camera, 2 no car cruise, 3 free, 4
     * following, 5 returning, 6 «frena tú»), flags (bit 0 acts, bit 1 blocked, bit 2 fast, bits 3–4 distance), the driver's
     * speed and the one asked (km/h), the car ahead's distance (m) and speed (km/h), 255 = no car ahead. The voicebox's ACC
     * button and the speed panel follow it. Display only. */
    @Synchronized
    fun feedAcc(d: ByteArray, tMs: Long) {
        if (d.size < 6) return
        fun u(i: Int) = d[i].toInt() and 0xFF
        values["accEstado"] = u(0) to tMs
        values["accActua"] = (u(1) and 1 != 0) to tMs
        values["accBloqueado"] = (u(1) and 2 != 0) to tMs
        // PrexPilot 2.23: bits 3–4 = distance (1 corta, 2 media, 3 larga); 0 = an older PrexPilot that does not say it.
        values["accDistancia"] = ((u(1) shr 3) and 3).takeIf { it in 1..3 } to tMs
        values["accMarcada"] = u(2) to tMs
        values["accPedida"] = u(3) to tMs
        values["accDist"] = (if (u(4) == 255) null else u(4)) to tMs
        values["accDelante"] = (if (u(5) == 255) null else u(5)) to tMs
        version++
    }

    private fun decode(dec: CarDecoder, frame: ObdLinkProtocol.Frame, tMs: Long): Boolean? {
        val fields = dec.feed(frame.id, frame.data, tMs)
        if (fields.isEmpty()) return null
        for ((k, v) in fields) values[k] = v to tMs
        if ("rpm" in fields) {
            if (lastRpmAt > 0) {
                val dt = (tMs - lastRpmAt).toDouble()
                rpmEveryMs = rpmEveryMs?.let { it * 0.9 + dt * 0.1 } ?: dt
            }
            lastRpmAt = tMs
        }
        version++
        return fields["door"] as? Boolean
    }

    /** The fresh values as the page's window.prexLocal() takes them, or null if nothing changed since [since]. */
    @Synchronized
    fun json(since: Long, nowMs: Long): Pair<Long, String>? {
        if (version == since) return null
        val o = JSONObject()
        for ((k, p) in values) {
            if (nowMs - p.second > (if (k.startsWith("nap")) NAP_FRESH_MS else FRESH_MS)) continue
            o.put(k, when (val v = p.first) { is List<*> -> JSONArray(v); else -> v ?: JSONObject.NULL })
            // AUTO del voicebox (script.js) solo con un steerAuto de menos de 2 s.
            if (k == "steerAuto") o.put("_steerAutoAgeMs", nowMs - p.second)
        }
        rpmEveryMs?.let { o.put("_rpmCadaMs", it.roundToInt()) }
        // The dashboard says where the motor comes from and how often (panda over Wi-Fi, or the OBD).
        if (lastRpmAt > 0 && nowMs - lastRpmAt <= FRESH_MS) {
            o.put("motorFuente", if (nowMs - pandaAt < PANDA_FRESH_MS) "panda" else "obd")
            rpmEveryMs?.let { if (it > 0) o.put("motorHz", Math.round(10000.0 / it) / 10.0) }
        }
        return version to o.toString()
    }

    @Synchronized
    fun clear() {
        values.clear()
        decoder = CarModels.current.decoder()   // also when the model changed
        pandaDecoder = CarModels.current.pandaDecoder()
        lastRpmAt = 0
        pandaAt = 0
        rpmEveryMs = null
        version++
    }

    /** [TeslaSLegacy]'s decoder, the server's Traccion: OVMS layouts on the powertrain bus, checked on the reference car where noted there. */
    class Traccion : CarDecoder {
        private val temps = arrayOfNulls<Double>(32)
        private val volts = arrayOfNulls<Double>(96)
        private var chargeW: Int? = null

        override fun reset() {
            temps.fill(null); volts.fill(null); chargeW = null
        }

        private fun u(d: ByteArray, i: Int) = d[i].toInt() and 0xFF
        private fun u16(d: ByteArray, i: Int) = u(d, i) or (u(d, i + 1) shl 8)
        /** Python's round(x, n): the exact binary value rounded half-even, so both sides print the same. */
        private fun r1(x: Double) = java.math.BigDecimal(x).setScale(1, java.math.RoundingMode.HALF_EVEN).toDouble()
        private fun r3(x: Double) = java.math.BigDecimal(x).setScale(3, java.math.RoundingMode.HALF_EVEN).toDouble()
        /** Python's round(x) (banker's rounding), so both sides agree on .5 cases. */
        private fun pyRound(x: Double): Long = Math.rint(x).toLong()

        override fun feed(id: Int, d: ByteArray): Map<String, Any?> {
            if (d.size < 8 && id !in setOf(0x116, 0x222, 0x28C, 0x302, 0x306, 0x256)) return emptyMap()
            when (id) {
                0x102 -> return mapOf("packV" to r1(u16(d, 0) / 100.0))
                0x106 -> {
                    val rpm = ((u(d, 4) or (u(d, 5) shl 8)).toShort()).toInt()
                    val raw = (u(d, 2) or (u(d, 3) shl 8)) and 0x1FFF
                    val nm = (if (raw and 0x1000 != 0) raw - 0x2000 else raw) * 0.25
                    return mapOf("rpm" to rpm, "torque" to pyRound(nm),
                        "power" to r1(nm * rpm * 2 * PI / 60 / 1000),
                        "pedal" to r1(u(d, 6) * 0.4))   // DI_pedalPos: the accelerator, also in P/N
                }
                0x116 -> return mapOf("gear" to (mapOf(1 to "P", 2 to "R", 3 to "N", 4 to "D")[(u(d, 1) and 0x70) shr 4] ?: "-"))
                0x222 -> { chargeW = u16(d, 0); return emptyMap() }
                0x28C -> {
                    val v = u16(d, 0) / 256.0
                    val w = chargeW ?: return emptyMap()
                    return if (v != 0.0 && w != 0) mapOf("charging" to true, "chargeKw" to r1(w / 1000.0)) else emptyMap()
                }
                0x256 -> {
                    val v = (((u(d, 3) and 0x0F) shl 8) or u(d, 2)) / 10.0
                    return mapOf("speedShown" to r1(if (u(d, 3) and 0x80 != 0) v else v * MI_KM))
                }
                0x302 -> return mapOf("batt" to r1(((u(d, 1) shr 2) + ((u(d, 2) and 0x0F) shl 6)) / 10.0))
                0x306 -> return mapOf("invTemp" to u(d, 1) - 40, "motorTemp" to u(d, 2) - 40)
                0x338 -> return mapOf("range" to pyRound(u16(d, 2) * MI_KM), "rangeIdeal" to pyRound(u16(d, 0) * MI_KM),
                    "whPerKm" to pyRound(u16(d, 4) / MI_KM))
                0x5D8 -> {
                    val odo = (u(d, 0).toLong() or (u(d, 1).toLong() shl 8) or (u(d, 2).toLong() shl 16) or (u(d, 3).toLong() shl 24))
                    return mapOf("odo" to pyRound(odo / 1000.0 * MI_KM))
                }
                0x6F2 -> {
                    val v = intArrayOf(((u(d, 2) and 0x3F) shl 8) or u(d, 1),
                        ((u(d, 4) and 0x0F) shl 10) or (u(d, 3) shl 2) or (u(d, 2) shr 6),
                        ((u(d, 6) and 0x03) shl 12) or (u(d, 5) shl 4) or (u(d, 4) shr 4),
                        (u(d, 7) shl 6) or (u(d, 6) shr 2))
                    if (v.any { it == 0 || it == 0x3FFF } || u(d, 0) > 31) return emptyMap()
                    val g = u(d, 0)
                    if (g < 24) {
                        v.forEachIndexed { j, x -> volts[g * 4 + j] = 0.000305 * x }
                        val ok = volts.filterNotNull()
                        return if (ok.isEmpty()) emptyMap() else mapOf("cellVMin" to r3(ok.min()), "cellVMax" to r3(ok.max()),
                            "cellsV" to volts.map { it?.let(::r3) })
                    }
                    v.forEachIndexed { j, x -> temps[(g - 24) * 4 + j] = 0.0122 * ((x and 0x1FFF) - (x and 0x2000)) }
                    val mods = (0 until 16).map { i ->
                        val a = temps[2 * i]; val b = temps[2 * i + 1]
                        if (a == null || b == null) null else r1((a + b) / 2)
                    }
                    val ok = mods.filterNotNull()
                    return if (ok.isNotEmpty()) mapOf("cells" to mods, "modMin" to ok.min(), "modMax" to ok.max()) else mapOf("cells" to mods)
                }
            }
            return emptyMap()
        }

        companion object {
            const val MI_KM = 1.609344
        }
    }
}

/**
 * Hands [LocalCarData] to one voicebox WebView: every [PERIOD_MS], if something new came, calls the page's
 * window.prexLocal(fields). Main thread only (WebView). The page ignores it until the dashboard code has loaded.
 */
class LocalCarPush(
    private val webView: () -> android.webkit.WebView?,
    /** The FUEL sound chosen in the settings, set on the page once a second (it survives page reloads). */
    private val fuelSound: () -> String? = { null },
) {
    private val main = android.os.Handler(android.os.Looper.getMainLooper())
    private var sent = -1L
    private var ticks = 0
    private var generation = 0L
    private var attempt = 0L
    private var retryAt = 0L
    private var delivered = false
    private val tick = object : Runnable {
        override fun run() {
            val w = webView()
            if (w != null && ticks++ % (1000 / PERIOD_MS).toInt() == 0) {
                fuelSound()?.let { w.evaluateJavascript("window.prexFuelSound=${JSONObject.quote(it)}", null) }
            }
            val now = android.os.SystemClock.uptimeMillis()
            if (w != null && now >= retryAt) {
                LocalCarData.json(sent, System.currentTimeMillis())?.let { (version, json) ->
                    val page = generation
                    val request = ++attempt
                    retryAt = now + ACK_TIMEOUT_MS
                    w.evaluateJavascript("(function(){if(typeof window.prexLocal!=='function')return false;" +
                        "window.prexLocal($json);return true;})()") { result ->
                        if (generation == page && attempt == request && w === webView()) {
                            if (result == "true") {
                                sent = version
                                retryAt = 0
                                if (!delivered) android.util.Log.i("LocalCarPush", "Datos locales recibidos por la página")
                                delivered = true
                            }
                        }
                    }
                }
            }
            main.postDelayed(this, PERIOD_MS)
        }
    }

    fun pageLoaded() {
        generation++
        sent = -1L
        retryAt = 0L
        delivered = false
    }

    fun start() { stop(); main.post(tick) }
    fun stop() { main.removeCallbacks(tick); pageLoaded() }

    companion object {
        /** 20 a second: the ELM327 brings rpm every few hundred ms at best, so this adds at most 50 ms. */
        const val PERIOD_MS = 50L
        private const val ACK_TIMEOUT_MS = 500L
    }
}
