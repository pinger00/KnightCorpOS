package com.castla.mirror.movil

import fi.iki.elonen.NanoHTTPD
import org.json.JSONArray
import org.json.JSONObject
import org.junit.After
import org.junit.Assert.*
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import java.io.ByteArrayInputStream
import java.io.File
import java.io.InputStream
import java.net.HttpURLConnection
import java.net.URL
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit

@RunWith(RobolectricTestRunner::class)
class MiniPrexTest {
    /** OpenAI y ElevenLabs de mentira: apunta lo que recibe y contesta lo que se le diga. */
    class NubeFalsa : fi.iki.elonen.NanoWSD("127.0.0.1", 0) {
        /** La voz de OpenAI: qué dice que ha leído, según lo que le piden. */
        var lee: (String) -> String = { it }
        val leido = mutableListOf<String>()
        var conexiones = 0; var instrucciones = ""; var ruta = ""; var ultimaVoz = ""; var falloVoz: String? = null; var cuelgaTras = 99
        override fun openWebSocket(h: IHTTPSession): WebSocket { conexiones++
            assertEquals("/v1/realtime", h.uri); ruta = h.queryParameterString; assertEquals("Bearer sk-prueba-1234567890", h.headers["authorization"])
            return object : WebSocket(h) {
                var hechas = 0
                override fun onOpen() {}
                override fun onClose(c: WebSocketFrame.CloseCode?, r: String?, i: Boolean) {}
                override fun onPong(p: WebSocketFrame?) {}
                override fun onException(e: java.io.IOException?) {}
                override fun onMessage(m: WebSocketFrame) {
                    val j = JSONObject(m.textPayload)
                    if (j.getString("type") == "session.update") { ultimaVoz = j.getJSONObject("session").getJSONObject("audio").getJSONObject("output").getString("voice"); return }
                    val r = j.getJSONObject("response"); instrucciones = r.getString("instructions")
                    val t = r.getJSONArray("input").getJSONObject(0).getJSONArray("content").getJSONObject(0).getString("text").removeSurrounding("<leer>", "</leer>")
                    if (hechas++ >= cuelgaTras) { close(WebSocketFrame.CloseCode.GoingAway, "", false); return }
                    leido += t
                    falloVoz?.let { send(JSONObject().put("type", "error").put("error", JSONObject().put("code", it)).toString()); return }
                    ping(byteArrayOf(1))
                    for (x in lee(t).chunked(5)) send(JSONObject().put("type", "response.output_audio_transcript.delta").put("delta", x).toString())
                    repeat(3) { send(JSONObject().put("type", "response.output_audio.delta").put("delta", java.util.Base64.getEncoder().encodeToString(ByteArray(48_000) { 5 })).toString()) }
                    send(JSONObject().put("type", "response.done").put("response", JSONObject().put("status", "completed")).toString())
                }
            } }

        val visto = mutableListOf<Triple<String, Map<String, String>, String>>()
        var codigo = 200
        var error = ""
        var estado = "{}"
        var orden = """{"result":true,"woke":false}"""
        var ordenCodigo = 200
        var tarda = 0L
        var inworldDice = List(2) { """{"result":{"audioContent":"${java.util.Base64.getEncoder().encodeToString(ByteArray(600) { 9 })}"}}""" }.joinToString("\n")
        var charla: InputStream = ByteArrayInputStream(sse("Hola, ", "compañero. ¿Todo bien por ahí? ", "Sí."))
        override fun useGzipWhenAccepted(r: Response) = false
        override fun serveHttp(s: IHTTPSession): Response {
            val n = s.headers["content-length"]?.toInt() ?: 0
            val b = ByteArray(n); var i = 0
            while (i < n) i += s.inputStream.read(b, i, n - i)
            synchronized(visto) { visto += Triple(s.uri + (s.queryParameterString?.takeIf { s.parameters.isNotEmpty() }?.let { "?$it" } ?: ""), s.headers, String(b)) }
            if ("/command/" in s.uri) {
                Thread.sleep(tarda)
                return newFixedLengthResponse(Response.Status.lookup(ordenCodigo) ?: Response.Status.INTERNAL_ERROR, "application/json", orden)
            }
            if (codigo != 200) return newFixedLengthResponse(Response.Status.lookup(codigo) ?: Response.Status.INTERNAL_ERROR, "application/json", error)
            return when {
                s.uri == "/voices/v1/voices" -> newFixedLengthResponse("""{"voices":[{"voiceId":"Diego","displayName":"Diego","source":"SYSTEM","languageCode":"en-US"},{"voiceId":"Lupe","displayName":"Lupe","source":"SYSTEM","languageCode":"es-ES"},{"voiceId":"default-abc__kitt","displayName":"Mi KITT","source":"IVC","languageCode":"es-ES"}]}""")
                s.uri == "/tts/v1/voice:stream" -> newChunkedResponse(Response.Status.OK, "application/json", ByteArrayInputStream(inworldDice.toByteArray()))
                s.uri == "/v1/audio/transcriptions" || s.uri == "/v1/stt" -> newFixedLengthResponse("""{"text":" ¿Qué tal, KITT? "}""")
                s.uri == "/vehicles" -> newFixedLengthResponse("""{"results":[{"vin":"$BASTIDOR","last_state":{"display_name":"Halcón"}}]}""")
                s.uri == "/$BASTIDOR/state" -> newFixedLengthResponse(estado)
                s.uri == "/$BASTIDOR/battery" -> newFixedLengthResponse("""{"module_temp_min":18.0,"module_temp_max":21.5,"energy_remaining":44.23}""")
                s.uri == "/v1/chat/completions" -> newChunkedResponse(Response.Status.OK, "text/event-stream", charla)
                s.uri == "/v1/realtime/calls" -> newFixedLengthResponse(Response.Status.CREATED, "application/sdp", "v=0\r\nrespuesta")
                s.uri == "/v1/voices" -> newFixedLengthResponse(Response.Status.OK, "application/json", """{"voices":[{"voice_id":"vozDekitt12345678","name":"Una"}]}""")
                s.uri == "/v1/user/subscription" -> newFixedLengthResponse(Response.Status.UNAUTHORIZED, "application/json", """{"detail":{"status":"missing_permissions","message":"The API key you used is missing the permission user_read to execute this operation."}}""")
                s.uri.startsWith("/v1/text-to-speech/") -> newChunkedResponse(Response.Status.OK, "audio/pcm", ByteArrayInputStream(ByteArray(4800) { 7 }))
                else -> newFixedLengthResponse(Response.Status.NOT_FOUND, "text/plain", "")
            }
        }
    }

    class A : MiniPrex.Ajustes {
        override val token = "token-de-prueba"
        override var hayOpenAI = true
        var quiero = Reparto()
        var hayPc = false
        override var origenPc: String? = null
        override var hayGroq = false
        override var hayGrok = false
        override val reparto get() = quiero.posible(hayOpenAI, true, hayPc, hayGroq, hayGrok, hayInworld)
        override var directoGrande = false
        override var elevenCalidad = false
        override var ordenes = false
        override val conductor = "Alex"
        override var coche = ""; override var historia = ""; var hayInworld = false
        override fun vozInworld(perfil: String) = "default-abc__$perfil"
        override fun vozEleven(perfil: String) = "vozDe${perfil}1234"
        var quedan = 100; var eleven = 0
        override fun contarPregunta() = quedan-- > 0
        override fun contarSesion() = quedan-- > 0
        override fun contarEleven(caracteres: Int) { eleven += caracteres }
    }

