package com.castla.mirror.ui

import java.net.URI
import java.net.URLDecoder

/** Keep public mirroring separate from LAN and the private PREX web app. */
object TeslaRemoteUrl {
    fun browserUrl(rawUrl: String, mcu2Mode: Boolean, localUrl: String): String? {
        if (rawUrl.isBlank()) return if (mcu2Mode) null else localUrl.ifBlank { null }
        return if (mcu2Mode) forTesla(rawUrl) else PrexServerUrl.normalize(rawUrl)
    }

    fun forTesla(rawUrl: String): String? {
        return try {
            val uri = URI(PrexServerUrl.normalize(rawUrl) ?: return null)
            val query = uri.rawQuery.orEmpty().split('&')
                .filter { it.isNotBlank() && !URLDecoder.decode(it.substringBefore('='), "UTF-8").equals("profile", ignoreCase = true) }
                .toMutableList()
                .apply { add("profile=tesla-mcu2") }
                .joinToString("&")
            // raw components already contain escapes; the multi-argument URI constructor
            // would turn %20 into %2520 and break paths or signed relay parameters.
            (uri.scheme + "://" + uri.rawAuthority + uri.rawPath.ifEmpty { "/" } + "?" + query +
                (uri.rawFragment?.let { "#" + it } ?: ""))
        } catch (_: Exception) {
            null
        }
    }
}
