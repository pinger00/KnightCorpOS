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

/** «Sigue a NAP»: PrexPilot's NapSombra record (PXM1 id 0xFFFE) reaches the dashboard, and only while fresh. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = android.app.Application::class)
class NapShadowTest {
    // As PrexPilot's NapSombra.shareRecord writes it: NAP -12.3°, EPAS 4.5°, at the limit, no indicator.
    private val packet = byteArrayOf('P'.code.toByte(), 'X'.code.toByte(), 'M'.code.toByte(), '1'.code.toByte(),
        0xFF.toByte(), 0xFE.toByte(), 6, 0xFF.toByte(), 0x85.toByte(), 0x00, 0x2D, 1, 0)

    @Test
    fun parsesTheRecordEvenThoughItIsNotACanId() {
        val f = PandaMotorReceiver.parse(packet, packet.size)
        assertNotNull(f)
        assertEquals(1, f!!.size)
        assertEquals(PandaMotorReceiver.NAP_ID, f[0].id)
    }

    @Test
    fun feedsTheDashboardWhileFresh() {
        LocalCarData.clear()
        val f = PandaMotorReceiver.parse(packet, packet.size)!![0]
        LocalCarData.feedNap(f.data, 1000)
        val o = JSONObject(LocalCarData.json(-1, 1200)!!.second)
        assertEquals(-12.3, o.getDouble("napPedido"), 1e-9)
        assertEquals(4.5, o.getDouble("napVolante"), 1e-9)
        assertTrue(o.getBoolean("napTope"))
        assertFalse(o.getBoolean("napBlink"))
        LocalCarData.feedPanda(ObdLinkProtocol.Frame(0x155, ByteArray(8)), 1700)   // something else changes later
        val later = JSONObject(LocalCarData.json(-1, 1700)!!.second)
        assertFalse("NAP older than 0.5 s must not reach the page", later.has("napPedido"))
        LocalCarData.clear()
    }

    @Test
    fun aWrongLengthIsNotTaken() {
        val bad = packet.copyOf(); bad[6] = 5
        val f = PandaMotorReceiver.parse(bad.copyOf(12), 12)
        assertTrue(f == null || f.none { it.id == PandaMotorReceiver.NAP_ID })
    }
}