    /** El KnightCorp OS de casa, de mentira. */
    class CasaFalsa : NanoHTTPD("127.0.0.1", 0) {
        val visto = mutableListOf<Triple<String, Map<String, String>, String>>()
        var codigo = 0
        var tipo = "text/plain"
        override fun useGzipWhenAccepted(r: Response) = false
        override fun serve(s: IHTTPSession): Response {
            val n = s.headers["content-length"]?.toInt() ?: 0
            val b = ByteArray(n); var i = 0
            while (i < n) i += s.inputStream.read(b, i, n - i)
            synchronized(visto) { visto += Triple(s.method.name + " " + s.uri + (s.queryParameterString?.let { "?$it" } ?: ""), s.headers, String(b)) }
            if (codigo != 0) return newFixedLengthResponse(object : Response.IStatus {
                override fun getRequestStatus() = codigo
                override fun getDescription() = "$codigo x"
            }, tipo, "").apply { addHeader("Location", "http://127.0.0.1:$listeningPort/guardian/") }
            return when (s.uri) {
                "/api/local-stt" -> newFixedLengthResponse(Response.Status.OK, "application/json", """{"text":"desde casa"}""")
                "/api/lmstudio/chat" -> newFixedLengthResponse(Response.Status.OK, "application/x-ndjson", "{\"type\":\"done\",\"answer\":\"de casa\",\"client_actions\":[{}]}\n")
                "/api/local-tts/stream" -> newChunkedResponse(Response.Status.OK, "application/octet-stream", ByteArrayInputStream(ByteArray(960))).apply { addHeader("X-Sample-Rate", "48000"); addHeader("X-Codec", "pcm") }
                "/static/music/a b.mp3" -> newFixedLengthResponse(Response.Status.PARTIAL_CONTENT, "audio/mpeg", "ab").apply { addHeader("Content-Range", "bytes 0-1/9") }
                else -> newFixedLengthResponse(Response.Status.OK, "application/json", """{"campos":{"batt":{"v":80}}}""")
            }
        }
    }

    private val casa = CasaFalsa()
    private var reloj = 1_000_000L
    private val falsa = NubeFalsa()
    private val gratis = NubeFalsa()
    private val a = A()
    private var red = true
    private var movilMudo = false
    private var pideMovil = 0
    private var claveTessie: String? = null
    private var vin: String? = null
    private var enDirecto: JSONObject? = null
    private var claveEleven: String? = "clave-eleven-1234567"
    private lateinit var m: MiniPrex
    private lateinit var cookie: String

    @Before fun abrir() {
        falsa.start(); casa.start(); gratis.start()
        val base = "http://127.0.0.1:${falsa.listeningPort}"
        m = MiniPrex(0, a, Nube({ "sk-prueba-1234567890" }, { claveEleven }, base, base),
            Pc({ if (a.hayPc) "http://127.0.0.1:${casa.listeningPort}" else null }, { "token-del-pc" }, { reloj }),
            Tessie({ claveTessie }, { vin }, { vin = it }, base, { reloj }), { enDirecto },
            { _, _, _ -> pideMovil++; if (movilMudo) null else Pcm(16000, ByteArrayInputStream(ByteArray(320) { 1 })).por("LOCAL") },
            Personalidad(File("src/main/assets/movil/personalidad.json").readText()),
            { File("../../server/app/" + it.removePrefix("voicebox/").let { r -> if (r == "index.html") "templates/index.html" else r }).inputStream() },
            { red }, VozOpenAI({ if (a.hayOpenAI) "sk-prueba-1234567890" else null }, base) { reloj }, mapOf(Sitio.GROQ to groq(), Sitio.GROK to Nube({ "xai-prueba-1234567890" }, { null }, "http://127.0.0.1:${gratis.listeningPort}", ia = Nube.Ia.GROK)), VozInworld({ "aW53b3JsZDpwcnVlYmE=" }, base)).apply { start() }
        cookie = pedir("/auth/device", "token=token-de-prueba&next=%2F%3Ftheme%3Dkitt", null).let {
            assertEquals(303, it.responseCode); assertEquals("/?theme=kitt", it.getHeaderField("Location"))
            assertTrue("HttpOnly" in it.getHeaderField("Set-Cookie"))
            it.getHeaderField("Set-Cookie").substringBefore(';')
        }
    }

    private fun groq() = Nube({ "gsk_prueba_1234567890" }, { null }, "http://127.0.0.1:${gratis.listeningPort}", ia = Nube.Ia.GROQ)
    @After fun cerrar() { m.stop(); falsa.stop(); gratis.stop(); casa.stop() }

    private fun pedir(ruta: String, cuerpo: String? = null, galleta: String? = cookie, vararg cab: Pair<String, String>): HttpURLConnection {
        val c = URL(m.origen + ruta).openConnection() as HttpURLConnection
        c.instanceFollowRedirects = false; c.readTimeout = 10_000
        galleta?.let { c.setRequestProperty("Cookie", it) }
        cab.forEach { c.setRequestProperty(it.first, it.second) }
        if (cuerpo != null) { c.doOutput = true; c.requestMethod = "POST"; c.outputStream.use { it.write(cuerpo.toByteArray()) } }
        c.responseCode
        return c
    }
    private fun HttpURLConnection.texto() = (errorStream ?: inputStream).use { String(it.readBytes()) }
    private fun charla(texto: String = "¿Qué tal?") = JSONObject().put("text", texto).put("profile", "kitt").put("language", "es")
        .put("history", JSONArray().put(JSONObject().put("role", "system").put("content", "INTRUSO")).put(JSONObject().put("role", "assistant").put("content", "Antes")))
        .toString()
    private fun lineas(c: HttpURLConnection) = c.texto().trim().lines().map(::JSONObject)

    // --- Seguridad: cualquier app del móvil puede llamar a 127.0.0.1 ---

    @Test fun `sin la sesion no contesta nada`() {
        for (r in listOf("/", "/api/lmstudio/status", "/static/realtime.js", "/audio/Scanner.wav")) assertEquals(r, 401, pedir(r, null, null).responseCode)
        assertEquals(401, pedir("/api/lmstudio/chat", charla(), "movil_sesion=mal").responseCode)
        assertEquals(401, pedir("/auth/device", "token=otro&next=/", null).responseCode)
        assertTrue(falsa.visto.isEmpty())
    }

    @Test fun `no lleva a otra web ni acepta otros origenes`() {
        for (n in listOf("%2F%2Fmalo.com", "https%3A%2F%2Fmalo.com", "%2Fa%0D%0AX%3A1"))
            assertEquals("/", pedir("/auth/device", "token=token-de-prueba&next=$n", null).getHeaderField("Location"))
        System.setProperty("sun.net.http.allowRestrictedHeaders", "true")
        java.net.Socket("127.0.0.1", m.listeningPort).use { s ->
            s.getOutputStream().write("GET / HTTP/1.1\r\nHost: malo.com:${m.listeningPort}\r\nCookie: $cookie\r\nConnection: close\r\n\r\n".toByteArray())
            assertTrue(s.getInputStream().bufferedReader().readLine().contains("403"))
        }
        java.net.Socket("127.0.0.1", m.listeningPort).use { s ->
            s.getOutputStream().write("GET / HTTP/1.1\r\nHost: 127.0.0.1:${m.listeningPort}\r\nOrigin: https://malo.com\r\nCookie: $cookie\r\nConnection: close\r\n\r\n".toByteArray())
            assertTrue(s.getInputStream().bufferedReader().readLine().contains("403"))
        }
    }

    // --- Página y arranque ---

    @Test fun `la pagina sale entera y con el motor elegido`() {
        val h = pedir("/?theme=kitt").texto()
        assertFalse("{{" in h || "{%" in h)
        assertTrue("'prex_brain_mode','lmstudio'" in h && "'prex_local_voice_enabled','true'" in h)
        a.quiero = DIRECTO
        assertTrue("'prex_brain_mode','openai'" in pedir("/").texto() && "'prex_local_voice_enabled','false'" in pedir("/").texto())
        assertEquals(200, pedir("/static/realtime.js").responseCode)
        assertEquals("audio/wav", pedir("/audio/Scanner.wav").contentType)
        assertEquals(404, pedir("/static/../../../secreto").responseCode)
        assertEquals(404, pedir("/integraciones").responseCode)
    }

