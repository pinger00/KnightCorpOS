package com.castla.mirror.prex

import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/**
 * [ChassisCan] against the server's Chasis: 4290 real chassis frames of one trip (all 14 ids, sampled evenly over
 * 45 minutes) were fed to the server's decoder, in order, and its fields saved with them
 * (resources/chasis.json). The app's port must give the same fields, value by value; its one extra
 * field, the accelerator (pedal), is checked against the DBC.
 * */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = android.app.Application::class)
class ChassisCanTest {
    private fun hex(s: String) = ByteArray(s.length / 2) { s.substring(2 * it, 2 * it + 2).toInt(16).toByte() }

    @Test
    fun sameFieldsAsTheServerOnARealTrip() {
        val text = javaClass.classLoader!!.getResource("chasis.json").readText()
        val rows = JSONArray(text)
        val c = ChassisCan()
        var checked = 0
        for (i in 0 until rows.length()) {
            val r = rows.getJSONArray(i)
            val t = r.getDouble(0); val id = r.getInt(1); val data = hex(r.getString(2)); val want = r.getJSONObject(3)
            val got = c.feedAt(t, id, data).filterKeys { it != "pedal" }
            val where = "fila $i, id 0x%03X".format(id)
            assertEquals("$where: campos", want.keys().asSequence().toSet(), got.keys)
            for (k in got.keys) {
                val w = want.get(k); val g = got[k]
                when {
                    w == JSONObject.NULL -> assertNull("$where $k", g)
                    w is Boolean || w is String -> assertEquals("$where $k", w, g)
                    else -> assertEquals("$where $k", (w as Number).toDouble(), (g as Number).toDouble(), 1e-9)
                }
                checked++
            }
        }
        assertTrue("checked $checked values", checked > 8000)
    }

    @Test
    fun theAcceleratorAsTheObd() {
        // The frame the panda test uses: DI_pedalPos 48|8 x0.4 = 0x34 -> 20.8 %, like the OBD's 0x106 byte 6.
        val f = ChassisCan().feed(0x108, hex("10c21702d40234fc"))
        assertEquals(20.8, f["pedal"] as Double, 1e-9)
        assertEquals(724L, f["rpm"])
    }

    @Test
    fun theParkingCorners() {
        // Real frames trip: rear left 41, rear right 45 while parking; front clear (255 = null).
        val c = ChassisCan()
        val r = c.feed(0x33E, hex("00292d51e8"))
        assertEquals(41, r["parkRL"]); assertEquals(45, r["parkRR"]); assertEquals(true, r["parkRearOn"])
        val f = c.feed(0x32E, hex("00ffff103f"))
        assertNull(f["parkFL"]); assertNull(f["parkFR"]); assertEquals(false, f["parkFrontOn"])
    }

    @Test
    fun theIdsPrexPilotShares() {
        assertEquals(setOf(0x00E, 0x045, 0x108, 0x118, 0x155, 0x20A, 0x2F8, 0x318, 0x31F, 0x32E, 0x338, 0x33E, 0x348, 0x368, 0x370, 0x3D8, 0x201),   // + belts (MotorShare 1.64)
            ChassisCan.IDS)
    }
}
