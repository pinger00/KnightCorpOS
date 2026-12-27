package com.castla.mirror.prex

import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/** PrexPilot 2.18.1: the adaptive cruise state (PXM1 id 0xFFFD) reaches the voicebox and the panels. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = android.app.Application::class)
class AccStateTest {
    // As PrexPilot's NapLoop.accRecord writes it: following (4), acts + fast, 110 set, 95 asked, car at 62 m doing 88.
    private val packet = byteArrayOf('P'.code.toByte(), 'X'.code.toByte(), 'M'.code.toByte(), '1'.code.toByte(),
        0xFF.toByte(), 0xFD.toByte(), 6, 4, 5, 110, 95, 62, 88)

    @Test
    fun parsesAndFeedsTheState() {
        LocalCarData.clear()
        val f = PandaMotorReceiver.parse(packet, packet.size)
        assertNotNull(f)
        assertEquals(PandaMotorReceiver.ACC_ID, f!![0].id)
        LocalCarData.feedAcc(f[0].data, 1000)
        val o = JSONObject(LocalCarData.json(-1, 1500)!!.second)
        assertEquals(4, o.getInt("accEstado"))
        assertTrue(o.getBoolean("accActua"))
        assertFalse(o.getBoolean("accBloqueado"))
        assertEquals(110, o.getInt("accMarcada"))
        assertEquals(95, o.getInt("accPedida"))
        assertEquals(62, o.getInt("accDist"))
        assertEquals(88, o.getInt("accDelante"))
        LocalCarData.clear()
    }

    @Test
    fun distanciaFromTheFlags() {
        // 2.23: bits 3–4 of the flags = distance 1 corta, 2 media, 3 larga; 0 (older PrexPilot) = unknown → null.
        LocalCarData.clear()
        val p = packet.copyOf(); p[8] = (5 or (3 shl 3)).toByte()
        LocalCarData.feedAcc(PandaMotorReceiver.parse(p, p.size)!![0].data, 1000)
        var o = JSONObject(LocalCarData.json(-1, 1200)!!.second)
        assertEquals(3, o.getInt("accDistancia"))
        assertTrue(o.getBoolean("accActua"))
        LocalCarData.feedAcc(PandaMotorReceiver.parse(packet, packet.size)!![0].data, 1300)
        o = JSONObject(LocalCarData.json(-1, 1400)!!.second)
        assertTrue(o.isNull("accDistancia"))
        LocalCarData.clear()
    }

    @Test
    fun noCarAheadIsNull() {
        LocalCarData.clear()
        val p = packet.copyOf(); p[11] = 0xFF.toByte(); p[12] = 0xFF.toByte(); p[7] = 3
        LocalCarData.feedAcc(PandaMotorReceiver.parse(p, p.size)!![0].data, 1000)
        val o = JSONObject(LocalCarData.json(-1, 1200)!!.second)
        assertEquals(3, o.getInt("accEstado"))
        assertTrue(o.isNull("accDist"))
        LocalCarData.clear()
    }

    @Test
    fun aWrongLengthIsNotTaken() {
        val bad = packet.copyOf(); bad[6] = 5
        val f = PandaMotorReceiver.parse(bad.copyOf(12), 12)
        assertTrue(f == null || f.none { it.id == PandaMotorReceiver.ACC_ID })
    }
}