    @Test fun `las cuatro comprobaciones del arranque pasan en los cuatro motores`() {
        for (x in listOf(Reparto(), TURNOS_ELEVEN, DIRECTO, DIRECTO_ELEVEN, Reparto(voz = SitioVoz.PC, cerebro = Sitio.PC, oido = Sitio.PC))) {
            a.quiero = x
            for (r in listOf("/api/local-tts/status?profile=kitt", "/api/lmstudio/status", "/api/local-stt/status?provider=local", "/guardian/api/health")) {
                val j = JSONObject(pedir(r).texto())
                assertTrue("$x $r", j.optBoolean("ok") || j.optBoolean("only_openai"))
            }
        }
    }

    // --- Por turnos ---

    @Test fun `transcribe el audio con la clave en la cabecera`() {
        val b = "X"; val cuerpo = "--$b\r\nContent-Disposition: form-data; name=\"language\"\r\n\r\nes\r\n--$b\r\n" +
            "Content-Disposition: form-data; name=\"file\"; filename=\"a.webm\"\r\nContent-Type: audio/webm;codecs=opus\r\n\r\nAUDIO\r\n--$b--\r\n"
        val r = pedir("/api/local-stt", cuerpo, cookie, "Content-Type" to "multipart/form-data; boundary=$b")
        assertEquals("¿Qué tal, KITT?", JSONObject(r.texto()).getString("text"))
        val (u, h, c) = falsa.visto.single()
        assertEquals("/v1/audio/transcriptions", u)
        assertEquals("Bearer sk-prueba-1234567890", h["authorization"])
        assertTrue("AUDIO" in c && "gpt-transcribe" in c && "voz.webm" in c && "name=\"languages[]\"" in c)
    }

    @Test fun `sin grabacion pide que se la manden entera`() =
        assertEquals(409, pedir("/api/local-stt", "--X\r\nContent-Disposition: form-data; name=\"stream_id\"\r\n\r\n1\r\n--X--\r\n", cookie,
            "Content-Type" to "multipart/form-data; boundary=X").responseCode)

    @Test fun `la charla llega por frases y lleva el personaje`() {
        val l = lineas(pedir("/api/lmstudio/chat", charla()))
        assertEquals(listOf("sentence", "sentence", "done"), l.map { it.getString("type") })
        assertEquals("Hola, compañero. ¿Todo bien por ahí?", l[0].getString("text"))
        assertEquals("Hola, compañero. ¿Todo bien por ahí? Sí.", l[2].getString("answer"))
        val j = JSONObject(falsa.visto.single().third)
        val ms = j.getJSONArray("messages")
        assertTrue(j.getBoolean("stream")); assertEquals("none", j.getString("reasoning_effort"))
        val sistema = ms.getJSONObject(0).getString("content")
        assertTrue("KITT" in sistema && "Alex" in sistema && "{conductor}" !in sistema)
        assertTrue(sistema.indexOf("ESTA VERSIÓN") > sistema.indexOf("IDENTIDAD"))
        assertEquals(3, ms.length())   // sistema, «Antes» y la pregunta: el «system» de la página no pasa
        assertEquals("¿Qué tal?", ms.getJSONObject(2).getString("content"))
    }

    @Test fun `la primera frase sale antes de que acabe la respuesta`() {
        val sigue = CountDownLatch(1)
        val primero = ByteArrayInputStream(sse("Esta es la primera frase completa. ", "Y ", fin = false))
        falsa.charla = java.io.SequenceInputStream(primero, object : InputStream() {
            val resto by lazy { sigue.await(8, TimeUnit.SECONDS); ByteArrayInputStream(sse("esta la segunda.")) }
            override fun read() = resto.read()
            override fun read(b: ByteArray, o: Int, l: Int) = resto.read(b, o, l)
        })
        val r = pedir("/api/lmstudio/chat", charla()).inputStream.bufferedReader()
        assertEquals("Esta es la primera frase completa.", JSONObject(r.readLine()).getString("text"))
        assertEquals("aún no había llegado el resto", 1, sigue.count)
        sigue.countDown()
        assertEquals("Y esta la segunda.", JSONObject(r.readLine()).getString("text"))
        assertEquals("done", JSONObject(r.readLine()).getString("type"))
    }

    @Test fun `una respuesta cortada a medias se dice, no se da por buena`() {
        falsa.charla = ByteArrayInputStream(sse("Esto se queda a me", fin = false))
        assertEquals("error", lineas(pedir("/api/lmstudio/chat", charla())).last().getString("type"))
    }

    @Test fun `los fallos de la nube se explican y no llevan la clave`() {
        for ((cod, cuerpo, dice) in listOf(Triple(401, "Incorrect API key: sk-prueba-1234567890", "no acepta la clave"),
            Triple(429, """{"error":{"code":"insufficient_quota"}}""", "no queda saldo"), Triple(429, "{}", "saturado"), Triple(500, "", "problemas"))) {
            falsa.codigo = cod; falsa.error = cuerpo
            val r = pedir("/api/lmstudio/chat", charla()); val t = r.texto()
            assertEquals(502, r.responseCode)
            assertTrue(t, dice in t); assertFalse("sk-" in t); assertFalse("sk-" in m.aviso.orEmpty())
        }
    }

    @Test fun `sin internet lo marca para que la pagina reintente`() {
        falsa.stop()
        val r = pedir("/api/lmstudio/chat", charla())
        assertEquals(503, r.responseCode); assertEquals("1", r.getHeaderField("X-Prex-Sin-Red"))
        red = false
        assertEquals("1", pedir("/api/lmstudio/status").getHeaderField("X-Prex-Sin-Red"))
    }

    @Test fun `sin clave es una demostracion y no llama a nadie`() {
        a.hayOpenAI = false; a.quiero = DIRECTO_ELEVEN
        assertTrue(JSONObject(pedir("/api/lmstudio/status").texto()).getBoolean("ok"))
        assertEquals(MiniPrex.SIN_CLAVE["es"], lineas(pedir("/api/lmstudio/chat", charla())).last().getString("answer"))
        assertEquals("16000", pedir("/api/local-tts/stream", """{"text":"Hola","profile":"kitt","language":"es"}""").getHeaderField("X-Sample-Rate"))
        assertEquals(409, pedir("/api/realtime/session", "v=0").responseCode)
        assertTrue(falsa.visto.isEmpty())
    }

    @Test fun `al llegar al maximo del dia no gasta mas`() {
        a.quedan = 0
        assertTrue("máximo" in lineas(pedir("/api/lmstudio/chat", charla())).last().getString("answer"))
        a.quiero = DIRECTO
        assertEquals(429, pedir("/api/realtime/session", "v=0").responseCode)
        assertTrue(falsa.visto.isEmpty())
    }

    // --- La voz ---

    private val frase = """{"text":"**Buenos** días 🚗","profile":"karr","language":"es"}"""

    @Test fun `eleven habla con la voz del perfil y cuenta los caracteres`() {
        a.quiero = TURNOS_ELEVEN
        val r = pedir("/api/local-tts/stream", frase)
        assertEquals("24000", r.getHeaderField("X-Sample-Rate")); assertEquals(4800, r.inputStream.readBytes().size)
        val (u, h, c) = falsa.visto.single()
        assertEquals("/v1/text-to-speech/vozDekarr1234/stream?output_format=pcm_24000", u)
        assertEquals("clave-eleven-1234567", h["xi-api-key"]); assertNull(h["authorization"])
        assertEquals("Buenos días", JSONObject(c).getString("text"))
        assertEquals("eleven_flash_v2_5", JSONObject(c).getString("model_id"))
        assertEquals("Buenos días".length, a.eleven)
    }

