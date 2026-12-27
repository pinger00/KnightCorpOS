package com.castla.mirror.prex

import java.math.BigDecimal
import java.math.RoundingMode
import kotlin.math.PI

/**
 * The Tesla's chassis CAN (bus 0 of PrexPilot's panda) decoded on the phone. PrexPilot's MotorShare sends the latest
 * frame of each of [IDS] 20 times a second over the hotspot; this turns them into the dashboard's own fields, without
 * the server.
 *
 * A line-by-line port of the server's decoder (server/app/prex_salpicadero_fuentes.py, class Chasis, signal table
 * generated from NAP's tesla_preap DBC); ChassisCanTest replays real frames trip and checks both give the same fields.
 * One addition the server does not have: the accelerator (DI_pedalPos, 0x108 48|8 x0.4), which the FUEL V8 uses, as
 * the OBD's 0x106 gives it.
 *
 * Chassis ids are not the powertrain's: 0x338 is UI_status here and the range on the OBD's bus, so this decoder is
 * kept apart from [LocalCarData.Traccion].
 * */
class ChassisCan : CarDecoder {
    private data class Sig(val name: String, val start: Int, val length: Int, val little: Boolean, val signed: Boolean,
                           val scale: Double, val offset: Double)

    private val s = HashMap<String, Double>()   // last value of each signal
    private var km = 0.0
    private var tKm: Double? = null
    private var t = 0.0

    /** With the frame's time: the trip counter integrates speed over time. */
    override fun feed(id: Int, d: ByteArray, tMs: Long): Map<String, Any?> { t = tMs / 1000.0; return feed(id, d) }

    /** Same, with the time in seconds as the server's feed(t, ident, data) takes it (tests replay its numbers). */
    fun feedAt(tSeconds: Double, id: Int, d: ByteArray): Map<String, Any?> { t = tSeconds; return feed(id, d) }

    override fun reset() { s.clear(); km = 0.0; tKm = null }

