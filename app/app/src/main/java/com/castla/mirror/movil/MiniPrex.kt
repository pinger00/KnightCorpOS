package com.castla.mirror.movil

import android.content.Context
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import android.util.Log
import com.castla.mirror.prex.LocalVoicebox
import fi.iki.elonen.NanoHTTPD
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.io.IOException
import java.io.InputStream
import java.net.URLDecoder
import kotlin.math.roundToInt
import java.security.MessageDigest

/**
 * El PREX de bolsillo: contesta a la página del voicebox lo mismo que el servidor de casa, pero desde dentro del móvil.
 * Así la página, la proyección al Tesla, los perfiles y las interrupciones son los de siempre, sin tocarlos.
 *
 * Solo escucha en 127.0.0.1. Otra app del móvil podría llamar a esa puerta, así que todo exige la sesión que se abre
 * con el token guardado en el almacén cifrado; y no se aceptan peticiones que lleguen con otro nombre de servidor.
 */
class MiniPrex(
    puerto: Int,
    private val ajustes: Ajustes,
    private val nube: Nube,
    private val pc: Pc,
    val tessie: Tessie,
    /** Lo que la app lee ahora mismo del OBD o de PrexPilot. */
    private val directoDelCoche: () -> JSONObject?,
    private val vozMovil: Voz,
    private val personalidad: Personalidad,
    private val asset: (String) -> InputStream,
    private val hayRed: () -> Boolean,
    private val vozOpenAI: VozOpenAI,
    private val otras: Map<Sitio, Nube> = emptyMap(),
    private val inworld: VozInworld? = null,
) : NanoHTTPD("127.0.0.1", puerto) {

    /** Lo que necesita saber de los ajustes; aparte para poder probarlo sin Android. */
    interface Ajustes {
        val token: String
        val hayOpenAI: Boolean
        val hayGroq: Boolean get() = false
        val hayGrok: Boolean get() = false
        /** Dónde está cada pieza, ya sin lo que no se puede. */
        val reparto: Reparto
        val origenPc: String?
        val directoGrande: Boolean
        val elevenCalidad: Boolean
        val conductor: String
        val coche: String get() = ""
        val historia: String get() = ""
        fun vozInworld(perfil: String): String = ""
        /** El conductor ha encendido las órdenes al coche y hay clave de Tessie. */
        val ordenes: Boolean
        fun vozEleven(perfil: String): String
        fun contarPregunta(): Boolean
        fun contarSesion(): Boolean
        fun contarEleven(caracteres: Int)
    }

    /** Las nubes con clave, por orden de recambio. */
    private fun nubes() = listOfNotNull((Sitio.NUBE to nube).takeIf { ajustes.hayOpenAI }, otras[Sitio.GROQ]?.takeIf { ajustes.hayGroq }?.let { Sitio.GROQ to it },
        otras[Sitio.GROK]?.takeIf { ajustes.hayGrok }?.let { Sitio.GROK to it })
    private val hayNube get() = nubes().isNotEmpty()
    private val otra get() = nubes().firstOrNull()?.let { NOMBRES[it.first] } ?: "sin alternativa"

    /** Lo pide a quien toca y, si no puede (se ha acabado el saldo o lo gratis, clave mala), a otra que tenga clave. */
    private fun <T> enNube(sitio: Sitio, hacer: (Nube) -> T): T {
        val orden = nubes().sortedBy { it.first != sitio }
        var fallo: NubeError? = null
        for ((cual, n) in orden) try {
            return hacer(n).also { if (fallo != null) aviso = "${fallo!!.message}. Ha seguido ${NOMBRES[cual]}." }
        } catch (e: NubeError) { if (fallo == null) fallo = e }
        throw fallo ?: NubeError(401, "Falta una clave")
    }

    private val sesion = ByteArray(32).also(java.security.SecureRandom()::nextBytes).joinToString("") { "%02x".format(it) }
    /** El último problema con la nube, para enseñarlo en los ajustes. */
    @Volatile var aviso: String? = null
        private set

    val origen: String get() = "http://127.0.0.1:$listeningPort"

    // Comprimir retendría la respuesta que va llegando: la voz empezaría al final.
    override fun useGzipWhenAccepted(r: Response) = false

    override fun serve(s: IHTTPSession): Response {
        val r = responder(s)
        // Si se rechaza sin leer el cuerpo, lo que queda se tomaría por la petición siguiente: se cierra la conexión.
        if (s.method != Method.GET && r.status.requestStatus >= 400) {
            runCatching { while (s.inputStream.available() > 0) s.inputStream.skip(s.inputStream.available().toLong()) }
            r.addHeader("Connection", "close")
        }
        return r
    }

    private fun responder(s: IHTTPSession): Response = try {
        atender(s)
    } catch (e: NubeError) {
        aviso = e.message
        json(502, JSONObject().put("ok", false).put("error", e.message))
    } catch (e: IOException) {
        Log.w(TAG, "sin red: ${e.javaClass.simpleName}")
        sinRed(s.uri == "/api/lmstudio/chat" || s.uri == "/api/local-stt")
    } catch (e: Exception) {
        Log.e(TAG, "fallo en ${s.uri}", e)
        json(500, JSONObject().put("ok", false).put("error", "Fallo interno"))
    }

    private fun atender(s: IHTTPSession): Response {
        val yo = "127.0.0.1:$listeningPort"
        if (s.headers["host"] != yo) return texto(403, "")
        val origin = s.headers["origin"]
        if (origin != null && origin != "null" && origin != "http://$yo") return texto(403, "")
        val post = s.method == Method.POST
        if (s.uri == "/auth/device" && post) return entrar(s)
        if (!igual(cookie(s), sesion)) return texto(401, "")

        val p = s.uri
        return when {
            p == "/" || p == "/index.html" -> pagina()
            p == "/api/lmstudio/status" -> estado()
            p == "/api/local-tts/status" -> json(200, JSONObject().put("ok", true).put("installed", true)
                .put("reference_ready", true).put("engine", rep().voz.name))
            p == "/api/local-stt/status" || p == "/guardian/api/health" -> json(200, JSONObject().put("ok", true))
            p == "/api/local-stt" && post -> escuchar(s)
            p == "/api/stt-stream" && post && rep().oido == Sitio.PC -> aTrozos(s)
            p == "/api/lmstudio/chat" && post -> charlar(JSONObject(String(cuerpo(s))))
            p == "/api/local-tts/stream" && post -> decir(JSONObject(String(cuerpo(s))), enWav = false)
            p == "/api/local-tts" && post -> decir(JSONObject(String(cuerpo(s))), enWav = true)
            p == "/api/realtime/session" && post -> directo(s)
            // Lo demás solo existe en el PC. Con él, el móvil hace de puente; sin él, los paneles viven de lo que lee la app.
            rep().resto && delPc(p) -> puente(s) ?: sinPc(p)
            p == "/api/salpicadero" || p == "/api/avisos" -> sinPc(p)
            p.startsWith("/api/") -> { cuerpo(s); json(404, JSONObject().put("ok", false).put("error", "No está en la versión solo móvil")) }
            else -> fichero(p)
        }
    }

    // --- Entrada y página ----------------------------------------------------------------------------------------

    private fun entrar(s: IHTTPSession): Response {
        val f = String(cuerpo(s)).split('&').associate { it.substringBefore('=') to URLDecoder.decode(it.substringAfter('=', ""), "UTF-8") }
        if (!igual(f["token"], ajustes.token)) return texto(401, "")
        val destino = f["next"].orEmpty().takeIf { it.startsWith("/") && !it.startsWith("//") && '\r' !in it && '\n' !in it } ?: "/"
        return texto(303, "").apply {
            addHeader("Location", destino)
            addHeader("Set-Cookie", "$COOKIE=$sesion; Path=/; HttpOnly; SameSite=Strict")
        }
    }

    private fun cookie(s: IHTTPSession) = s.headers["cookie"].orEmpty().split(';').map { it.trim() }
        .firstOrNull { it.startsWith("$COOKIE=") }?.substringAfter('=')

    private fun pagina(): Response {
        tessie.refrescar()      // que ya esté leído cuando se abran los paneles o pregunten
        val html = asset("voicebox/index.html").use { String(it.readBytes()) }
        val hecho = Plantilla.rellenar(html, Plantilla.idioma(java.util.Locale.getDefault().language))
        return texto(200, hecho.replaceFirst("<head>", "<head>" + ajustePagina(rep())), "text/html; charset=utf-8")
    }

    private fun fichero(ruta: String): Response {
        val f = when (val r = LocalVoicebox.responder(ruta)) {
            is LocalVoicebox.Respuesta.Fichero -> r
            is LocalVoicebox.Respuesta.Html -> return texto(404, NO_ESTA, "text/html; charset=utf-8")
            else -> return texto(404, "")
        }
        return try {
            newChunkedResponse(estadoHttp(200), f.mime, asset(f.asset)).apply { addHeader("Cache-Control", "no-cache") }
        } catch (_: IOException) { texto(404, "") }
    }

    private fun rep(): Reparto = ajustes.reparto

    // --- El PC de casa -------------------------------------------------------------------------------------------

    private fun delPc(p: String) = p.startsWith("/guardian/") || p == "/integraciones" || p.startsWith("/static/music/") ||
        (p.startsWith("/api/") && !p.startsWith("/api/auth/") && p != "/api/pair" && !p.startsWith("/api/local-") &&
            !p.startsWith("/api/lmstudio/") && !p.startsWith("/api/realtime/") && p != "/api/stt-stream")

    /** Pasa la petición al PC y su respuesta a la página. Null si el PC no está. */
    private fun puente(s: IHTTPSession): Response? {
        val ruta = java.net.URI(null, null, s.uri, null).rawPath + (s.queryParameterString?.takeIf { s.parameters.isNotEmpty() }?.let { "?$it" } ?: "")   // NanoHTTPD deja puesta la de la petición anterior
        val b = if (s.method == Method.GET) null else cuerpo(s)
        val cab = listOf("range", "accept", "x-prex-language", "x-prex-personality").mapNotNull { k -> s.headers[k]?.let { k to it } }.toMap()
        val r = try { pc.pedir(s.method.name, ruta, s.headers["content-type"], b, cab, 20_000) } catch (_: PcCaido) { return null }
        return pasar(r, "Content-Range", "Accept-Ranges", "Content-Disposition", "Cache-Control").apply {
            // Las redirecciones, solo dentro del propio PC y siguiendo por aquí
            r.cabecera("Location")?.removePrefix(ajustes.origenPc.orEmpty())?.takeIf { it.startsWith("/") && !it.startsWith("//") }?.let { addHeader("Location", it) }
        }
    }

    private fun pasar(r: Pc.Respuesta, vararg cab: String): Response = newChunkedResponse(estadoHttp(r.codigo), r.tipo, r).apply {
        for (k in cab) r.cabecera(k)?.let { addHeader(k, it) }
    }

    private fun sinPc(p: String) = when (p) {
        "/api/salpicadero" -> { tessie.refrescar(); json(200, tessie.salpicadero()) }
        "/api/avisos" -> json(200, JSONObject().put("avisos", JSONArray()))
        else -> if (p.startsWith("/api/")) json(503, JSONObject().put("ok", false).put("error", "Tu PC no contesta"))
            else texto(503, PC_APAGADO, "text/html; charset=utf-8")
    }

    /** El PC está, pero esa pieza no (sin modelo cargado, sin Whisper): si hay nube, que siga ella. */
    private fun sirve(r: Pc.Respuesta): Response {
        if (r.codigo in 502..504 && hayNube) { r.close(); throw PcCaido("falta la pieza ${r.codigo}") }
        return pasar(r)
    }

    /** Lo que se sabe del coche, dicho para quien habla. No lleva posición ni bastidor. */
    private fun coche(): String {
        tessie.refrescar(if (tessie.paraHablar().isEmpty()) 2_000 else 0)
        val d = directoDelCoche() ?: JSONObject()
        fun n(vararg k: String) = k.firstOrNull { !d.isNull(it) && d.optDouble(it).isFinite() }?.let { d.optDouble(it).roundToInt() }
        val t = listOfNotNull(n("speedShown", "speed")?.let { "velocidad $it km/h" }, n("batt")?.let { "batería al $it %" },
            n("motorTemp")?.let { "motor a $it grados" }, n("invTemp")?.let { "inversor a $it grados" },
            "PrexPilot lleva el volante".takeIf { d.optBoolean("steerAuto") })
        return listOf(if (t.isEmpty()) "" else "En este instante: ${t.joinToString(", ")}.", tessie.paraHablar()).filter { it.isNotEmpty() }.joinToString(" ")
    }

    private fun pcVivo() = try { pc.pedir("GET", "/health", espera = 3_000).use { it.codigo == 200 } } catch (_: Exception) { false }

    /** Prueba con el PC; si no está, sigue con la alternativa y lo deja dicho en los ajustes. */
    private inline fun <T> conPc(que: String, alternativa: String, hacer: () -> T): T? = try { hacer() } catch (_: PcCaido) {
        aviso = "Tu PC no contesta. $que: $alternativa."
        null
    }

    private fun estado(): Response {
        val m = rep()
        val r = json(200, JSONObject().put("ok", !m.directo || ajustes.hayOpenAI).put("openai", ajustes.hayOpenAI).put("only_openai", m.directo)
            .put("model", if (m.directo) modeloDirecto() else if (m.cerebro == Sitio.PC) "tu PC" else if (!hayNube) "demostración" else if (m.cerebro == Sitio.GROQ) Nube.Ia.GROQ.texto else if (m.cerebro == Sitio.GROK) Nube.Ia.GROK.texto else Nube.MODELO_TEXTO))
        // Con esta marca la página guarda la pregunta y la repite cuando vuelve la red.
        if (if (hayNube) !hayRed() else (m.cerebro == Sitio.PC || m.oido == Sitio.PC) && !pcVivo()) r.addHeader(SIN_RED, "1")
        return r
    }

    // --- Por turnos ------------------------------------------------------------------------------------------------

    private fun escuchar(s: IHTTPSession): Response {
        val ficheros = HashMap<String, String>()
        s.parseBody(ficheros)
        val f = ficheros["file"]?.let(::File)
        val falta = { json(409, JSONObject().put("ok", false).put("error", "Falta la grabación").put("resend", true)) }   // la página la manda entera
        if (f == null && rep().oido != Sitio.PC) return falta()
        if (f != null && f.length() > MAX_AUDIO) return json(413, JSONObject().put("error", "Demasiado largo"))
        val idioma = s.parameters["language"]?.firstOrNull().orEmpty().takeIf { it in IDIOMAS } ?: "es"
        if (rep().oido == Sitio.PC) conPc("Oído", otra) {
            val m = Multiparte()
            for (k in listOf("language", "capture_ms", "speech_onset_ms", "end_by", "stream_id", "chunks")) s.parameters[k]?.firstOrNull()?.let { m.campo(k, it) }
            if (f != null) m.fichero("file", "voz.webm", "audio/webm", f.readBytes())
            sirve(pc.pedir("POST", "/api/local-stt", m.tipo, m.cerrar()))
        }?.let { return it }
        if (f == null) return falta()
        if (!hayNube) return if (rep().cerebro == Sitio.PC || rep().oido == Sitio.PC) sinRed() else json(200, JSONObject().put("text", DEMO))
        val audio = f.readBytes()
        val oido = enNube(rep().oido) { it.transcribir(audio, "audio/webm", idioma) }
        if (oido.none { it.isLetterOrDigit() }) return json(422, JSONObject().put("error", "NO SE HA DETECTADO VOZ"))
        return json(200, JSONObject().put("text", oido))
    }

    /** La voz según se habla: el PC dice cuándo ha terminado la frase y ya la tiene cuando toca transcribirla. */
    private fun aTrozos(s: IHTTPSession): Response {
        val b = cuerpo(s)
        val cab = listOf("X-Stream", "X-Seq", "X-Onset").mapNotNull { k -> s.headers[k.lowercase()]?.let { k to it } }.toMap()
        return try { pasar(pc.pedir("POST", "/api/stt-stream", s.headers["content-type"], b, cab, 5_000)) } catch (_: PcCaido) { sinPc("/api/stt-stream") }
    }

    private fun charlar(j: JSONObject): Response {
        val pregunta = j.optString("text").trim().take(4000)
        if (pregunta.isEmpty()) return json(400, JSONObject().put("error", "Falta la pregunta"))
        val idioma = j.optString("language").takeIf { it in IDIOMAS } ?: "es"
        if (rep().cerebro == Sitio.PC) conPc("Cerebro", otra) {
            sirve(pc.pedir("POST", "/api/lmstudio/chat", "application/json", j.toString().toByteArray(), espera = 120_000))
        }?.let { return it }
        ordenAlCoche(pregunta, j, idioma)?.let { return it }
        if (!hayNube) return if (rep().cerebro == Sitio.PC) sinRed() else unaFrase(SIN_CLAVE.getValue(idioma))
        if (!ajustes.contarPregunta()) return unaFrase(TOPE.getValue(idioma))

        val propone = ajustes.ordenes && Ordenes.puedeSerlo(pregunta)
        val mensajes = JSONArray().put(mensaje("system", personalidad.instrucciones(perfil(j), idioma, ajustes.conductor, coche(), ajustes.ordenes, cual = ajustes.coche, historia = ajustes.historia)))
        val historia = j.optJSONArray("history") ?: JSONArray()
        for (i in maxOf(0, historia.length() - 10) until historia.length()) {
            val h = historia.optJSONObject(i) ?: continue
            val quien = h.optString("role")
            if (quien == "user" || quien == "assistant") mensajes.put(mensaje(quien, h.optString("content").take(4000)))
        }
        mensajes.put(mensaje("user", pregunta))

        aviso = null
        val trozos = enNube(rep().cerebro) { it.charlar(mensajes, if (propone) Mandos.HERRAMIENTAS else null) }
        val frases = Frases()
        val lineas = sequence {
            try {
                val dicho = StringBuilder()
                suspend fun SequenceScope<ByteArray>.di(f: String) {
                    val x = if (Ordenes.presumeDeHaberlo(f)) Mandos.NO_HECHO.getValue(idioma) else f
                    if (x in dicho) return
                    dicho.append(x).append(' '); yield(linea("sentence", "text", x))
                }
                for (t in trozos) for (f in frases.anadir(t)) di(f)
                frases.final()?.let { di(it) }
                // El modelo solo propone: siempre se pregunta antes.
                if (propone) trozos.herramienta?.let(Mandos::orden)?.let { di(mandos.preguntar(listOf(it), idioma)) }
                yield(linea("done", "answer", dicho.toString().trim()))
            } catch (e: Exception) {
                if (e is NubeError) aviso = e.message
                yield(linea("error", "error", if (e is NubeError) e.message.orEmpty() else "SE HA CORTADO LA CONEXIÓN"))
            }
        }
        return ndjson(PorTrozos(lineas.iterator()) { trozos.close() })
    }

    /** Null: no es una orden, que siga la charla. */
    private fun ordenAlCoche(pregunta: String, j: JSONObject, idioma: String): Response? {
        val h = j.optJSONArray("history")
        val anterior = h?.optJSONObject(h.length() - 1)?.takeIf { it.optString("role") == "assistant" }?.optString("content").orEmpty()
        val tarde = repetida.also { repetida = false }
        return mandos.atender(pregunta, anterior, idioma, ajustes.ordenes, tarde)?.let { ndjson(PorTrozos(it.iterator()) {}) }
    }

    private val mandos = Mandos(tessie, ::linea)
    /** La página guarda lo que no pudo salir y lo repite al volver la red: una orden de hace un rato no se hace sin preguntar. */
    @Volatile private var repetida = false

    private fun mensaje(quien: String, que: String) = JSONObject().put("role", quien).put("content", que)
    private fun linea(tipo: String, campo: String, valor: String) = (JSONObject().put("type", tipo).put(campo, valor).toString() + "\n").toByteArray()
    private fun unaFrase(t: String) = ndjson(PorTrozos(listOf(linea("sentence", "text", t), linea("done", "answer", t)).iterator()) {})
    private fun ndjson(e: InputStream) = newChunkedResponse(estadoHttp(200), "application/x-ndjson", e).apply { addHeader("Cache-Control", "no-store") }
    private fun perfil(j: JSONObject) = j.optString("profile").takeIf { it in MovilSettings.PERFILES } ?: "prex"

    private fun decir(j: JSONObject, enWav: Boolean): Response {
        val t = Frases.limpiar(j.optString("text"))
        if (t.isEmpty() || t.length > 1200) return json(400, JSONObject().put("error", "El texto debe contener entre 1 y 1200 caracteres"))
        val idioma = j.optString("language").takeIf { it in IDIOMAS } ?: "es"
        val pcm = conVozPc(t, j, idioma) ?: conEleven(t, perfil(j), idioma) ?: conInworld(t, perfil(j), idioma) ?: conOpenAI(t, j, idioma, false) ?: delMovil(t, j, idioma) ?: conOpenAI(t, j, idioma, true)
            ?: return json(502, JSONObject().put("error", if (ajustes.hayOpenAI) "NO HAY VOZ: NI OPENAI NI LA DEL MÓVIL" else "ESTE MÓVIL NO TIENE VOZ EN ESPAÑOL"))
        // La elegida no ha podido y habla otra: la página lo dice en rojo.
        val elegida = when (rep().voz) { SitioVoz.MOVIL -> "LOCAL"; SitioVoz.ELEVEN -> "ELEVENLABS"; SitioVoz.PC -> "PC"; SitioVoz.OPENAI -> "OPENAI"; SitioVoz.INWORLD -> "INWORLD" }
        val falla = if (pcm.de.startsWith(elegida) || (elegida == "LOCAL" && idioma != "es")) "" else elegida
        fun Response.conQuien() = apply { addHeader("X-Voz", pcm.de); if (falla.isNotEmpty()) addHeader("X-Voz-Falla", falla) }
        if (enWav) return newFixedLengthResponse(estadoHttp(200), "audio/wav",
            VozAndroid.aWav(pcm.ritmo, pcm.datos.use { it.readBytes() }).inputStream(), -1).conQuien()
        return newChunkedResponse(estadoHttp(200), "application/octet-stream", pcm.datos).conQuien().apply {
            addHeader("X-Sample-Rate", pcm.ritmo.toString())
            addHeader("Cache-Control", "no-store")
        }
    }

    private fun conVozPc(t: String, j: JSONObject, idioma: String): Pcm? {
        if (rep().voz != SitioVoz.PC) return null
        return conPc("Voz", "la del móvil") {
            val r = pc.pedir("POST", "/api/local-tts/stream", "application/json", JSONObject().put("text", t).put("profile", perfil(j))
                .put("language", idioma).put("codec", "pcm").toString().toByteArray())
            val ritmo = r.cabecera("X-Sample-Rate")?.toIntOrNull()
            if (r.codigo == 200 && ritmo != null && (r.cabecera("X-Codec") ?: "pcm") == "pcm") Pcm(ritmo, r).por("PC")
            else { r.close(); aviso = "Tu PC no tiene voz ahora. Hablo con la del móvil."; null }
        }
    }

    @Volatile private var mudoHasta = 0L
    /** Un móvil sin voz no la gana en un rato: con OpenAI de recambio no se vuelve a probar en cada frase. */
    private fun delMovil(t: String, j: JSONObject, idioma: String): Pcm? {
        if (ajustes.hayOpenAI && System.currentTimeMillis() < mudoHasta) return null
        val cual = j.optString("voz_incluida").takeIf { it in VozIncluida.VOCES } ?: VozIncluida.dePerfil(perfil(j))
        return vozMovil.decir(t, idioma, cual).also { if (it == null) mudoHasta = System.currentTimeMillis() + 10 * 60_000 }
    }

    /** La de OpenAI: la elegida, o el [recambio] cuando el móvil no tiene ninguna. */
    private fun conOpenAI(t: String, j: JSONObject, idioma: String, recambio: Boolean): Pcm? {
        if (!ajustes.hayOpenAI || (rep().voz == SitioVoz.OPENAI) == recambio) return null
        // La elegida con ALT + altavoz, o la del personaje.
        val voz = j.optString("voice").takeIf { it in VOCES_OPENAI } ?: VOZ_OPENAI.getValue(perfil(j))
        return try { vozOpenAI.decir(t, voz, idioma, modeloDirecto())?.por("OPENAI ${voz.uppercase()}") }
        catch (e: NubeError) { aviso = "${e.message}. Hablo con la voz del móvil."; null }
        catch (_: IOException) { aviso = "La voz de OpenAI no responde. Hablo con la del móvil."; null }
        catch (_: org.json.JSONException) { null }
    }

    /** ElevenLabs, si está elegido y puede. Si falla (saldo, clave, red) sigue la voz del móvil: nunca se queda mudo ni gasta de más. */
    private fun conEleven(t: String, perfil: String, idioma: String): Pcm? {
        if (rep().voz != SitioVoz.ELEVEN || idioma == "ca") return null       // estos modelos no hablan catalán
        return try {
            val modelo = if (ajustes.elevenCalidad) Nube.ELEVEN_CALIDAD else Nube.ELEVEN_RAPIDO
            val e = nube.hablarEleven(t, ajustes.vozEleven(perfil), modelo)
            ajustes.contarEleven(t.length)
            Pcm(Nube.RITMO_ELEVEN, e).por("ELEVENLABS")
        } catch (e: NubeError) { aviso = "${e.message}. Hablo con la voz del móvil."; null }
        catch (_: IOException) { aviso = "ElevenLabs no responde. Hablo con la voz del móvil."; null }
    }

    /** Inworld, con la misma regla: si falla, sigue la voz del móvil. */
    private fun conInworld(t: String, perfil: String, idioma: String): Pcm? {
        if (rep().voz != SitioVoz.INWORLD || inworld == null || idioma == "ca") return null
        return try { Pcm(VozInworld.RITMO, inworld.hablar(t, ajustes.vozInworld(perfil), idioma)).por("INWORLD") }
        catch (e: NubeError) { aviso = "${e.message}. Hablo con la voz del móvil."; null }
        catch (_: IOException) { aviso = "Inworld no responde. Hablo con la voz del móvil."; null }
    }

    // --- En directo ----------------------------------------------------------------------------------------------

    private fun modeloDirecto() = if (ajustes.directoGrande) Nube.MODELO_DIRECTO_GRANDE else Nube.MODELO_DIRECTO

    private fun directo(s: IHTTPSession): Response {
        val oferta = String(cuerpo(s))
        if ("v=0" !in oferta) return json(400, JSONObject().put("error", "Oferta de audio no válida"))
        // También se entra con ALT + AUTO CRUISE, sin tocar los ajustes.
        if (!ajustes.hayOpenAI) return json(409, JSONObject().put("error", "Falta la clave de OpenAI"))
        if (!ajustes.contarSesion()) return json(429, JSONObject().put("error", "Máximo de hoy alcanzado"))
        val perfil = s.headers["x-prex-personality"]?.takeIf { it in MovilSettings.PERFILES } ?: "prex"
        val idioma = s.headers["x-prex-language"]?.takeIf { it in IDIOMAS } ?: "es"
        val voz = s.headers["x-prex-realtime-voice"]?.takeIf { it in VOCES_OPENAI } ?: VOZ_OPENAI.getValue(perfil)
        val soloTexto = s.headers["x-prex-audio-mode"] == "local"
        val cfg = JSONObject().put("type", "realtime").put("model", modeloDirecto())
            .put("output_modalities", JSONArray().put(if (soloTexto) "text" else "audio"))
            .put("instructions", personalidad.instrucciones(perfil, idioma, ajustes.conductor, coche(), cual = ajustes.coche, historia = ajustes.historia) + if (idioma == "es") Personalidad.ACENTO else "")
            .put("audio", JSONObject().put("output", JSONObject().put("voice", voz)))
        val respuesta = nube.sesionDirecta(oferta, cfg)
        aviso = null
        return texto(200, respuesta, "application/sdp")
    }

    // --- Lo común --------------------------------------------------------------------------------------------------

    /** El cuerpo tal cual: NanoHTTPD lo leería como ASCII y rompería los acentos. */
    private fun cuerpo(s: IHTTPSession): ByteArray {
        val n = s.headers["content-length"]?.toIntOrNull() ?: 0
        if (n !in 0..MAX_CUERPO) throw NubeError(413, "Petición demasiado grande")
        val b = ByteArray(n); var i = 0
        while (i < n) { val k = s.inputStream.read(b, i, n - i); if (k < 0) break; i += k }
        return b.copyOf(i)
    }

    private fun sinRed(volvera: Boolean = true) = json(503.also { if (volvera) repetida = true }, JSONObject().put("ok", false).put("error", "SIN CONEXIÓN")).apply { addHeader(SIN_RED, "1") }
    private fun json(codigo: Int, j: JSONObject) = texto(codigo, j.toString(), "application/json; charset=utf-8")
    private fun texto(codigo: Int, t: String, mime: String = "text/plain; charset=utf-8") =
        newFixedLengthResponse(estadoHttp(codigo), mime, t).apply { addHeader("Cache-Control", "no-store") }

    private fun estadoHttp(codigo: Int) = object : Response.IStatus {
        override fun getRequestStatus() = codigo
        override fun getDescription() = "$codigo " + (Response.Status.lookup(codigo)?.description?.substringAfter(' ') ?: "Error")
    }

    private fun igual(a: String?, b: String) = a != null && MessageDigest.isEqual(a.toByteArray(), b.toByteArray())

    /** Convierte lo que se va generando en un InputStream que entrega cada trozo en cuanto lo hay. */
    private class PorTrozos(private val de: Iterator<ByteArray>, private val alCerrar: () -> Unit) : InputStream() {
        private var b = ByteArray(0); private var i = 0
        private fun llenar(): Boolean {
            while (i >= b.size) { if (!de.hasNext()) return false; b = de.next(); i = 0 }
            return true
        }
        override fun read(): Int = if (llenar()) b[i++].toInt() and 255 else -1
        override fun read(d: ByteArray, o: Int, l: Int): Int {
            if (l == 0) return 0
            if (!llenar()) return -1
            val n = minOf(l, b.size - i)
            System.arraycopy(b, i, d, o, n); i += n
            return n
        }
        override fun close() = alCerrar()
    }

    companion object {
        private const val TAG = "MiniPrex"
        private const val COOKIE = "movil_sesion"
        private const val SIN_RED = "X-Prex-Sin-Red"
        private const val MAX_CUERPO = 512 * 1024
        private const val MAX_AUDIO = 20L * 1024 * 1024
        private const val PUERTO = 47650
        private val IDIOMAS = setOf("es", "ca", "en")
        private val VOCES_OPENAI = setOf("alloy", "ash", "ballad", "coral", "echo", "sage", "shimmer", "verse", "marin", "cedar")
        private val VOZ_OPENAI = mapOf("kitt" to "cedar", "karr" to "ash", "prex" to "marin")
        private const val NO_ESTA = """<!doctype html><meta charset="utf-8"><meta name="viewport" content="width=device-width">
<body style="margin:0;background:#050505;color:#ededed;font:20px sans-serif;display:flex;align-items:center;justify-content:center;height:90vh;text-align:center;padding:0 24px">
Esto necesita un ordenador en casa y no está en la versión solo móvil.</body>"""
        private val PC_APAGADO = NO_ESTA.replace("Esto necesita un ordenador en casa y no está en la versión solo móvil.", "Tu PC no contesta.")
        private val NOMBRES = mapOf(Sitio.NUBE to "OpenAI", Sitio.GROQ to "Groq", Sitio.GROK to "Grok")
        const val DEMO = "Prueba de micrófono"
        val SIN_CLAVE = mapOf(
            "es" to "Te oigo, y esta es mi voz de prueba. Para conversar de verdad me falta una clave de Groq, que es gratis, o de OpenAI: ponla en los ajustes, en Cerebro y voz.",
            "ca" to "Et sento, i aquesta és la meva veu de prova. Per conversar de debò em falta una clau de Groq, que és gratis, o d'OpenAI: posa-la als ajustos, a Cervell i veu.",
            "en" to "I can hear you, and this is my test voice. To really talk I need a Groq key, which is free, or an OpenAI key: add it in the settings, under Brain and voice.")
        private val TOPE = mapOf(
            "es" to "Hemos llegado al máximo de preguntas de hoy. Puedes subirlo en los ajustes.",
            "ca" to "Hem arribat al màxim de preguntes d'avui. El pots apujar als ajustos.",
            "en" to "We have reached today's question limit. You can raise it in the settings.")

        /** El voicebox recuerda en el navegador con qué habla: aquí lo decide el ajuste de la app, cada vez que se abre. */
        fun ajustePagina(m: Reparto): String = "<script>try{var s=localStorage;" +
            "s.setItem('prex_brain_mode','${if (m.directo) "openai" else "lmstudio"}');" +
            "s.setItem('prex_local_voice_enabled','${!m.directo || m.voz != SitioVoz.OPENAI}');" +
            // De serie, PREX: con las voces incluidas nadie espera oír a KITT. La marca hace que solo se ponga una vez.
            "if(!s.getItem('prex_movil_de_serie')){s.setItem('prex_movil_de_serie','1');s.setItem('prex_local_voice_profile','prex');}}catch(e){}</script>"

        /** Tras enlazar o tocar los ajustes: que vuelva a intentarlo ya. */
        @Volatile private var pcActual: Pc? = null
        fun reintentarPc() { pcActual?.olvidarFallo() }

        @Volatile private var uno: MiniPrex? = null
        val enMarcha: MiniPrex? get() = uno

        /** Lo arranca si hace falta y deja la app enlazada con él. Vale para la pantalla y para la proyección al Tesla. */
        @Synchronized fun asegurar(contexto: Context): MiniPrex {
            val c = contexto.applicationContext
            val s = MovilSettings(c)
            val m = uno?.takeIf { it.isAlive } ?: arrancar(c, s).also { uno = it }
            s.enlazarConsigo(m.origen)
            return m
        }

        private fun arrancar(c: Context, s: MovilSettings): MiniPrex {
            val red = c.getSystemService(ConnectivityManager::class.java)
            val a = object : Ajustes {
                override val token get() = com.castla.mirror.prex.PrexSettings(c).deviceToken ?: s.enlazarConsigo(uno?.origen ?: "http://127.0.0.1:$PUERTO")
                override val hayOpenAI get() = s.hayOpenAI
                override val hayGroq get() = s.hayGroq
                override val hayGrok get() = s.hayGrok
                override val reparto get() = s.reparto
                override val origenPc get() = s.origenPc
                override val directoGrande get() = s.directoGrande
                override val elevenCalidad get() = s.elevenCalidad
                override val conductor get() = s.conductor
                override val coche get() = s.coche
                override val historia get() = s.historia
                override fun vozInworld(perfil: String) = s.vozInworld(perfil)
                override val ordenes get() = s.ordenes
                override fun vozEleven(perfil: String) = s.vozEleven(perfil)
                override fun contarPregunta() = s.contarPregunta()
                override fun contarSesion() = s.contarSesion()
                override fun contarEleven(caracteres: Int) = s.contarEleven(caracteres)
            }
            val textos = c.assets.open("movil/personalidad.json").use { String(it.readBytes()) }
            var fallo: IOException? = null
            // El mismo puerto siempre que se pueda: el voicebox guarda sus preferencias por dirección.
            val dentro = VozIncluida(c); val android = VozAndroid(c)
            val voz = VozMovil(dentro, android)
            // La primera vez tarda unos segundos en despertar: que sea ahora y no en la primera respuesta.
            Thread({ runCatching { dentro.preparar() }; runCatching { android.preparar() } }, "voz").start()
            for (p in PUERTO..PUERTO + 9) try {
                return MiniPrex(p, a, Nube({ s.claveOpenAI }, { s.claveEleven }, s.baseOpenAI, s.baseEleven),
                    Pc({ s.origenPc }, { s.tokenPc }).also { pcActual = it },
                    Tessie({ s.claveTessie }, { s.vin }, { s.vin = it }, s.baseTessie),
                    { com.castla.mirror.prex.LocalCarData.json(-1, System.currentTimeMillis())?.second?.let(::JSONObject) }, voz, Personalidad(textos),
                    { c.assets.open(it) },
                    { red?.getNetworkCapabilities(red.activeNetwork)?.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET) == true },
                    VozOpenAI({ s.claveOpenAI }, s.baseOpenAI),
                    mapOf(Sitio.GROQ to Nube({ s.claveGroq }, { null }, s.baseGroq, ia = Nube.Ia.GROQ),
                        Sitio.GROK to Nube({ s.claveGrok }, { null }, s.baseGrok, ia = Nube.Ia.GROK)),
                    VozInworld({ s.claveInworld }, s.baseInworld))
                    .apply { start(SOCKET_READ_TIMEOUT, true) }
            } catch (e: IOException) { fallo = e }
            throw fallo!!
        }

        /** Tras cambiar el servidor simulado de las pruebas. */
        @Synchronized fun reiniciar() { uno?.stop(); uno = null }
    }
}