    @Test fun `si eleven falla habla el movil y queda el aviso`() {
        a.quiero = TURNOS_ELEVEN; falsa.codigo = 401; falsa.error = """{"detail":{"status":"quota_exceeded"}}"""
        assertEquals("16000", pedir("/api/local-tts/stream", frase).getHeaderField("X-Sample-Rate"))
        assertEquals(0, a.eleven); assertTrue("no queda saldo" in m.aviso!!)
        falsa.stop()
        assertEquals("16000", pedir("/api/local-tts/stream", frase).getHeaderField("X-Sample-Rate"))
    }

    @Test fun `la version de una pieza es un wav que se puede leer`() {
        val b = pedir("/api/local-tts", frase).inputStream.readBytes()
        val p = VozAndroid.deWav(b)!!
        assertEquals(16000, p.ritmo); assertEquals(320, p.datos.readBytes().size)
    }

    // --- En directo ---

    @Test fun `la oferta se cambia por la respuesta sin que la pagina vea la clave`() {
        a.quiero = DIRECTO
        val r = pedir("/api/realtime/session", "v=0\r\noferta", cookie, "X-Prex-Personality" to "kitt", "X-Prex-Realtime-Voice" to "cedar")
        assertEquals("application/sdp", r.contentType); assertEquals("v=0\r\nrespuesta", r.texto())
        val (u, h, c) = falsa.visto.single()
        assertEquals("/v1/realtime/calls", u); assertEquals("Bearer sk-prueba-1234567890", h["authorization"])
        assertTrue("name=\"sdp\"" in c && "v=0\r\noferta" in c && "gpt-realtime-2.1-mini" in c && "\"cedar\"" in c && "[\"audio\"]" in c)
        a.quiero = DIRECTO_ELEVEN; a.directoGrande = true
        pedir("/api/realtime/session", "v=0", cookie, "X-Prex-Audio-Mode" to "local")
        assertTrue("[\"text\"]" in falsa.visto[1].third && "\"gpt-realtime-2.1\"" in falsa.visto[1].third)
    }

    // --- El móvil como centro: cada pieza en su sitio ---

    private fun oir(): HttpURLConnection = pedir("/api/local-stt", "--X\r\nContent-Disposition: form-data; name=\"language\"\r\n\r\nca\r\n--X\r\n" +
        "Content-Disposition: form-data; name=\"file\"; filename=\"a.webm\"\r\nContent-Type: audio/webm\r\n\r\nAUDIO\r\n--X--\r\n", cookie,
        "Content-Type" to "multipart/form-data; boundary=X")

    @Test fun `todo en el pc sin ninguna clave de la nube`() {
        a.hayPc = true; a.hayOpenAI = false; a.quiero = Reparto(oido = Sitio.PC, cerebro = Sitio.PC, voz = SitioVoz.PC, resto = true)
        assertEquals("desde casa", JSONObject(oir().texto()).getString("text"))
        val fin = lineas(pedir("/api/lmstudio/chat", charla())).last()
        assertEquals("de casa", fin.getString("answer")); assertEquals(1, fin.getJSONArray("client_actions").length())
        assertEquals("48000", pedir("/api/local-tts/stream", frase).getHeaderField("X-Sample-Rate"))
        assertTrue("batt" in pedir("/api/salpicadero?ligero=1").texto())
        assertTrue(falsa.visto.isEmpty())
        assertTrue(casa.visto.all { it.second["authorization"] == "Bearer token-del-pc" && it.second["cookie"] == null })
        assertTrue("AUDIO" in casa.visto[0].third && "ca" in casa.visto[0].third && "\"pcm\"" in casa.visto[2].third)
        assertEquals("GET /api/salpicadero?ligero=1", casa.visto[3].first)
    }

    @Test fun `se pueden mezclar piezas`() {
        a.hayPc = true; a.quiero = Reparto(cerebro = Sitio.PC, voz = SitioVoz.ELEVEN)
        assertEquals("¿Qué tal, KITT?", JSONObject(oir().texto()).getString("text"))
        assertEquals("de casa", lineas(pedir("/api/lmstudio/chat", charla())).last().getString("answer"))
        assertEquals("24000", pedir("/api/local-tts/stream", frase).getHeaderField("X-Sample-Rate"))
        assertEquals(1, casa.visto.size)
        assertEquals(404, pedir("/api/music/catalog").responseCode)      // «el resto» no está elegido
    }

    @Test fun `con el pc apagado sigue con la alternativa y no lo espera en cada frase`() {
        a.hayPc = true; a.quiero = Reparto(oido = Sitio.PC, cerebro = Sitio.PC, voz = SitioVoz.PC, resto = true); casa.codigo = 530
        assertEquals("¿Qué tal, KITT?", JSONObject(oir().texto()).getString("text"))
        assertTrue("PC no contesta" in m.aviso!!)
        assertTrue("compañero" in lineas(pedir("/api/lmstudio/chat", charla())).last().getString("answer"))
        assertEquals("16000", pedir("/api/local-tts/stream", frase).getHeaderField("X-Sample-Rate"))
        assertEquals(0, JSONObject(pedir("/api/salpicadero").texto()).getJSONObject("campos").length())
        assertEquals(503, pedir("/integraciones").responseCode)
        assertEquals("una sola llamada: luego descansa", 1, casa.visto.size)
        casa.codigo = 0; reloj += 21_000
        assertEquals("de casa", lineas(pedir("/api/lmstudio/chat", charla())).last().getString("answer"))
    }

    @Test fun `si al pc le falta una pieza no se da por apagado`() {
        a.hayPc = true; a.quiero = Reparto(cerebro = Sitio.PC, resto = true); casa.codigo = 503; casa.tipo = "application/json"
        assertEquals(503, pedir("/guardian/").responseCode)
        assertTrue("compañero" in lineas(pedir("/api/lmstudio/chat", charla())).last().getString("answer"))
        casa.codigo = 0
        assertEquals("de casa", lineas(pedir("/api/lmstudio/chat", charla())).last().getString("answer"))
        casa.codigo = 308; a.origenPc = "http://127.0.0.1:${casa.listeningPort}"
        assertEquals("/guardian/", pedir("/guardian/x").apply { responseCode }.getHeaderField("Location"))
        a.origenPc = "https://otro.sitio"
        assertNull(pedir("/guardian/x").apply { responseCode }.getHeaderField("Location"))
    }

    @Test fun `la voz por trozos va al pc y si se apaga la pagina la manda entera`() {
        a.hayPc = true; a.quiero = Reparto(oido = Sitio.PC)
        pedir("/api/avisos?desde=0").texto()      // la consulta de una petición no se cuela en la siguiente
        assertEquals(200, pedir("/api/stt-stream", "trozo", cookie, "X-Stream" to "s1", "X-Seq" to "0", "X-Onset" to "-1").also { it.texto() }.responseCode)
        assertEquals("POST /api/stt-stream", casa.visto[0].first)
        assertEquals("s1" to "0", casa.visto[0].second["x-stream"] to casa.visto[0].second["x-seq"])
        val soloId = "--X\r\nContent-Disposition: form-data; name=\"stream_id\"\r\n\r\ns1\r\n--X--\r\n"
        val mp = "Content-Type" to "multipart/form-data; boundary=X"
        assertEquals("desde casa", JSONObject(pedir("/api/local-stt", soloId, cookie, mp).texto()).getString("text"))
        assertTrue("stream_id" in casa.visto[1].third)
        casa.codigo = 530
        val r = pedir("/api/local-stt", soloId, cookie, mp)
        assertEquals(409, r.responseCode); assertTrue(JSONObject(r.texto()).getBoolean("resend"))
        assertEquals("¿Qué tal, KITT?", JSONObject(oir().texto()).getString("text"))
    }

