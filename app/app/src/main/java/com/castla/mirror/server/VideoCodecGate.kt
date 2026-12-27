package com.castla.mirror.server

/** Suppresses the old H.264 encoder while an accepted MJPEG switch rebuilds it. */
class VideoCodecGate {
    @Volatile
    private var mjpegRequested = false

    fun requestMode(mode: String) {
        // The service supports a one-way H.264 -> MJPEG transition per session.
        if (mode == "mjpeg") mjpegRequested = true
    }

    fun allowsCodecConfig(): Boolean = !mjpegRequested

    fun allowsFrame(data: ByteArray): Boolean {
        // JpegEncoder passes the raw JPEG before MirrorServer adds its header.
        return !mjpegRequested || (data.size >= 2 &&
            data[0] == 0xff.toByte() && data[1] == 0xd8.toByte())
    }
}