    override fun feed(id: Int, d: ByteArray): Map<String, Any?> {
        if (id == 0x3D8 && d.size == 8) {
            // MCU_locationStatus: the car's own GPS, 1 Hz. lat 0|28 signed, lon 28|29 signed (1e-6 deg), accuracy 57|7 x0.2 m.
            val v = le(d)
            var lat = v and ((1L shl 28) - 1)
            var lon = (v ushr 28) and ((1L shl 29) - 1)
            if (lat ushr 27 != 0L) lat -= 1L shl 28
            if (lon ushr 28 != 0L) lon -= 1L shl 29
            val la = lat * 1e-6; val lo = lon * 1e-6
            if (Math.abs(la) < 1e-3 && Math.abs(lo) < 1e-3) return emptyMap()
            return mapOf("lat" to rn(la, 6), "lon" to rn(lo, 6), "gpsAcc" to rn(((v ushr 57) and 0x7F) * 0.2, 1))
        }
        if (id == 0x2F8 && d.size >= 5) {
            // UI_gpsVehicleSpeed: heading 8|16 x1/128 deg, GPS speed 24|16 x1/256 km/h.
            val v = le(d)
            return mapOf("heading" to rn(((v ushr 8) and 0xFFFF) / 128.0, 1), "gpsSpeed" to rn(((v ushr 24) and 0xFFFF) / 256.0, 1))
        }
        if (id == 0x201 && d.isNotEmpty()) {
            // SDM1: driver's belt 5|2, front passenger's 3|2 (Motorola, byte 0); 1 = buckled, 0 = not, 2/3 left out.
            // Same as the server's Chasis. No seat weight on this bus.
            val out = LinkedHashMap<String, Any?>()
            for ((k, sh) in listOf("beltDriver" to 4, "beltPassenger" to 2)) {
                val b = (d[0].toInt() shr sh) and 3
                if (b == 0 || b == 1) out[k] = b == 1
            }
            return out
        }
        if (id == 0x31F) {   // tyre pressures (OVMS layout): d[0], d[2], d[4], d[6] / 2.755 psi; 0 or 0xFE = no data
            val p = intArrayOf(0, 2, 4, 6).filter { it < d.size && (d[it].toInt() and 0xFF) in 1 until 0xFE }
                .map { (d[it].toInt() and 0xFF) / 2.755 * 0.0689476 }
            return if (p.isNotEmpty()) mapOf("tpmsMin" to rn(p.min(), 2)) else emptyMap()
        }
        if ((id == 0x32E || id == 0x33E) && d.size >= 4) {
            // PARK_sensorStatusFront / Rear: the corner sensors' distance, left 8|8 and right 16|8 (255 =
            // nothing near; cm, to be checked with a tape), system status 24|2 (1 = enabled). The middle
            // sensors' distances (0x34E/0x35E) never reach the panda's bus.
            val front = id == 0x32E
            fun dist(b: Int) = (d[b].toInt() and 0xFF).takeIf { it != 0xFF }
            return mapOf(
                (if (front) "parkFL" else "parkRL") to dist(1),
                (if (front) "parkFR" else "parkRR") to dist(2),
                (if (front) "parkFrontOn" else "parkRearOn") to ((d[3].toInt() and 3) == 1),
            )
        }
        val sigs = TABLE[id] ?: return emptyMap()
        val sig = HashMap<String, Double>()
        for (g in sigs) extract(d, g)?.let { sig[g.name] = it * g.scale + g.offset }
        if (sig.isEmpty()) return emptyMap()
        s.putAll(sig)
        val f = LinkedHashMap<String, Any?>()
        if ("ESP_vehicleSpeed" in sig) {
            val spd = s["ESP_vehicleSpeed"]!!
            tKm?.let { if (t - it > 0 && t - it < 5) km += spd * (t - it) / 3600 }
            tKm = t
            f["speed"] = rn(spd, 1); f["km"] = rn(km, 3)
        }
        if ("DI_analogSpeed" in sig) f["speedShown"] = rn(s["DI_analogSpeed"]!!, 1)
        if ("DI_motorRPM" in sig || "DI_torqueMotor" in sig) {
            val rpm = s["DI_motorRPM"]; val nm = s["DI_torqueMotor"]
            if (rpm != null) f["rpm"] = Math.rint(rpm).toLong()
            if (nm != null) f["torque"] = Math.rint(nm).toLong()
            if (rpm != null && nm != null) f["power"] = rn(nm * rpm * 2 * PI / 60 / 1000, 1)
        }
        if (id == 0x108 && d.size >= 7) f["pedal"] = rn((d[6].toInt() and 0xFF) * 0.4, 1)   // not in the server: the V8's throttle
        if ("DI_gear" in sig) f["gear"] = GEARS[s["DI_gear"]!!.toInt()] ?: "-"
        if ("DI_cruiseState" in sig || "DI_digitalSpeed" in sig || "DI_regenLight" in sig) {
            f["cruise"] = s["DI_cruiseState"] == 2.0
            f["cruiseSet"] = Math.rint(s["DI_digitalSpeed"] ?: 0.0).toLong().takeIf { it != 0L }
            f["regen"] = s["DI_regenLight"] == 1.0
        }
        if ("driverBrakeStatus" in sig) f["brake"] = s["driverBrakeStatus"] == 2.0
        if ("BC_headLightLStatus" in sig) {
            f["lo"] = s["BC_headLightLStatus"] == 1.0
            f["left"] = s["BC_indicatorLStatus"] == 1.0
            f["right"] = s["BC_indicatorRStatus"] == 1.0
            f["door"] = listOf("DOOR_STATE_FL", "DOOR_STATE_FR", "DOOR_STATE_RL", "DOOR_STATE_RR", "BOOT_STATE", "DOOR_STATE_FrontTrunk")
                .any { s[it] == 1.0 }
            clock()?.let { f["clock"] = it }
        }
        if ("GTW_notEnough12VForDrive" in sig) f["low12v"] = s["GTW_notEnough12VForDrive"] == 1.0
        if ("HiBmLvr_Stat" in sig) f["hi"] = s["HiBmLvr_Stat"] == 1.0   // the stalk, not the lamp
        if ("UI_cellSignalBars" in sig) {
            f["bars"] = if (s["UI_cellConnected"]?.let { it != 0.0 } == true) s["UI_cellSignalBars"]!!.toInt() else 0
            f["mcu"] = s["UI_tegraCoreTemperature"]
        }
        if ("StW_AnglHP" in sig) f["steer"] = rn(s["StW_AnglHP"]!!, 1)
        if ("EPAS_eacStatus" in sig) f["steerAuto"] = s["EPAS_eacStatus"] == 2.0   // EAC_ACTIVE: the EPAS itself is steering
        return f
    }

    /** The car's UTC clock (GTW_carState), as the server: null when a field is missing or out of range. */
    private fun clock(): Long? {
        val k = listOf("YEAR", "MONTH", "DAY", "Hour", "MINUTE", "SECOND").map { s[it]?.toInt() ?: return null }
        return try {
            java.time.LocalDateTime.of(k[0], k[1], k[2], k[3], k[4], k[5]).toEpochSecond(java.time.ZoneOffset.UTC)
        } catch (e: java.time.DateTimeException) { null }
    }

    private fun le(d: ByteArray): Long {
        var v = 0L
        for (i in d.indices.reversed()) v = (v shl 8) or (d[i].toLong() and 0xFF)
        return v
    }