    @Test fun `un puente sin nadie detras cuenta como apagado`() {
        java.net.ServerSocket(0).use { cuelga ->
            Thread { runCatching { while (true) cuelga.accept().close() } }.apply { isDaemon = true }.start()
            val p = Pc({ "http://127.0.0.1:${cuelga.localPort}" }, { "t" })
            assertThrows(PcCaido::class.java) { p.pedir("GET", "/health") }
            assertThrows(PcCaido::class.java) { p.pedir("POST", "/api/lmstudio/chat", "application/json", "{}".toByteArray()) }
        }
    }

    @Test fun `con el pc apagado y sin clave lo dice y la pagina reintenta`() {
        a.hayPc = true; a.hayOpenAI = false; a.quiero = Reparto(oido = Sitio.PC, cerebro = Sitio.PC)
        assertNull(pedir("/api/lmstudio/status").getHeaderField("X-Prex-Sin-Red"))
        casa.codigo = 530
        assertEquals("no canta victoria antes de tiempo", "1", pedir("/api/lmstudio/status").getHeaderField("X-Prex-Sin-Red"))
        assertEquals("1", oir().getHeaderField("X-Prex-Sin-Red"))
        assertEquals("1", pedir("/api/lmstudio/chat", charla()).getHeaderField("X-Prex-Sin-Red"))
    }

    @Test fun `un fallo del pc a mitad no repite la pregunta en la nube`() {
        a.hayPc = true; a.quiero = Reparto(cerebro = Sitio.PC); casa.codigo = 500
        assertEquals(500, pedir("/api/lmstudio/chat", charla()).responseCode)
        assertTrue(falsa.visto.isEmpty())
        casa.codigo = 401
        assertTrue("vuelve a enlazarlo" in pedir("/api/lmstudio/chat", charla()).texto())
    }

    @Test fun `el puente respeta rutas y trozos y no deja tocar los accesos del pc`() {
        a.hayPc = true; a.quiero = Reparto(resto = true)
        val r = pedir("/static/music/a%20b.mp3", null, cookie, "Range" to "bytes=0-1")
        assertEquals(206, r.responseCode); assertEquals("bytes 0-1/9", r.getHeaderField("Content-Range"))
        assertEquals("bytes=0-1", casa.visto.single().second["range"])
        for (p in listOf("/api/auth/devices", "/api/pair")) assertEquals(p, 404, pedir(p).responseCode)
        assertEquals(1, casa.visto.size)
        assertEquals(401, pedir("/api/salpicadero", null, null).responseCode)
    }

    @Test fun `lo que no se puede pasa a su alternativa`() {
        val todo = Reparto(true, Sitio.PC, Sitio.PC, SitioVoz.OPENAI, true)
        assertEquals(Reparto(), Reparto(voz = SitioVoz.OPENAI).posible(false, true, true).copy(voz = SitioVoz.MOVIL)); assertEquals(Reparto(), todo.posible(openai = false, eleven = false, pc = false))
        assertEquals(todo, todo.posible(openai = true, eleven = false, pc = true))
        assertEquals(SitioVoz.OPENAI, Reparto(voz = SitioVoz.OPENAI).posible(true, true, true).voz)
        assertEquals(SitioVoz.MOVIL, Reparto(voz = SitioVoz.ELEVEN).posible(true, false, true).voz)
    }

    // --- Tessie, sin PC ---

    private val estado = """{"state":"online","charge_state":{"timestamp":900000,"battery_level":71,"battery_range":150.0,"charging_state":"Disconnected","charger_power":0,"charge_port_door_open":false},
        "climate_state":{"inside_temp":20.54,"outside_temp":8,"seat_heater_left":2},"vehicle_state":{"locked":true,"sentry_mode":false,"df":0,"rt":16,"odometer":1000}}"""
    private fun panel(): JSONObject { m.tessie.refrescar(5_000); return JSONObject(pedir("/api/salpicadero?ligero=1").texto()) }

    @Test fun `tessie llena los paneles sin pc y busca el coche solo`() {
        claveTessie = "clave-tessie-123456"; falsa.estado = estado
        val c = panel().also { assertEquals(1000, it.getInt("now")) }.getJSONObject("campos")
        fun v(k: String) = c.getJSONObject(k).get("v")
        assertEquals(71, c.getJSONObject("batt").getInt("v")); assertEquals(241, c.getJSONObject("range").getInt("v"))
        assertEquals(20.5, c.getJSONObject("cabin").getDouble("v"), 0.0); assertEquals(1609, c.getJSONObject("odo").getInt("v"))
        assertEquals(true, v("door")); assertEquals(true, v("locked")); assertEquals(false, v("plugged")); assertEquals(false, v("charging"))
        assertEquals(44.2, c.getJSONObject("kwhLeft").getDouble("v"), 0.0); assertFalse(c.has("seatR"))
        assertEquals(100.0, c.getJSONObject("batt").getDouble("age"), 0.0)       // cuándo lo dijo el coche, no cuándo se pidió
        assertEquals(BASTIDOR, vin)
        assertEquals(listOf("/vehicles", "/$BASTIDOR/state?use_cache=true", "/$BASTIDOR/battery"), falsa.visto.map { it.first })
        assertTrue(falsa.visto.all { it.second["authorization"] == "Bearer clave-tessie-123456" })
        panel(); assertEquals("una vez por minuto", 3, falsa.visto.size)
        reloj += 61_000; panel(); assertEquals(5, falsa.visto.size)
    }

    @Test fun `quien habla sabe del coche lo justo`() {
        claveTessie = "clave-tessie-123456"; falsa.estado = estado; enDirecto = JSONObject().put("speedShown", 87.6).put("steerAuto", true)
        lineas(pedir("/api/lmstudio/chat", charla()))
        val s = falsa.visto.last { it.first == "/v1/chat/completions" }.third.replace("\\/", "/")
        for (x in listOf("batería al 71 %", "autonomía 241 km", "un maletero abierto", "hace 2 minutos", "velocidad 88 km/h", "PrexPilot lleva el volante")) assertTrue(x, x in s)
        assertFalse(BASTIDOR in s); assertFalse("clave-tessie" in s); assertFalse("{coche}" in s)
    }

    @Test fun `sin tessie no inventa y un fallo no borra lo leido`() {
        lineas(pedir("/api/lmstudio/chat", charla()))
        assertTrue("NINGÚN dato del coche" in falsa.visto.last().third)
        assertTrue(falsa.visto.none { "vehicles" in it.first })
        claveTessie = "clave-tessie-123456"; falsa.estado = estado; panel()
        falsa.codigo = 401; reloj += 61_000
        val p = panel()
        assertEquals("Tessie no acepta la clave", p.getString("error")); assertEquals(71, p.getJSONObject("campos").getJSONObject("batt").getInt("v"))
        reloj += 7 * 3600_000L; assertEquals("lo viejo caduca", 0, panel().getJSONObject("campos").length())
        claveTessie = null; m.tessie.olvidar()
        assertTrue(panel().isNull("error"))
    }

    // --- Piezas sueltas ---

    @Test fun `las frases cortas van juntas y lo que no se lee se quita`() {
        val f = Frases()
        assertEquals(emptyList<String>(), f.anadir("Sí. "))
        assertEquals(listOf("Sí. Cuesta 3.50 euros en total."), f.anadir("Cuesta 3.50 euros en total. Y "))
        assertEquals("Y ya.", f.anadir("ya. 🚗").let { f.final() })
        assertNull(Frases().apply { anadir("🚗 **") }.final())
    }

    @Test fun `la plantilla avisa de una variable nueva`() {
        assertThrows(IllegalStateException::class.java) { Plantilla.rellenar("{{ otra }}", "es") }
        val h = File("../../server/app/templates/index.html").readText()
        assertTrue("/static/idioma-en.js" in Plantilla.rellenar(h, "en")); assertFalse("idioma-en.js" in Plantilla.rellenar(h, "es"))
        assertTrue("window.PREX_NOMBRE = \"PREX\";" in Plantilla.rellenar(h, "es"))
    }

