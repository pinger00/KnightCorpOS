package com.castla.mirror.ui

import java.net.URI

/** A portable private server URL, separate from the public mirroring endpoint. */
object PrexServerUrl {
    fun normalize(raw: String): String? = try {
        val uri = URI(raw.trim())
        if (!uri.scheme.equals("https", ignoreCase = true) || uri.host.isNullOrBlank() ||
            uri.rawUserInfo != null || (uri.port != -1 && uri.port !in 1..65535)) null
        else uri.toASCIIString()
    } catch (_: Exception) {
        null
    }
}
