package com.castla.mirror.prex

import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.net.DatagramPacket
import java.net.DatagramSocket
import java.net.InetAddress
import java.util.concurrent.TimeUnit

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = android.app.Application::class)
class PandaMotorReceiverTest {
    private fun hex(s: String) = ByteArray(s.length / 2) { s.substring(2 * it, 2 * it + 2).toInt(16).toByte() }

    /** Real frames from the driver's panda, trip (can/2026-11-22_20-21-01.csv), as PrexPilot's MotorShare packs them. */
    private val f108 = hex("10c21702d40234fc")
    private val f118 = hex("0020f12187d0")
    private val packet = "PXM1".toByteArray() + byteArrayOf(0x01, 0x08, 8) + f108 + byteArrayOf(0x01, 0x18, 6) + f118

    @Test
    fun listensOnTheConfiguredPortAndReceivesDoorChanges() {
        val port = DatagramSocket(0).use { it.localPort }
        val receiver = PandaMotorReceiver(port)
        LocalCarData.clear()
        try {
            receiver.start()
            assertTrue(receiver.startError, receiver.listening)
            DatagramSocket().use { sender ->
                val loopback = InetAddress.getByName("127.0.0.1")
                val doorFrames = listOf(
                    true to "9a1b0d1159174001",
                    false to "9a0b081119130000"
                )
                for ((open, frame) in doorFrames) {
                    val bytes = "PXM1".toByteArray() + byteArrayOf(0x03, 0x18, 8) + hex(frame)
                    sender.send(DatagramPacket(bytes, bytes.size, loopback, port))
                    val deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(2)
                    while (receiver.reception.door?.open != open && System.nanoTime() < deadline) {
                        Thread.sleep(5)
                    }
                    assertEquals(open, receiver.reception.door?.open)
                }
            }
            assertEquals(2L, receiver.reception.packets)
        } finally {
            receiver.stop()
            LocalCarData.clear()
        }
    }

    @Test
    fun parsesMotorSharePacketWithTheChassisIds() {
        val fs = PandaMotorReceiver.parse(packet, packet.size)!!
        assertEquals(listOf(0x108, 0x118), fs.map { it.id })
        assertArrayEquals(f108, fs[0].data)
        assertArrayEquals(f118, fs[1].data)
    }

    @Test
    fun decodesLikeTheDbc() {
        // opendbc tesla_can.dbc: DI_motorRPM 32|16 signed = 0x02D4 = 724; DI_pedalPos 48|8 x0.4 = 0x34 → 20.8 %;
        // DI_torqueMotor 16|13 x0.25 = 0x217 → 133.75 Nm; DI_gear 12|3 = 2 → R.
        LocalCarData.clear()
        for (f in PandaMotorReceiver.parse(packet, packet.size)!!) LocalCarData.feedPanda(f, 1000)
        val o = JSONObject(LocalCarData.json(-1, 1000)!!.second)
        assertEquals(724, o.getInt("rpm"))
        assertEquals(20.8, o.getDouble("pedal"), 1e-9)
        assertEquals(134, o.getInt("torque"))
        assertEquals("R", o.getString("gear"))
    }

    @Test
    fun speedometerFromThePandaWinsOverTheObd() {
        // Real DI_state (0x368) trip shape: DI_analogSpeed raw 0x3A9 = 937 -> 93.7 km/h.
        LocalCarData.clear()
        val p = "PXM1".toByteArray() + byteArrayOf(0x03, 0x68, 8) + hex("0000a90300000000")
        val fs = PandaMotorReceiver.parse(p, p.size)!!
        assertEquals(listOf(0x368), fs.map { it.id })
        LocalCarData.feedPanda(fs[0], 1000)
        assertEquals(93.7, JSONObject(LocalCarData.json(-1, 1000)!!.second).getDouble("speedShown"), 1e-9)
        LocalCarData.feed(ObdLinkProtocol.Frame(0x256, hex("0000e883")), 1200)       // OBD: 100.0 km/h, skipped
        assertEquals(93.7, JSONObject(LocalCarData.json(-1, 1200)!!.second).getDouble("speedShown"), 1e-9)
        LocalCarData.feed(ObdLinkProtocol.Frame(0x256, hex("0000e883")), 2100)       // panda silent 1.1 s
        assertEquals(100.0, JSONObject(LocalCarData.json(-1, 2100)!!.second).getDouble("speedShown"), 1e-9)
    }