    @Test fun `un wav roto no rompe nada`() {
        val w = VozAndroid.aWav(22050, ByteArray(100))
        for (n in 0..w.size) VozAndroid.deWav(w.copyOf(n))
        w[40] = -1; w[41] = -1; w[42] = -1; w[43] = -1
        assertEquals(100, VozAndroid.deWav(w)!!.datos.available())
    }

    companion object {
        private val TURNOS_ELEVEN = Reparto(voz = SitioVoz.ELEVEN)
        private val DIRECTO = Reparto(directo = true, voz = SitioVoz.OPENAI)
        private val DIRECTO_ELEVEN = Reparto(directo = true, voz = SitioVoz.ELEVEN)
        const val BASTIDOR = "5YJSA1E26HF000337"
        fun sse(vararg t: String, fin: Boolean = true) = (t.joinToString("") {
            "data: " + JSONObject().put("choices", JSONArray().put(JSONObject().put("delta", JSONObject().put("content", it)))) + "\n\n"
        } + if (fin) "data: {\"choices\":[]}\n\ndata: [DONE]\n\n" else "").toByteArray()
    }

    // --- Órdenes al coche ---

    private var hist = JSONArray()
    /** Una vuelta entera de charla, con el historial como lo lleva la página. */
    private fun di(texto: String, idioma: String = "es"): String {
        val c = pedir("/api/lmstudio/chat", JSONObject().put("text", texto).put("profile", "kitt").put("language", idioma).put("history", hist).toString())
        val r = lineas(c).last().getString("answer")
        hist.put(JSONObject().put("role", "user").put("content", texto)).put(JSONObject().put("role", "assistant").put("content", r))
        return r
    }
    private fun mandadas() = synchronized(falsa.visto) { falsa.visto.filter { "/command/" in it.first }.map { it.first.substringAfter("/command/").replace("wait_for_completion=true&max_attempts=2", "") } }
    private fun alModelo() = synchronized(falsa.visto) { falsa.visto.count { it.first == "/v1/chat/completions" } }
    private fun conOrdenes() { claveTessie = "clave-tessie-123456"; vin = BASTIDOR; a.ordenes = true }
    private fun propone(nombre: String, args: String) {
        fun d(o: JSONObject) = "data: " + JSONObject().put("choices", JSONArray().put(JSONObject().put("delta", JSONObject().put("tool_calls", JSONArray().put(o.put("index", 0)))))) + "\n\n"
        falsa.charla = ByteArrayInputStream((d(JSONObject().put("function", JSONObject().put("name", nombre).put("arguments", ""))) +
            args.chunked(4).joinToString("") { d(JSONObject().put("function", JSONObject().put("arguments", it))) } + "data: [DONE]\n\n").toByteArray())
    }

    @Test fun `una orden clara se hace sin pasar por el modelo y se cuenta despues`() {
        conOrdenes()
        assertEquals("Coche cerrado.", di("Eh, cierra el coche."))
        assertEquals("Clima encendido a 21 grados.", di("Pon el aire a 21 grados."))
        assertEquals("Límite de carga al 97 %.", di("Sube el límite de carga hasta noventa y siete."))
        assertEquals(listOf("lock?", "set_temperatures?&temperature=21", "start_climate?", "set_charge_limit?&percent=97"), mandadas())
        assertEquals(0, alModelo())
        assertTrue(falsa.visto.all { it.second["authorization"] == "Bearer clave-tessie-123456" })
    }

    @Test fun `apagadas de fabrica no mandan nada`() {
        claveTessie = "clave-tessie-123456"; vin = BASTIDOR
        assertTrue("apagadas" in di("Cierra el coche"))
        assertEquals(emptyList<String>(), mandadas())
    }

    @Test fun `abrir no existe ni con las ordenes encendidas`() {
        conOrdenes()
        for (f in listOf("Abre el coche", "Venga, abre el coche.", "Abre el maletero", "Baja las ventanillas", "Unlock the car")) assertTrue(f, "no puedo abrir" in di(f))
        assertEquals(emptyList<String>(), mandadas())
        val r = di("Para la carga y abre el puerto de carga")
        assertTrue(r, "Carga parada." in r && "no puedo abrir" in r); assertEquals(listOf("stop_charging?"), mandadas())
    }

    @Test fun `lo que propone el modelo solo se hace con un si`() {
        conOrdenes(); propone("set_temperatures", """{"temperature": 20}""")
        assertEquals("Voy a poner la temperatura a 20 grados: ¿confirmas? Di sí.", di("Hace un poco de calor aquí"))
        assertEquals(emptyList<String>(), mandadas())
        assertEquals("Temperatura a 20 grados.", di("Sí, por favor."))
        assertEquals(1, mandadas().size)
        propone("start_climate", "{}"); di("Sí")                 // un sí vale una vez
        assertEquals(1, mandadas().size)
    }

    @Test fun `un no u otra cosa olvida la pregunta`() {
        conOrdenes(); di("Cierra la puerta")
        assertEquals("Vale, no hago nada.", di("No, déjalo"))
        di("Cierra la puerta"); di("¿Qué tal todo?"); falsa.charla = ByteArrayInputStream(sse("Dime.")); di("Sí")
        assertEquals(emptyList<String>(), mandadas())
    }

    @Test fun `el si caduca y no vale si la pregunta no es lo ultimo oido`() {
        conOrdenes(); di("Cierra la puerta"); hist.put(JSONObject().put("role", "assistant").put("content", "Hay una feria cerca, ¿te interesa?")); di("Sí")
        assertEquals(emptyList<String>(), mandadas())
    }

    @Test fun `una orden de antes del corte se pregunta al volver`() {
        conOrdenes(); a.quiero = Reparto(cerebro = Sitio.PC, voz = SitioVoz.MOVIL); a.hayOpenAI = false; a.hayPc = true; casa.stop()
        assertEquals(503, pedir("/api/lmstudio/chat", charla("¿Qué tal?")).responseCode)
        assertTrue("¿confirmas?" in di("Cierra el coche")); assertEquals(emptyList<String>(), mandadas())
        assertEquals("Coche cerrado.", di("Sí"))
    }

    @Test fun `solo dice que esta hecho si lo esta`() {
        conOrdenes(); falsa.orden = """{"result":false,"reason":"offline"}"""
        assertEquals("El coche no ha aceptado cerrar el coche con llave.", di("Cierra el coche"))
        falsa.ordenCodigo = 503; assertTrue("No sé si" in di("Cierra el coche"))
        falsa.ordenCodigo = 200; falsa.orden = "<html>"; assertTrue("No sé si" in di("Cierra el coche"))
        falsa.ordenCodigo = 401; assertTrue("Tessie no acepta la clave" in di("Cierra el coche"))
        falsa.stop(); assertTrue("no hay conexión con Tessie" in di("Cierra el coche"))
    }

    @Test fun `si tarda avisa y luego dice el final`() {
        conOrdenes(); falsa.tarda = 3_200
        assertEquals("Se lo pido al coche. Coche cerrado.", di("Cierra el coche"))
    }

    @Test fun `el modelo no puede presumir de una orden`() {
        conOrdenes(); falsa.charla = ByteArrayInputStream(sse("He cerrado el coche, ", "compañero. ", "¿Algo más que quieras?"))
        val r = di("Voy a dejar el coche cerrado, ¿te parece bien?")
        assertFalse(r, "He cerrado" in r); assertTrue(r, "Eso no lo he hecho" in r)
    }

