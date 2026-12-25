package com.castla.mirror.prex

import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = android.app.Application::class)
class LocalCarDataTest {
    private fun hex(s: String) = ByteArray(s.length / 2) { s.substring(2 * it, 2 * it + 2).toInt(16).toByte() }

    private fun same(expected: Any?, actual: Any?, where: String) {
        when (expected) {
            null, JSONObject.NULL -> assertNull(where, actual)
            is Number -> assertEquals(where, expected.toDouble(), (actual as Number).toDouble(), 1e-9)
            is JSONArray -> {
                val a = actual as List<*>
                assertEquals(where, expected.length(), a.size)
                for (i in 0 until expected.length()) same(expected.get(i), a[i], "$where[$i]")
            }
            else -> assertEquals(where, expected, actual)
        }
    }

    /** 3000 frames generated and decoded by the server's Traccion (tools: seed 23), fed in the same order. */
    @Test
    fun matchesTheServerDecoder() {
        val cases = JSONArray(javaClass.classLoader!!.getResource("traccion-casos.json").readText())
        val t = LocalCarData.Traccion()
        for (i in 0 until cases.length()) {
            val c = cases.getJSONArray(i)
            val out = t.feed(c.getInt(0), hex(c.getString(1)))
            val exp = c.getJSONObject(2)
            val where = "case $i id ${"%X".format(c.getInt(0))} ${c.getString(1)}"
            assertEquals(where, exp.keys().asSequence().toSet(), out.keys)
            for (k in exp.keys()) same(exp.get(k), out[k], "$where $k")
        }
    }

    @Test
    fun rpmGoesToThePageAndOldValuesDoNot() {
        LocalCarData.clear()
        // 0x106: rpm 4660 (0x1234) little-endian at bytes 4-5, torque 0.
        LocalCarData.feed(ObdLinkProtocol.Frame(0x106, hex("0000000034120000")), 10_000)
        val (v, json) = LocalCarData.json(-1, 10_100)!!
        assertEquals(4660, JSONObject(json).getInt("rpm"))
        assertNull("nothing new", LocalCarData.json(v, 10_200))
        LocalCarData.feed(ObdLinkProtocol.Frame(0x256, hex("0000e803")), 10_300)
        val later = JSONObject(LocalCarData.json(v, 10_000 + LocalCarData.FRESH_MS + 1)!!.second)
        assertFalse("rpm older than 3 s is dropped", later.has("rpm"))
        assertTrue(later.has("speedShown"))
    }

    /** AUTO del voicebox. EPAS_eacStatus = 2 (byte 6, bits 5-7) → steerAuto con su edad para script.js. */
    @Test
    fun steerAutoGoesWithItsAge() {
        LocalCarData.clear()
        LocalCarData.feedPanda(ObdLinkProtocol.Frame(0x370, hex("0000000000004000")), 20_000)
        val o = JSONObject(LocalCarData.json(-1, 20_300)!!.second)
        assertTrue(o.getBoolean("steerAuto"))
        assertEquals(300, o.getInt("_steerAutoAgeMs"))
        LocalCarData.feedPanda(ObdLinkProtocol.Frame(0x370, hex("0000000000002000")), 20_400)
        val off = JSONObject(LocalCarData.json(-1, 20_400)!!.second)
        assertFalse(off.getBoolean("steerAuto"))
        assertEquals(0, off.getInt("_steerAutoAgeMs"))
    }

    @Test
    fun driverDoorFromThePandaIsDeliveredToThePage() {
        LocalCarData.clear()
        try {
            // Real GTW_carState frames recorded by the Panda on November 25.
            assertEquals(true, LocalCarData.feedPanda(ObdLinkProtocol.Frame(0x318, hex("9a1b0d1159174001")), 10_000))
            val (version, opened) = LocalCarData.json(-1, 10_001)!!
            assertTrue(JSONObject(opened).getBoolean("door"))

            assertEquals(false, LocalCarData.feedPanda(ObdLinkProtocol.Frame(0x318, hex("9a0b081119130000")), 10_020))
            assertNull(LocalCarData.feedPanda(ObdLinkProtocol.Frame(0x318, byteArrayOf(0)), 10_021))
            val (_, closed) = LocalCarData.json(version, 10_021)!!
            assertFalse(JSONObject(closed).getBoolean("door"))
        } finally {
            LocalCarData.clear()
        }
    }

    @Test
    fun measuresHowOftenRpmComes() {
        LocalCarData.clear()
        for (i in 0..10) LocalCarData.feed(ObdLinkProtocol.Frame(0x106, hex("0000000010000000")), 1_000L + i * 400)
        assertEquals(400.0, LocalCarData.rpmEveryMs!!, 1e-6)
    }
}
