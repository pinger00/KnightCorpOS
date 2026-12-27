package com.castla.mirror.movil

import com.castla.mirror.prex.PrexUrl
import java.io.IOException
import java.io.InputStream
import java.net.HttpURLConnection
import java.net.SocketTimeoutException
import java.net.URL

/** El PC no contesta (apagado, sin red, túnel caído): se tira de la alternativa. */
class PcCaido(motivo: String) : IOException(motivo)

/** El KnightCorp OS de casa, si lo hay. Se habla con él con el token del emparejamiento, como hace la app normal. */
class Pc(private val origen: () -> String?, private val token: () -> String?, private val ahora: () -> Long = System::currentTimeMillis) {
    @Volatile private var caidoHasta = 0L
    val hay: Boolean get() = origen() != null && token() != null

    /** La respuesta tal cual; hay que cerrarla. Lanza [PcCaido] si el PC no contesta y [NubeError] si contesta mal. */
    fun pedir(metodo: String, ruta: String, tipo: String? = null, cuerpo: ByteArray? = null, cab: Map<String, String> = emptyMap(),
              espera: Int = 60_000): Respuesta {
        val o = origen()?.takeIf { PrexUrl.normalize(it) == it } ?: throw PcCaido("sin PC")
        val t = token() ?: throw PcCaido("sin emparejar")
        // Tras un fallo no se vuelve a esperar por él en cada frase.
        if (ahora() < caidoHasta) throw PcCaido("sin respuesta hace un momento")
        val c = URL(o + ruta).openConnection() as HttpURLConnection
        c.connectTimeout = 3_000; c.readTimeout = espera; c.instanceFollowRedirects = false
        c.requestMethod = metodo
        for ((k, v) in cab) c.setRequestProperty(k, v)
        c.setRequestProperty("Authorization", "Bearer $t")
        if (cuerpo != null) { c.doOutput = true; tipo?.let { c.setRequestProperty("Content-Type", it) } }
        try { c.connect() } catch (e: IOException) { c.disconnect(); throw caido(e.javaClass.simpleName) }
        try {
            if (cuerpo != null) c.outputStream.use { it.write(cuerpo) }
            val codigo = c.responseCode
            // 520–530, o 502–504 sin JSON: contesta el túnel, no el PC. Con JSON es el PC, al que le falta una pieza (Guardián, la voz…).
            if (codigo in 520..530 || codigo in 502..504 && c.contentType?.startsWith("application/json") != true) { c.disconnect(); throw caido("túnel $codigo") }
            if (codigo == 401) { c.disconnect(); throw NubeError(401, "Tu PC ya no reconoce este móvil: vuelve a enlazarlo") }
            return Respuesta(c, codigo)
        } catch (e: PcCaido) { throw e
        } catch (e: SocketTimeoutException) {
            // La tiene y tarda: no se le repite a nadie.
            c.disconnect(); throw NubeError(504, "Tu PC tarda demasiado en contestar")
        } catch (e: IOException) { c.disconnect(); throw caido(e.javaClass.simpleName) }   // cuelga sin decir nada: un puente sin nadie detrás
    }

    private fun caido(m: String): PcCaido { caidoHasta = ahora() + DESCANSO_MS; return PcCaido(m) }
    fun olvidarFallo() { caidoHasta = 0 }

    class Respuesta(private val c: HttpURLConnection, val codigo: Int) : InputStream() {
        private val e: InputStream = (if (codigo >= 400) c.errorStream else c.inputStream) ?: ByteArray(0).inputStream()
        val tipo: String get() = c.contentType ?: "application/octet-stream"
        fun cabecera(n: String): String? = c.getHeaderField(n)
        override fun read() = e.read()
        override fun read(b: ByteArray, o: Int, l: Int) = e.read(b, o, l)
        override fun close() = c.disconnect()
    }

    private companion object { const val DESCANSO_MS = 20_000L }
}