    /** One signal as cantools reads a DBC signal (the server's extraer); null if it falls outside the payload. */
    private fun extract(d: ByteArray, g: Sig): Double? {
        val n = d.size * 8
        val mask = (1L shl g.length) - 1
        var raw: Long
        if (g.little) {
            raw = (bigLE(d) shr g.start).toLong() and mask   // past the payload it is 0, as in Python
        } else {   // Motorola: start is the MSB in the DBC's sawtooth numbering
            val msb = (g.start / 8) * 8 + (7 - g.start % 8)
            val shift = n - (msb + g.length)
            if (shift < 0) return null
            raw = (bigBE(d) shr shift).toLong() and mask
        }
        if (g.signed && raw and (1L shl (g.length - 1)) != 0L) raw -= 1L shl g.length
        return raw.toDouble()
    }

    private fun bigLE(d: ByteArray) = java.math.BigInteger(1, d.reversedArray())
    private fun bigBE(d: ByteArray) = java.math.BigInteger(1, d)
    private infix fun java.math.BigInteger.shr(n: Int): java.math.BigInteger = this.shiftRight(n)

    companion object {
        val GEARS = mapOf(1 to "P", 2 to "R", 3 to "N", 4 to "D")

        /** Python's round(x, n): the exact binary value rounded half-even. */
        fun rn(x: Double, n: Int): Double = BigDecimal(x).setScale(n, RoundingMode.HALF_EVEN).toDouble()

        /** The ids PrexPilot shares (MotorShare.IDS): the table's and those decoded by hand. */
        val IDS: Set<Int> get() = TABLE.keys + setOf(0x31F, 0x3D8, 0x2F8, 0x32E, 0x33E, 0x201)

        private val TABLE: Map<Int, List<Sig>> = mapOf(
            0x00E to listOf(Sig("StW_AnglHP", 5, 14, false, false, 0.1, -819.2)),   // STW_ANGLHP_STAT
            0x045 to listOf(Sig("HiBmLvr_Stat", 18, 2, true, false, 1.0, 0.0)),   // STW_ACTN_RQ
            0x108 to listOf(Sig("DI_torqueMotor", 16, 13, true, true, 0.25, 0.0), Sig("DI_motorRPM", 32, 16, true, true, 1.0, 0.0)),   // DI_torque1
            0x118 to listOf(Sig("DI_gear", 12, 3, true, false, 1.0, 0.0)),   // DI_torque2
            0x155 to listOf(Sig("ESP_vehicleSpeed", 47, 16, false, false, 0.00999999978, 0.0)),   // ESP_B
            0x20A to listOf(Sig("driverBrakeStatus", 2, 2, true, false, 1.0, 0.0)),   // BrakeMessage
            0x318 to listOf(Sig("YEAR", 0, 7, true, false, 1.0, 2000.0), Sig("MONTH", 8, 4, true, false, 1.0, 0.0), Sig("DOOR_STATE_FL", 12, 2, true, false, 1.0, 0.0), Sig("DOOR_STATE_FR", 14, 2, true, false, 1.0, 0.0), Sig("SECOND", 16, 6, true, false, 1.0, 0.0), Sig("DOOR_STATE_RL", 22, 2, true, false, 1.0, 0.0), Sig("Hour", 24, 5, true, false, 1.0, 0.0), Sig("DOOR_STATE_RR", 29, 2, true, false, 1.0, 0.0), Sig("DAY", 32, 5, true, false, 1.0, 0.0), Sig("MINUTE", 40, 6, true, false, 1.0, 0.0), Sig("BOOT_STATE", 46, 2, true, false, 1.0, 0.0), Sig("BC_headLightLStatus", 55, 2, false, false, 1.0, 0.0), Sig("DOOR_STATE_FrontTrunk", 50, 2, true, false, 1.0, 0.0), Sig("BC_indicatorRStatus", 61, 2, false, false, 1.0, 0.0), Sig("BC_indicatorLStatus", 59, 2, false, false, 1.0, 0.0)),   // GTW_carState
            0x338 to listOf(Sig("UI_cellConnected", 11, 1, true, false, 1.0, 0.0), Sig("UI_tegraCoreTemperature", 24, 8, true, false, 1.0, -64.0), Sig("UI_cellSignalBars", 50, 3, true, false, 1.0, 0.0)),   // UI_status
            0x348 to listOf(Sig("GTW_notEnough12VForDrive", 3, 1, false, false, 1.0, 0.0)),   // GTW_status
            0x368 to listOf(Sig("DI_regenLight", 8, 1, true, false, 1.0, 0.0), Sig("DI_cruiseState", 12, 4, true, false, 1.0, 0.0), Sig("DI_analogSpeed", 16, 12, true, false, 0.1, 0.0), Sig("DI_digitalSpeed", 48, 8, true, false, 1.0, 0.0)),   // DI_state
            0x370 to listOf(Sig("EPAS_eacStatus", 55, 3, false, false, 1.0, 0.0)),   // EPAS_sysStatus
        )
    }
}
