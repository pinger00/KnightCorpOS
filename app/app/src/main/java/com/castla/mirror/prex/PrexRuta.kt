package com.castla.mirror.prex

/** 1.0.7: por dónde se llega a PREX. Primero el túnel (serverOrigin) y, si no responde, Tailscale (tailnetOrigin,
 *  `tailscale serve` del PC, solo dentro de la tailnet). Si no responde ninguno, la copia del móvil. */
object PrexRuta {
    /** Origen con el que se abrió la voicebox por última vez; vacío = aún no se ha elegido (se usa el túnel). */
    @Volatile var activo: String = ""

    fun candidatos(serverOrigin: String, tailnetOrigin: String): List<String> =
        listOf(serverOrigin, PrexUrl.normalize(tailnetOrigin).orEmpty()).filter { it.isNotEmpty() }.distinct()

    /** El primero que responde, en orden (puro, para tests). */
    fun elegir(candidatos: List<String>, responde: (String) -> Boolean): String? = candidatos.firstOrNull(responde)

    fun activoO(serverOrigin: String): String = activo.ifEmpty { serverOrigin }

    fun esTailnet(origin: String): Boolean = origin.substringAfter("://").substringBefore('/').substringBefore(':').endsWith(".ts.net")

    /** Cualquier respuesta HTTP (también 401/404) es que hay servidor; 5xx (530 de Cloudflare) o sin respuesta, no. */
    fun responde(origin: String): Boolean = try {
        val c = java.net.URL(origin).openConnection() as java.net.HttpURLConnection
        c.connectTimeout = 4000; c.readTimeout = 4000; c.instanceFollowRedirects = false
        try { c.responseCode in 200..499 } finally { c.disconnect() }
    } catch (_: Exception) { false }
}