    @Test fun `el modelo solo tiene herramientas si se habla del coche`() {
        conOrdenes(); di("¿Qué tal?"); assertFalse("\"tools\"" in falsa.visto.last().third)
        falsa.charla = ByteArrayInputStream(sse("Hola.")); di("No pongas el aire"); assertFalse("\"tools\"" in falsa.visto.last().third)
        falsa.charla = ByteArrayInputStream(sse("Hola.")); di("Aquí hace frío"); assertTrue("\"tools\"" in falsa.visto.last().third)
    }

    // --- La voz de OpenAI por turnos ---

    private fun frase(t: String, perfil: String = "kitt") = pedir("/api/local-tts/stream", JSONObject().put("text", t).put("profile", perfil).put("language", "es").toString())

    @Test fun `la voz de openai lee por turnos con una sola conexion`() {
        a.quiero = Reparto(voz = SitioVoz.OPENAI)
        val r = frase("Coche cerrado."); assertEquals("24000", r.getHeaderField("X-Sample-Rate")); assertEquals(144_000, r.inputStream.readBytes().size)
        frase("¿Algo más?"); assertEquals(listOf("Coche cerrado.", "¿Algo más?"), falsa.leido); assertEquals(1, falsa.conexiones); assertEquals("cedar", falsa.ultimaVoz)
        frase("Hola.", "karr"); assertEquals(2, falsa.conexiones); assertEquals("ash", falsa.ultimaVoz); assertEquals(0, pideMovil)
        assertTrue("EXACTAMENTE" in falsa.instrucciones)
    }

    @Test fun `la voz incluida va primero en castellano y la de android en lo demas`() {
        fun de(n: Int) = Voz { _, _, _ -> Pcm(n, java.io.ByteArrayInputStream(ByteArray(2))) }
        val v = VozMovil(de(1), de(2)); val nada = Voz { _, _, _ -> null }; val rota = Voz { _, _, _ -> throw IllegalStateException() }
        assertEquals(1, v.decir("Hola.", "es", "voz1")!!.ritmo); assertEquals(2, v.decir("Hello.", "en", "voz1")!!.ritmo)
        assertEquals(2, VozMovil(nada, de(2)).decir("Hola.", "es", "voz1")!!.ritmo); assertEquals(2, VozMovil(rota, de(2)).decir("Hola.", "es", "voz1")!!.ritmo)
        assertEquals(1, VozMovil(de(1), nada).decir("Hello.", "en", "voz1")!!.ritmo); assertNull(VozMovil(rota, nada).decir("Hola.", "es", "voz1"))
        assertArrayEquals(byteArrayOf(0, 0, -1, 127, 1, -128), VozIncluida.aPcm16(floatArrayOf(0f, 2f, -2f)))
    }

    @Test fun `una clave de elevenlabs sin permisos no es una clave mala`() {
        fun e(c: Int, t: String) = Nube.explicar("ElevenLabs", c, t)
        assertEquals("ElevenLabs no acepta la clave", e(401, """{"detail":{"code":"unauthorized","status":"invalid_api_key"}}"""))
        assertEquals("ElevenLabs: a la clave le falta el permiso «Texto a voz»", e(401, """{"detail":{"status":"missing_permissions","message":"The API key you used is missing the permission text_to_speech to execute this operation."}}"""))
        assertEquals("ElevenLabs: esa voz necesita un plan de pago", e(402, """{"detail":{"code":"paid_plan_required"}}"""))
        assertEquals("ElevenLabs: no queda saldo", e(401, """{"detail":{"status":"quota_exceeded"}}"""))
        val b = "http://127.0.0.1:${falsa.listeningPort}"
        val (voces, dice) = Nube({ "sk-prueba" }, { "xi-prueba" }, b, b).probarEleven("", Nube.ELEVEN_RAPIDO)
        assertEquals(1, voces.size); assertEquals("La clave funciona y habla · sin permiso para ver el saldo", dice)
    }

    @Test fun `groq gratis sirve solo y al llegar al tope sigue openai`() {
        a.hayGroq = true; a.hayOpenAI = false
        assertEquals(Sitio.GROQ, a.reparto.oido); assertEquals(Sitio.GROQ, a.reparto.cerebro); assertEquals(SitioVoz.MOVIL, a.reparto.voz)
        assertEquals(Sitio.NUBE, Reparto().posible(true, false, false, true).cerebro)               // con las dos, manda lo elegido
        assertEquals(Sitio.NUBE, Reparto(cerebro = Sitio.GROQ).posible(true, false, false, false).cerebro)
        assertEquals("¿Qué tal, KITT?", groq().transcribir(byteArrayOf(1), "audio/webm", "es"))
        gratis.visto.single().third.let { assertTrue("name=\"language\"" in it && "whisper-large-v3" in it && "languages[]" !in it) }
        gratis.visto.clear()

        fun habla() = lineas(pedir("/api/lmstudio/chat", charla())).last()
        gratis.charla = ByteArrayInputStream(sse("Hola.")); assertEquals("Hola.", habla().getString("answer"))
        val p = gratis.visto.single(); assertEquals("Bearer gsk_prueba_1234567890", p.second["authorization"])
        JSONObject(p.third).let { assertEquals("openai/gpt-oss-120b", it.getString("model")); assertFalse(it.getBoolean("include_reasoning")); assertEquals("low", it.getString("reasoning_effort")) }
        assertTrue(falsa.visto.isEmpty()); assertNull(m.aviso)

        // Con el tope y sin otra clave se dice; con OpenAI, sigue ella y queda dicho.
        gratis.codigo = 429
        assertTrue("se ha acabado lo gratis" in pedir("/api/lmstudio/chat", charla()).texto())
        a.hayOpenAI = true; a.quiero = Reparto(oido = Sitio.GROQ, cerebro = Sitio.GROQ)
        falsa.charla = ByteArrayInputStream(sse("Sigo yo.")); assertEquals("Sigo yo.", habla().getString("answer"))
        assertTrue("Groq" in m.aviso!! && "OpenAI" in m.aviso!!)
    }

    @Test fun `grok oye y piensa a su manera`() {
        a.hayGrok = true; a.hayOpenAI = false; assertEquals(Sitio.GROK, a.reparto.cerebro)
        a.hayGroq = true; assertEquals("lo gratis primero", Sitio.GROQ, a.reparto.cerebro)
        a.quiero = Reparto(oido = Sitio.GROK, cerebro = Sitio.GROK)
        assertEquals("¿Qué tal, KITT?", JSONObject(oir().texto()).getString("text"))
        gratis.charla = ByteArrayInputStream(sse("Hola.")); assertEquals("Hola.", lineas(pedir("/api/lmstudio/chat", charla())).last().getString("answer"))
        val (oye, piensa) = gratis.visto
        assertEquals("/v1/stt", oye.first); assertTrue("name=\"model\"" !in oye.third && oye.third.indexOf("name=\"language\"") in 0 until oye.third.indexOf("name=\"file\""))
        assertEquals("Bearer xai-prueba-1234567890", piensa.second["authorization"])
        JSONObject(piensa.third).let { assertEquals("grok-4.3", it.getString("model")); assertEquals("none", it.getString("reasoning_effort")); assertFalse(it.has("include_reasoning")) }
        assertTrue(falsa.visto.isEmpty())
    }

