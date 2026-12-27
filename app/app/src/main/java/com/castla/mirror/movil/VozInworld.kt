package com.castla.mirror.movil

import org.json.JSONException
import org.json.JSONObject
import java.io.BufferedReader
import java.io.IOException
import java.io.InputStream
import java.net.HttpURLConnection
import java.net.URL

/** Inworld: deja clonar unas pocas voces gratis. La clave es la suya en Base64, tal como la da su web. */
class VozInworld(private val clave: () -> String?, private val base: String = API) {
    /** Las propias primero, luego las que hablan español. */
    fun voces(): List<Nube.Voz> {
        val c = abrir("/voices/v1/voices?pageSize=1000", null)
        val a = try { JSONObject(c.inputStream.use { String(it.readBytes()) }).optJSONArray("voices") } finally { c.disconnect() } ?: return emptyList()
        return (0 until a.length()).mapNotNull { a.optJSONObject(it) }.filter { ID.matches(it.optString("voiceId")) }
            .sortedBy { if (it.optBoolean("owned") || it.optString("source") in PROPIAS) 0 else if (it.optString("languageCode").startsWith("es")) 1 else 2 }
            .map { Nube.Voz(it.optString("voiceId"), it.optString("displayName").ifEmpty { it.optString("voiceId") }) }
    }

    /** PCM de 16 bits, mono, a [RITMO], según lo genera. */
    fun hablar(texto: String, voz: String, idioma: String): InputStream {
        if (!ID.matches(voz)) throw NubeError(400, "Falta elegir la voz de Inworld")
        val c = abrir("/tts/v1/voice:stream", JSONObject().put("text", texto).put("voiceId", voz).put("modelId", MODELO).put("language", if (idioma == "en") "en-US" else "es-ES")
            .put("audioConfig", JSONObject().put("audioEncoding", "PCM").put("sampleRateHertz", RITMO)))
        val s = Lineas(c)
        // El primer trozo ya: si trae un error, que se sepa antes de empezar a sonar.
        try { if (!s.hay()) throw IOException("sin audio") } catch (e: Exception) { s.close(); throw e }
        return s
    }

    private fun abrir(ruta: String, cuerpo: JSONObject?): HttpURLConnection {
        val k = clave() ?: throw NubeError(401, "Falta la clave de Inworld")
        val c = URL(base + ruta).openConnection() as HttpURLConnection
        c.connectTimeout = 8_000; c.readTimeout = 20_000; c.instanceFollowRedirects = false
        c.setRequestProperty("Authorization", "Basic $k")
        try {
            if (cuerpo != null) {
                c.requestMethod = "POST"; c.doOutput = true; c.setRequestProperty("Content-Type", "application/json")
                c.outputStream.use { it.write(cuerpo.toString().toByteArray()) }
            }
            if (c.responseCode in 200..299) return c
            val t = c.errorStream?.use { String(it.readBytes()).take(20_000) }.orEmpty()
            throw NubeError(c.responseCode, Nube.explicar("Inworld", c.responseCode, t))
        } catch (e: Exception) { c.disconnect(); throw e }
    }

    /** Una línea JSON por trozo, con el audio en Base64. */
    private class Lineas(private val c: HttpURLConnection) : InputStream() {
        private val r: BufferedReader = c.inputStream.bufferedReader()
        private var b = ByteArray(0); private var i = 0
        fun hay(): Boolean {
            while (i >= b.size) {
                val l = r.readLine() ?: return false
                if (l.isBlank()) continue
                val j = try { JSONObject(l) } catch (_: JSONException) { throw IOException("respuesta rara") }
                j.optJSONObject("error")?.let { throw NubeError(502, "Inworld: " + it.optString("message").take(120)) }
                b = java.util.Base64.getDecoder().decode(j.optJSONObject("result")?.optString("audioContent").orEmpty()); i = 0
            }
            return true
        }
        private fun sigue() = try { hay() } catch (e: NubeError) { throw IOException(e.message) }
        override fun read(): Int = if (sigue()) b[i++].toInt() and 255 else -1
        override fun read(d: ByteArray, o: Int, l: Int): Int {
            if (l == 0) return 0
            if (!sigue()) return -1
            val n = minOf(l, b.size - i); System.arraycopy(b, i, d, o, n); i += n; return n
        }
        override fun close() { c.disconnect() }
    }

    companion object {
        const val API = "https://api.inworld.ai"
        const val MODELO = "inworld-tts-2"
        const val RITMO = 24_000
        private val PROPIAS = setOf("IVC", "TVD", "PVC")
        val ID = Regex("[\\p{L}\\p{N} _.:/-]{1,160}")
    }
}