    @Test
    fun saysWhereTheMotorComesFrom() {
        // The dashboard's status line shows «MOTOR: PANDA 20/S» or «MOTOR: OBD 1/S».
        LocalCarData.clear()
        val f = PandaMotorReceiver.parse(packet, packet.size)!![0]
        for (i in 0..20) LocalCarData.feedPanda(f, 1000L + 50 * i)
        val p = JSONObject(LocalCarData.json(-1, 2000)!!.second)
        assertEquals("panda", p.getString("motorFuente"))
        assertEquals(20.0, p.getDouble("motorHz"), 0.01)
        LocalCarData.clear()
        LocalCarData.feed(ObdLinkProtocol.Frame(0x106, hex("00000000d4020000")), 5000)
        LocalCarData.feed(ObdLinkProtocol.Frame(0x106, hex("00000000d5020000")), 6000)
        val o = JSONObject(LocalCarData.json(-1, 6000)!!.second)
        assertEquals("obd", o.getString("motorFuente"))
        assertEquals(1.0, o.getDouble("motorHz"), 0.01)
        assertFalse("stale: no claim", JSONObject(LocalCarData.json(-1, 6000 + LocalCarData.FRESH_MS + 1)!!.second).has("motorFuente"))
    }

    @Test
    fun rejectsOtherPackets() {
        assertNull(PandaMotorReceiver.parse("HOLA".toByteArray(), 4))
        assertNull(PandaMotorReceiver.parse(packet, packet.size - 1))         // cut short
        val other = "PXM1".toByteArray() + byteArrayOf(0x07, 0xFF.toByte(), 1, 5)   // an id it does not take
        assertEquals(0, PandaMotorReceiver.parse(other, other.size)!!.size)
    }

    @Test
    fun pandaWinsOverTheObdWhileFresh() {
        LocalCarData.clear()
        val obd = ObdLinkProtocol.Frame(0x106, hex("0000000064000000"))      // OBD says 100 rpm
        val panda = ObdLinkProtocol.Frame(0x108, hex("00000000d4020000"))    // panda (DI_torque1) says 724 rpm
        LocalCarData.feedPanda(panda, 1000)
        LocalCarData.feed(obd, 1500)
        assertEquals(724, JSONObject(LocalCarData.json(-1, 1500)!!.second).getInt("rpm"))
        LocalCarData.feed(obd, 2100)                                          // panda silent 1.1 s: OBD again
        assertEquals(100, JSONObject(LocalCarData.json(-1, 2100)!!.second).getInt("rpm"))
        // Other OBD ids are never blocked.
        LocalCarData.feedPanda(panda, 3000)
        LocalCarData.feed(ObdLinkProtocol.Frame(0x302, hex("0000000000000000")), 3100)
    }

    @Test
    fun distanciaSoloDeUnoATresYConPrexPilotOido() {
        // 2.23: «PREX, distancia corta/media/larga» = 1..3; sin PrexPilot oído (ni receptor) no se manda nada.
        val antes = PandaMotorReceiver.current
        PandaMotorReceiver.current = null
        try {
            assertFalse(PandaMotorReceiver.distancia(2))
            val r = PandaMotorReceiver(0)
            assertFalse("nivel 0", r.distancia(0))
            assertFalse("nivel 4", r.distancia(4))
            assertFalse("sin P30 oído", r.distancia(2))
        } finally { PandaMotorReceiver.current = antes }
    }
}
