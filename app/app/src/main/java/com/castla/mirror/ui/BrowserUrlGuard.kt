package com.castla.mirror.ui

import java.net.URI

/** El navegador para el Tesla (WebBrowserActivity / SplitWebBrowserActivity) está exportado porque Shizuku lo abre como
 *  shell, así que cualquier app del móvil puede abrirlo con la URL que quiera. Solo http(s) a sitios de fuera: nunca
 *  file:/content:/javascript:, ni el propio móvil, ni PREX (comparte cookies con la voicebox). */
object BrowserUrlGuard {
    const val DEFAULT = "https://m.youtube.com"

    fun safe(url: String?, prexOrigins: List<String>): String {
        val u = try { URI(url?.trim().orEmpty()) } catch (_: Exception) { return DEFAULT }
        val scheme = u.scheme?.lowercase() ?: return DEFAULT
        val host = u.host?.lowercase()?.trimEnd('.') ?: return DEFAULT
        if (scheme != "http" && scheme != "https") return DEFAULT
        if (u.rawUserInfo != null) return DEFAULT
        if (host == "localhost" || host.endsWith(".localhost") || host.endsWith(".ts.net")) return DEFAULT
        // Direcciones IP: nada de IPv6 literal ni formas raras de IPv4 (2130706433, 0x7f.1, 0177.0.0.1 = 127.0.0.1 para
        // Chromium); de las IPv4 normales, fuera el propio móvil y la red local.
        if (host.startsWith("[") || ':' in host) return DEFAULT
        // Chromium trata el nombre como IPv4 si su última parte es un número (decimal, octal o 0x…); ningún dominio acaba así.
        if (Regex("^(0x[0-9a-f]*|[0-9]+)$").matches(host.substringAfterLast('.'))) {
            val partes = host.split('.')
            if (partes.size != 4 || partes.any { it.isEmpty() || !it.all(Char::isDigit) || (it.length > 1 && it[0] == '0') || (it.toIntOrNull() ?: 999) > 255 })
                return DEFAULT
            val (a, b) = partes[0].toInt() to partes[1].toInt()
            if (a == 127 || a == 0 || a == 10 || (a == 192 && b == 168) || (a == 172 && b in 16..31) || (a == 169 && b == 254) ||
                (a == 100 && b in 64..127)) return DEFAULT
        }
        val prexHosts = prexOrigins.mapNotNull { o -> try { URI(o).host?.lowercase() } catch (_: Exception) { null } }
        if (host in prexHosts) return DEFAULT
        return url!!.trim()
    }
}
