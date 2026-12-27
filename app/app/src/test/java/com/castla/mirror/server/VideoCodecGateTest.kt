package com.castla.mirror.server

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class VideoCodecGateTest {
    private val jpeg = byteArrayOf(0xff.toByte(), 0xd8.toByte(), 0xff.toByte(), 0xe0.toByte())
    private val h264 = byteArrayOf(0, 0, 0, 1, 0x65)

    @Test
    fun `default stream continues accepting H264 configuration and frames`() {
        val gate = VideoCodecGate()
        assertTrue(gate.allowsCodecConfig())
        assertTrue(gate.allowsFrame(h264))
        assertTrue(gate.allowsFrame(ByteArray(8) + h264))
    }

    @Test
    fun `MJPEG selection immediately blocks stale H264 while rebuild is pending`() {
        val gate = VideoCodecGate()
        gate.requestMode("mjpeg")
        assertFalse(gate.allowsCodecConfig())
        assertFalse(gate.allowsFrame(h264))
        assertFalse(gate.allowsFrame(ByteArray(8) + h264))
        assertTrue(gate.allowsFrame(jpeg))
    }

    @Test
    fun `short or malformed payloads are not sent to MJPEG decoders`() {
        val gate = VideoCodecGate()
        gate.requestMode("mjpeg")
        assertFalse(gate.allowsFrame(byteArrayOf()))
        assertFalse(gate.allowsFrame(byteArrayOf(0xff.toByte())))
        assertFalse(gate.allowsFrame(byteArrayOf(0xff.toByte(), 0)))
        assertFalse(gate.allowsFrame(byteArrayOf(0, 0xd8.toByte())))
    }

    @Test
    fun `unsupported reverse transitions cannot reenable H264 output`() {
        val gate = VideoCodecGate()
        gate.requestMode("h264")
        assertTrue(gate.allowsCodecConfig())
        gate.requestMode("mjpeg")
        gate.requestMode("mjpeg")
        gate.requestMode("h264")
        gate.requestMode("av1")
        assertFalse(gate.allowsCodecConfig())
        assertFalse(gate.allowsFrame(h264))
        assertTrue(gate.allowsFrame(jpeg))
    }
}
