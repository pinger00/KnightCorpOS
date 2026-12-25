package com.castla.mirror.prex

import android.util.Log
import java.io.DataInputStream
import java.io.InputStream
import java.net.Inet4Address
import java.net.InetSocketAddress
import java.net.ServerSocket
import java.util.Base64

/**
 * «Mirada» de PrexPilot: cuando NAP se suelta sin que el conductor lo pida, el P30 manda aquí (TCP 47110, por el
 * punto de acceso) la foto que vio el modelo y su estado; se sube a PREX (POST /api/mirada), que la mira con Gemma y
 * dice la causa por el voicebox. Solo se acepta de la red local; foto ≤ 400 KB.
 * */
class MiradaRelay(
    private val origin: () -> String,
    private val token: String,
    private val post: (url: String, token: String, body: String) -> Int = { u, t, b -> SalpicaderoUplink.httpPostLargo(u, t, b) },
) {
    @Volatile private var server: ServerSocket? = null
    @Volatile var recibidas = 0; private set
    @Volatile var subidas = 0; private set

    fun start() {
        if (server != null) return
        val s = try { ServerSocket().apply { reuseAddress = true; bind(InetSocketAddress(PORT)) } }
        catch (e: Exception) { Log.w(TAG, "No se puede escuchar el puerto $PORT: ${e.message}"); return }
        server = s
        Thread({
            while (server === s) {
                try {
                    s.accept().use { c ->
                        val from = c.inetAddress
                        if (from !is Inet4Address || !(from.isSiteLocalAddress || from.isLoopbackAddress)) return@use
                        c.soTimeout = 5000
                        val body = leer(c.getInputStream()) ?: return@use
                        recibidas++
                        Thread({
                            val code = try { post(origin().trimEnd('/') + PATH, token, body) } catch (e: Exception) { Log.w(TAG, "Mirada sin subir: ${e.message}"); -1 }
                            if (code in 200..299) subidas++ else Log.w(TAG, "Mirada: PREX respondió $code")
                        }, "prex-mirada-sube").apply { isDaemon = true }.start()
                    }
                } catch (e: Exception) { if (server !== s) break }
            }
        }, "prex-mirada").apply { isDaemon = true }.start()
    }

    fun stop() { val s = server; server = null; try { s?.close() } catch (_: Exception) {} }

    companion object {
        private const val TAG = "MiradaRelay"
        const val PORT = 47110
        const val PATH = "/api/mirada"
        const val MAX_ESTADO = 64 * 1024
        const val MAX_FOTO = 400_000

        /** «PXM1» + int + estado JSON + int + JPEG → cuerpo para PREX, o null si no es una mirada válida. */
        fun leer(input: InputStream): String? {
            val d = DataInputStream(input)
            val magic = ByteArray(4); d.readFully(magic)
            if (String(magic, Charsets.US_ASCII) != "PXM1") return null
            val ne = d.readInt(); if (ne !in 2..MAX_ESTADO) return null
            val e = ByteArray(ne); d.readFully(e)
            val nf = d.readInt(); if (nf !in 4..MAX_FOTO) return null
            val f = ByteArray(nf); d.readFully(f)
            if (f[0] != 0xFF.toByte() || f[1] != 0xD8.toByte()) return null
            val estado = String(e, Charsets.UTF_8).trim()
            if (!estado.startsWith("{") || !estado.endsWith("}")) return null
            return "{\"estado\":$estado,\"foto\":\"${Base64.getEncoder().encodeToString(f)}\"}"
        }
    }
}
