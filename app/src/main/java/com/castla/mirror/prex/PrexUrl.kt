package com.castla.mirror.prex

import java.net.URI

/** Validates the PREX server address typed by the user and reduces it to an origin. */
object PrexUrl {
    private val LOOPBACK_HOSTS = setOf("localhost", "127.0.0.1", "[::1]", "::1")

    /**
     * Returns `scheme://host[:port]` or null. HTTPS is required except for loopback
     * (an `adb reverse` during tests): the voicebox needs a secure context for the
     * microphone and the session cookie must never travel in clear over a network.
     */
    fun normalize(input: String): String? {
        val trimmed = input.trim().trimEnd('/')
        if (trimmed.isEmpty() || trimmed.any { it.isWhitespace() }) return null
        val withScheme = if ("://" in trimmed) trimmed else "https://$trimmed"
        val uri = try { URI(withScheme) } catch (_: Exception) { return null }
        val scheme = uri.scheme?.lowercase() ?: return null
        val host = uri.host?.lowercase() ?: return null
        if (uri.rawUserInfo != null) return null
        if (!uri.rawPath.isNullOrEmpty() && uri.rawPath != "/") return null
        if (uri.rawQuery != null || uri.rawFragment != null) return null
        val loopback = host in LOOPBACK_HOSTS
        when (scheme) {
            "https" -> Unit
            "http" -> if (!loopback) return null
            else -> return null
        }
        val port = uri.port
        val defaultPort = if (scheme == "https") 443 else 80
        val authority = if (port == -1 || port == defaultPort) uri.host.lowercase() else "${uri.host.lowercase()}:$port"
        return "$scheme://$authority"
    }

    /** Address of the phone's existing mirror server on a private IPv4 Wi-Fi network. */
    fun localMirror(ip: String, port: Int): String? {
        if (port !in 1024..65535) return null
        val octets = ip.split('.').map { it.toIntOrNull()?.takeIf { n -> n in 0..255 && it == n.toString() } }
        if (octets.size != 4 || octets.any { it == null }) return null
        val privateAddress = octets[0] == 10 ||
            (octets[0] == 172 && (octets[1] ?: 0) in 16..31) ||
            (octets[0] == 192 && octets[1] == 168)
        return if (privateAddress) "http://$ip:$port/" else null
    }

    /** True when [url] belongs to [origin]; used to keep the WebView on the PREX server. */
    fun sameOrigin(url: String?, origin: String): Boolean {
        if (url == null) return false
        val a = try { URI(url) } catch (_: Exception) { return false }
        val b = try { URI(origin) } catch (_: Exception) { return false }
        fun port(u: URI) = if (u.port != -1) u.port else if (u.scheme.equals("https", true)) 443 else 80
        return a.scheme.equals(b.scheme, true) && a.host.equals(b.host, true) && port(a) == port(b)
    }
}