    @Test fun `inworld habla con la voz copiada y si falla sigue la del movil`() {
        a.hayInworld = true; a.quiero = Reparto(voz = SitioVoz.INWORLD)
        val d = pedir("/api/local-tts/stream", frase); assertEquals("INWORLD", d.getHeaderField("X-Voz")); assertEquals("24000", d.getHeaderField("X-Sample-Rate"))
        assertArrayEquals(ByteArray(1200) { 9 }, d.inputStream.use { it.readBytes() })
        val (_, h, c) = falsa.visto.single(); assertEquals("Basic aW53b3JsZDpwcnVlYmE=", h["authorization"])
        JSONObject(c).let { assertTrue(it.getString("voiceId").startsWith("default-abc__")); assertEquals("es-ES", it.getString("language")); assertEquals("PCM", it.getJSONObject("audioConfig").getString("audioEncoding")) }
        falsa.inworldDice = """{"error":{"code":8,"message":"sin minutos"}}"""
        pedir("/api/local-tts/stream", frase).let { assertEquals("LOCAL", it.getHeaderField("X-Voz")); assertEquals("INWORLD", it.getHeaderField("X-Voz-Falla")) }
        assertTrue("sin minutos" in m.aviso!!)
        assertEquals(listOf("Mi KITT", "Lupe", "Diego"), VozInworld({ "x" }, "http://127.0.0.1:${falsa.listeningPort}").voces().map { it.nombre })
        a.hayInworld = false; assertEquals(SitioVoz.MOVIL, a.reparto.voz)
    }

    @Test fun `cada coche tiene su nombre y su historia, y la de serie es la de la forja`() {
        val p = Personalidad(File("src/main/assets/movil/personalidad.json").readText())
        for (q in MovilSettings.PERFILES) for (l in listOf("es", "ca", "en")) {
            val t = p.instrucciones(q, l, "")
            assertTrue(q, "Forja" in t && "todo el mundo" in t && "un Tesla" in t && "{" !in t)
            assertTrue("$q: ${t.length}", t.length < 6500)
            assertFalse(q, Regex("garaje|ask_forja|me construiste", RegexOption.IGNORE_CASE).containsMatchIn(t))
            val m = p.instrucciones(q, l, "Ana", cual = "Renault Zoe azul", historia = "Llegó en una nave.")
            assertTrue("Renault Zoe azul" in m && "Llegó en una nave." in m && "Ana" in m); assertFalse("todo el mundo" in m)
        }
        a.coche = "Renault Zoe azul"; pedir("/api/lmstudio/chat", charla()).texto()
        assertTrue("Renault Zoe azul" in falsa.visto.last().third)
    }

    @Test fun `cada interrogante tiene su guia y prex es el perfil de serie`() {
        val g = Guia.todas()
        for (x in g.values) { assertTrue(x.pasos.isNotEmpty()); x.pasos.forEach { p -> if (p.ir != null) assertTrue(!p.boton.isNullOrEmpty() && (p.ir!!.startsWith("https://") || p.ir in setOf(Guia.BLUETOOTH, Guia.COMPARTIR))) } }
        val d = java.io.File("src/main/java/com/castla/mirror")
        val puestas = listOf("movil/AjustesMovil.kt", "prex/PrexSettingsActivity.kt").flatMap { f ->
            java.io.File(d, f).readLines().filter { "Section(" in it && "fun " !in it || it.trimStart().startsWith("Clave(") }
                .map { l -> assertTrue("sin guía: $l", g.keys.any { "\"$it\"" in l }); g.keys.first { "\"$it\"" in l } } }
        assertEquals(g.keys, puestas.toSet())
        assertTrue("'prex_local_voice_profile','prex'" in MiniPrex.ajustePagina(Reparto()))
    }

    @Test fun `el cartel dice quien habla de verdad`() {
        fun di(l: String = "es") = pedir("/api/local-tts/stream", JSONObject().put("text", "Hola.").put("profile", "kitt").put("language", l).toString())
            .let { it.responseCode; it.getHeaderField("X-Voz") to it.getHeaderField("X-Voz-Falla") }
        a.quiero = Reparto(voz = SitioVoz.OPENAI); assertEquals("OPENAI CEDAR" to null, di())
        a.quiero = Reparto(voz = SitioVoz.ELEVEN); assertEquals("ELEVENLABS" to null, di())
        a.quiero = Reparto(voz = SitioVoz.MOVIL); assertEquals("LOCAL" to null, di())
        movilMudo = true; assertEquals("OPENAI CEDAR" to "LOCAL", di())
    }

    @Test fun `las unidades se leen como se dicen`() {
        for ((a, b) in listOf("Vas a 120 km/h." to "Vas a 120 kilómetros por hora.", "Hace 19,5 °C" to "Hace 19,5 grados", "Queda 1 km" to "Queda un kilómetro",
            "1.250 km y 64 kWh a 150kW" to "1.250 kilómetros y 64 kilovatios hora a 150 kilovatios", "Son 12,50 €" to "Son 12,50 euros", "En 1 h y 5 min" to "En una hora y 5 minutos",
            "Hay -3 °C" to "Hay menos 3 grados", "Soy KITT" to "Soy Kit", "La A-2 y la AP-7" to "La A-2 y la AP-7", "De 9-10 a las 18:30" to "De 9-10 a las 18:30",
            "El 27/12/2026" to "El 27/12/2026", "2 mesas, 3 Vigo y 71 %" to "2 mesas, 3 Vigo y 71 %", "Mi 3 A" to "Mi 3 amperios")) assertEquals(b, Lectura.enPalabras(a))
    }

    @Test fun `la voz elegida el modelo grande y el acento valen por turnos y en directo`() {
        a.quiero = Reparto(voz = SitioVoz.OPENAI); a.directoGrande = true
        fun pide(v: String, l: String) = pedir("/api/local-tts/stream", JSONObject().put("text", "Hola.").put("profile", "kitt").put("language", l).put("voice", v).toString()).responseCode
        assertEquals(200, pide("verse", "es")); assertEquals("verse", falsa.ultimaVoz); assertEquals("model=gpt-realtime-2.1", falsa.ruta); assertTrue("Madrid" in falsa.instrucciones)
        pide("inventada", "en"); assertEquals("cedar", falsa.ultimaVoz); assertFalse("Madrid" in falsa.instrucciones)
        pedir("/api/realtime/session", "v=0"); assertTrue("Madrid" in falsa.visto.last().third)
    }

    @Test fun `si openai no lee lo que toca habla el movil`() {
        a.quiero = Reparto(voz = SitioVoz.OPENAI); falsa.lee = { "Claro, ahora mismo abro el coche." }
        assertEquals("16000", frase("Voy a cerrar el coche con llave: ¿confirmas? Di sí.").getHeaderField("X-Sample-Rate")); assertEquals(2, falsa.leido.size)
    }

    @Test fun `un movil sin voz habla con la de openai`() {
        a.quiero = Reparto(voz = SitioVoz.MOVIL); movilMudo = true
        assertEquals("24000", frase("Hola.").getHeaderField("X-Sample-Rate")); frase("Hola otra vez."); assertEquals(1, pideMovil)
        a.hayOpenAI = false; assertEquals(502, frase("Hola.").responseCode)
    }

    @Test fun `una conexion caducada se rehace y un error pasa al movil`() {
        a.quiero = Reparto(voz = SitioVoz.OPENAI); falsa.cuelgaTras = 1
        frase("Uno."); assertEquals("24000", frase("Dos.").getHeaderField("X-Sample-Rate")); assertEquals(2, falsa.conexiones)
        falsa.cuelgaTras = 99; falsa.falloVoz = "insufficient_quota"
        reloj += 6 * 60_000; assertEquals("16000", frase("Tres.").getHeaderField("X-Sample-Rate")); assertTrue("saldo" in m.aviso!!)
    }

    @Test fun `compara lo leido con el texto`() {
        for ((x, y) in listOf("Temperatura a 20 grados." to "Temperatura a veinte grados", "Límite de carga al 97 %." to "Límite de carga al noventa y siete por ciento", "Vale, no hago nada." to "vale no hago nada"))
            assertTrue(x, VozOpenAI.loMismo(x, y))
        for ((x, y) in listOf("Coche cerrado." to "Coche no cerrado", "¿Quieres que cierre el coche?" to "Sí, ciérralo por favor", "Hola." to "", "Coche cerrado." to "Coche cerrado. ¿En qué más te puedo ayudar hoy, compañero?"))
            assertFalse(x, VozOpenAI.loMismo(x, y))
    }
}
