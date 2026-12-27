package com.castla.mirror.movil

import org.json.JSONArray
import org.json.JSONObject
import java.io.BufferedReader
import java.io.ByteArrayOutputStream
import java.io.Closeable
import java.io.IOException
import java.io.InputStream
import java.net.HttpURLConnection
import java.net.URL
import java.util.UUID

/** Un servicio de fuera ha contestado que no. [message] es lo que se enseña al conductor. */
class NubeError(val codigo: Int, mensaje: String) : Exception(mensaje)

/**
 * Las llamadas a OpenAI y ElevenLabs. Todo sale del móvil, con la clave de cada usuario; ni la página del voicebox ni
 * la del Tesla ven nunca una clave. Un fallo de red es una [IOException]; una respuesta de error, un [NubeError].
 */
class Nube(
    private val claveOpenAI: () -> String?,
    private val claveEleven: () -> String?,
    private val openai: String = OPENAI,
    private val eleven: String = ELEVEN,
    private val ia: Ia = Ia.OPENAI,
) {
    /** Quién oye y piensa. Groq (el gratis) y Grok (el de xAI) hablan el mismo idioma que OpenAI, con estos detalles. */
    enum class Ia(val nombre: String, val oido: String?, val texto: String, val idioma: String, val rutaOido: String = "/v1/audio/transcriptions") {
        OPENAI("OpenAI", MODELO_OIDO, MODELO_TEXTO, "languages[]"),
        GROQ("Groq", "whisper-large-v3", "openai/gpt-oss-120b", "language"),
        GROK("Grok", null, "grok-4.3", "language", "/v1/stt"),
    }

    // --- OpenAI --------------------------------------------------------------------------------------------------

    /** Gratis: solo pide la lista de modelos. */
    fun probarOpenAI() { leer(abrir("$openai/v1/models", bearer(), espera = 15_000), ia.nombre) }

    fun transcribir(audio: ByteArray, mime: String, idioma: String): String {
        fun pedir(conIdioma: Boolean): String {
            val m = Multiparte()
            ia.oido?.let { m.campo("model", it) }
            if (conIdioma) m.campo(ia.idioma, idioma)
            m.fichero("file", "voz." + extension(mime), mime.substringBefore(';').ifEmpty { "audio/webm" }, audio)
            val c = abrir("$openai${ia.rutaOido}", bearer(), m.tipo, m.cerrar())
            val t = JSONObject(leer(c, ia.nombre)).optString("text").trim()
            return if (ia == Ia.GROQ && INVENTADO.containsMatchIn(t)) "" else t
        }
        return try { pedir(true) } catch (e: NubeError) { if (e.codigo == 400) pedir(false) else throw e }
    }

    /** Los trozos de texto según llegan. Hay que cerrarlo: así se corta la petición si el conductor interrumpe. */
    fun charlar(mensajes: JSONArray, herramientas: JSONArray? = null): Trozos {
        if (herramientas != null) try { return charla(mensajes, herramientas) } catch (e: NubeError) { if (e.codigo != 400) throw e }
        return charla(mensajes, null)
    }

    private fun charla(mensajes: JSONArray, herramientas: JSONArray?): Trozos {
        val cuerpo = JSONObject().put("model", ia.texto).put("stream", true).put("messages", mensajes)
        // En Groq lo que piensa también cuenta para el máximo, y no hay que enseñarlo.
        if (ia == Ia.GROQ) cuerpo.put("reasoning_effort", "low").put("include_reasoning", false).put("max_completion_tokens", 2 * MAX_RESPUESTA)
        else cuerpo.put("reasoning_effort", "none").put("max_completion_tokens", MAX_RESPUESTA)
        if (herramientas != null) {
            cuerpo.put("tools", herramientas).put("tool_choice", "auto")
            if (ia == Ia.OPENAI) cuerpo.put("parallel_tool_calls", false)
        }
        val c = abrir("$openai/v1/chat/completions", bearer(), "application/json", cuerpo.toString().toByteArray())
        comprobar(c, ia.nombre)
        return Trozos(c)
    }

    /** La oferta WebRTC de la página se cambia por la respuesta de OpenAI: el audio va directo, la clave no. */
    fun sesionDirecta(oferta: String, sesion: JSONObject): String {
        val m = Multiparte()
        m.campo("sdp", oferta, "application/sdp")
        m.campo("session", sesion.toString(), "application/json")
        return leer(abrir("$openai/v1/realtime/calls", bearer(), m.tipo, m.cerrar()), "OpenAI")
    }

    // --- ElevenLabs ----------------------------------------------------------------------------------------------

    data class Saldo(val usados: Long, val limite: Long)
    data class Voz(val id: String, val nombre: String)

    fun saldoEleven(): Saldo {
        val j = JSONObject(leer(abrir("$eleven/v1/user/subscription", xi(), espera = 15_000), "ElevenLabs"))
        return Saldo(j.optLong("character_count"), j.optLong("character_limit"))
    }

    fun vocesEleven(): List<Voz> {
        val a = JSONObject(leer(abrir("$eleven/v1/voices", xi(), espera = 15_000), "ElevenLabs")).optJSONArray("voices") ?: JSONArray()
        return (0 until a.length()).mapNotNull { a.optJSONObject(it) }
            .filter { VOZ_ID.matches(it.optString("voice_id")) }.map { Voz(it.optString("voice_id"), it.optString("name")) }
    }

    /** Lo que importa es que hable: ver las voces y el saldo son permisos aparte. Decir «Sí.» gasta unos pocos créditos. */
    fun probarEleven(voz: String, modelo: String): Pair<List<Voz>, String> {
        val falta = ArrayList<String>()
        fun <T> aparte(que: String, f: () -> T): T? = try { f() } catch (e: NubeError) { if (e.codigo != 403) throw e; falta += que; null }
        val voces = aparte("ver tus voces", ::vocesEleven).orEmpty()
        val saldo = aparte("ver el saldo", ::saldoEleven)
        val con = voz.takeIf { VOZ_ID.matches(it) } ?: voces.firstOrNull()?.id
        if (con != null) hablarEleven("Sí.", con, modelo).use { it.read() }
        return voces to (if (con == null) "La clave entra, pero falta elegir una voz" else "La clave funciona y habla") + (saldo?.let { " · ${it.usados} de ${it.limite} créditos" } ?: "") +
            (if (falta.isEmpty()) "" else " · sin permiso para " + falta.joinToString(" ni "))
    }

    /** PCM de 16 bits, mono, a [RITMO_ELEVEN], según lo genera. */
    fun hablarEleven(texto: String, voz: String, modelo: String): InputStream {
        if (!VOZ_ID.matches(voz)) throw NubeError(400, "Falta elegir la voz de ElevenLabs")
        val cuerpo = JSONObject().put("text", texto).put("model_id", modelo)
            .put("voice_settings", JSONObject().put("stability", 0.75).put("similarity_boost", 0.75))
        val c = abrir("$eleven/v1/text-to-speech/$voz/stream?output_format=pcm_$RITMO_ELEVEN", xi(), "application/json",
            cuerpo.toString().toByteArray())
        comprobar(c, "ElevenLabs")
        return DeConexion(c)
    }

    // --- Lo común ------------------------------------------------------------------------------------------------

    private fun bearer() = "Authorization" to "Bearer " + (claveOpenAI() ?: throw NubeError(401, "Falta la clave de ${ia.nombre}"))
    private fun xi() = "xi-api-key" to (claveEleven() ?: throw NubeError(401, "Falta la clave de ElevenLabs"))

    private fun abrir(url: String, clave: Pair<String, String>, tipo: String? = null, cuerpo: ByteArray? = null, espera: Int = 45_000): HttpURLConnection {
        val c = URL(url).openConnection() as HttpURLConnection
        c.connectTimeout = 8_000
        c.readTimeout = espera
        c.instanceFollowRedirects = false        // una redirección se llevaría la clave a otro sitio
        c.setRequestProperty(clave.first, clave.second)
        try {
            if (cuerpo != null) {
                c.requestMethod = "POST"
                c.doOutput = true
                c.setRequestProperty("Content-Type", tipo)
                c.outputStream.use { it.write(cuerpo) }
            }
            c.responseCode
            return c
        } catch (e: IOException) {
            c.disconnect()
            throw e
        }
    }

    private fun comprobar(c: HttpURLConnection, quien: String) {
        if (c.responseCode in 200..299) return
        val texto = try { c.errorStream?.use { String(it.readNBytesCompat(20_000)) }.orEmpty() } catch (_: IOException) { "" }
        val codigo = c.responseCode
        c.disconnect()
        throw NubeError(if (SIN_PERMISO in texto) 403 else codigo, explicar(quien, codigo, texto))
    }

    private fun leer(c: HttpURLConnection, quien: String): String {
        comprobar(c, quien)
        return try { c.inputStream.use { String(it.readBytes()) } } finally { c.disconnect() }
    }

    /** El texto que va llegando de una charla. */
    class Trozos(private val c: HttpURLConnection) : Closeable, Iterator<String> {
        private val lineas: BufferedReader = c.inputStream.bufferedReader()
        private var siguiente: String? = null
        private var acabado = false
        private var nombre = ""
        private var argumentos = ""
        /** La herramienta que ha pedido el modelo, cuando ya ha acabado de hablar. */
        val herramienta: Pair<String, JSONObject>? get() = if (!acabado || nombre.isEmpty()) null
            else try { nombre to JSONObject(argumentos.ifBlank { "{}" }) } catch (_: org.json.JSONException) { null }

        override fun hasNext(): Boolean {
            while (siguiente == null && !acabado) {
                // Sin «[DONE]» la respuesta se ha cortado a medias: es un fallo de red, no un final.
                val l = lineas.readLine() ?: throw IOException("respuesta cortada")
                siguiente = trozoDe(l)
                herramientaDe(l)?.let { (n, a) -> nombre += n; argumentos += a }
                if (l.trim() == "data: [DONE]") acabado = true
            }
            return siguiente != null
        }

        override fun next(): String { if (!hasNext()) throw NoSuchElementException(); return siguiente!!.also { siguiente = null } }
        override fun close() { c.disconnect() }
    }

    private class DeConexion(private val c: HttpURLConnection) : InputStream() {
        private val e = c.inputStream
        override fun read() = e.read()
        override fun read(b: ByteArray, o: Int, l: Int) = e.read(b, o, l)
        override fun close() { c.disconnect() }
    }

    companion object {
        const val OPENAI = "https://api.openai.com"
        const val GROK = "https://api.grok.com"
        const val GROQ = "https://api.groq.com/openai"
        const val ELEVEN = "https://api.elevenlabs.io"
        const val MODELO_TEXTO = "gpt-6-luna"
        const val MODELO_OIDO = "gpt-transcribe"
        const val MODELO_DIRECTO = "gpt-realtime-2.1-mini"
        const val MODELO_DIRECTO_GRANDE = "gpt-realtime-2.1"
        const val ELEVEN_RAPIDO = "eleven_flash_v2_5"
        const val ELEVEN_CALIDAD = "eleven_multilingual_v2"
        const val RITMO_ELEVEN = 24_000
        private const val MAX_RESPUESTA = 600
        /** Lo que Whisper se inventa cuando solo hay ruido. */
        private val INVENTADO = Regex("amara\\.org|^\\W*(¡?gracias por ver (el|este) v[ií]deo|thank(s| you) for watching)\\W*$", RegexOption.IGNORE_CASE)
        val VOZ_ID = Regex("[A-Za-z0-9]{8,64}")

        /** De una línea «data: {…}» del streaming, el texto que trae; null si no trae. */
        fun trozoDe(linea: String): String? {
            val d = linea.removePrefix("data:").trim()
            if (!linea.startsWith("data:") || !d.startsWith("{")) return null
            val j = JSONObject(d)
            j.optJSONObject("error")?.let { throw NubeError(502, "La IA ha fallado: " + it.optString("message").take(120)) }
            val delta = j.optJSONArray("choices")?.optJSONObject(0)?.optJSONObject("delta") ?: return null
            return if (delta.isNull("content")) null else delta.optString("content").ifEmpty { null }
        }

        /** Un trozo de la llamada a una herramienta (la primera; no se admiten varias). */
        fun herramientaDe(linea: String): Pair<String, String>? {
            val d = linea.removePrefix("data:").trim()
            if (!linea.startsWith("data:") || !d.startsWith("{") || "tool_calls" !in d) return null
            val t = JSONObject(d).optJSONArray("choices")?.optJSONObject(0)?.optJSONObject("delta")?.optJSONArray("tool_calls")?.optJSONObject(0) ?: return null
            if (t.optInt("index") != 0) return null
            val f = t.optJSONObject("function") ?: return null
            fun s(k: String) = if (f.isNull(k)) "" else f.optString(k)
            return s("name") to s("arguments")
        }

        private const val SIN_PERMISO = "missing_permission"
        private val CUAL = Regex("""missing the permissions? ([a-z_]+)""")

        /** Un motivo que se entienda en vez de «HTTP 429». ElevenLabs da 401 tanto por clave mala como por falta de permiso. */
        fun explicar(quien: String, codigo: Int, cuerpo: String): String = when {
            SIN_PERMISO in cuerpo -> "$quien: a la clave le falta el permiso " + when (val c = CUAL.find(cuerpo)?.groupValues?.get(1)) {
                "text_to_speech" -> "«Texto a voz»"; "voices_read" -> "«Voces: leer»"; "user_read" -> "«Usuario: leer»"; null -> "necesario"; else -> c }
            "paid_plan_required" in cuerpo || "payment_required" in cuerpo -> "$quien: esa voz necesita un plan de pago"
            "detected_unusual_activity" in cuerpo -> "$quien ha bloqueado el uso gratuito desde esta red"
            "insufficient_quota" in cuerpo || "quota_exceeded" in cuerpo || codigo == 402 -> "$quien: no queda saldo"
            codigo == 401 -> "$quien no acepta la clave"
            codigo == 403 -> "$quien: la clave no tiene permiso para esto"
            codigo == 404 -> "$quien no encuentra el modelo o la voz"
            quien == "Groq" && (codigo == 429 || codigo == 413) -> "Groq: se ha acabado lo gratis por ahora"
            codigo == 429 -> "$quien va saturado, espera un momento"
            codigo >= 500 -> "$quien tiene problemas ahora mismo"
            else -> "$quien ha rechazado la petición ($codigo)"
        }

        private fun extension(mime: String) = when {
            "mp4" in mime -> "mp4"
            "ogg" in mime -> "ogg"
            "wav" in mime -> "wav"
            else -> "webm"
        }

        private fun InputStream.readNBytesCompat(n: Int): ByteArray {
            val s = ByteArrayOutputStream(); val b = ByteArray(4096)
            while (s.size() < n) { val k = read(b, 0, minOf(b.size, n - s.size())); if (k < 0) break; s.write(b, 0, k) }
            return s.toByteArray()
        }
    }
}

/** multipart/form-data. [campo] sin nombre de fichero, como lo pide /v1/realtime/calls. */
internal class Multiparte {
    private val limite = "----movil" + UUID.randomUUID().toString().replace("-", "")
    private val s = ByteArrayOutputStream()
    val tipo = "multipart/form-data; boundary=$limite"
    private fun t(x: String) = s.write(x.toByteArray())
    fun campo(nombre: String, valor: String, tipo: String? = null) {
        t("--$limite\r\nContent-Disposition: form-data; name=\"$nombre\"\r\n")
        if (tipo != null) t("Content-Type: $tipo\r\n")
        t("\r\n"); t(valor); t("\r\n")
    }
    fun fichero(nombre: String, fichero: String, tipo: String, datos: ByteArray) {
        t("--$limite\r\nContent-Disposition: form-data; name=\"$nombre\"; filename=\"$fichero\"\r\nContent-Type: $tipo\r\n\r\n")
        s.write(datos); t("\r\n")
    }
    fun cerrar(): ByteArray { t("--$limite--\r\n"); return s.toByteArray() }
}
