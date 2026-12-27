package com.castla.mirror.prex

import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.net.DatagramPacket
import java.net.DatagramSocket
import java.net.InetAddress

/** The panda's chassis frames go on to PREX's server (POST /api/salpicadero/fuente/can), and the belts (0x201 SDM1) are
 *  decoded. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = android.app.Application::class)
class PandaToServerTest {
    private fun hex(s: String) = ByteArray(s.length / 2) { s.substring(2 * it, 2 * it + 2).toInt(16).toByte() }

    @Test
    fun beltsAsThe6DecemberTripsSentThem() {
        val c = ChassisCan()
        assertEquals(mapOf("beltDriver" to true, "beltPassenger" to false), c.feed(0x201, hex("10000012ff")))
        assertEquals(mapOf("beltDriver" to true, "beltPassenger" to true), c.feed(0x201, hex("1400000000")))
        assertEquals(mapOf("beltDriver" to false, "beltPassenger" to false), c.feed(0x201, hex("0000000000")))
        assertEquals(emptyMap<String, Any?>(), c.feed(0x201, hex("3c00000000")))
        assertTrue(0x201 in ChassisCan.IDS)
    }

    @Test
    fun receivedFramesAreForwardedToTheServer() {
        val port = DatagramSocket(0).use { it.localPort }
        val receiver = PandaMotorReceiver(port)
        val frames = LatestFrames()
        receiver.forward = frames
        val posts = mutableListOf<String>()
        val up = SalpicaderoUplink("https://prex.example", "t", frames, SalpicaderoUplink.CAN_PATH,
            post = { url, _, b -> posts.add("$url $b"); 200 }, warn = {})
        try {
            receiver.start()
            val bytes = "PXM1".toByteArray() + byteArrayOf(0x02, 0x01, 5) + hex("1400000000") +
                byteArrayOf(0xFF.toByte(), 0xFE.toByte(), 6) + hex("000000000000")   // NAP's own record: not forwarded
            DatagramSocket().use { it.send(DatagramPacket(bytes, bytes.size, InetAddress.getByName("127.0.0.1"), port)) }
            val until = System.currentTimeMillis() + 3000
            while (System.currentTimeMillis() < until && !up.once()) Thread.sleep(20)
            assertEquals(1, posts.size)
            assertTrue(posts[0], posts[0].startsWith("https://prex.example/api/salpicadero/fuente/can "))
            assertTrue(posts[0], posts[0].contains(",513,\"1400000000\"]"))
            assertFalse(posts[0], posts[0].contains("65534"))
        } finally { receiver.stop() }
    }
}
