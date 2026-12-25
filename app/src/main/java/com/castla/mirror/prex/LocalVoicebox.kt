package com.castla.mirror.prex

import android.content.Context
import android.net.Uri
import android.webkit.WebResourceResponse
import java.io.ByteArrayInputStream
import java.io.FileNotFoundException

/**
 * El voicebox sin red (paso A del modo sin conexión). La app lleva una copia de la página del servidor
 * (assets/voicebox, copiada al compilar desde server/app) y la sirve ella misma en [ORIGIN], un nombre reservado
 * de Android que nunca sale a la red. Lo que la página pide al servidor y aquí no existe (conversación, voz de
 * PREX, Tessie…) contesta «sin red» con claridad; los datos del coche llegan como siempre por [LocalCarPush].
 * */
object LocalVoicebox {
    const val ORIGIN = "https://appassets.androidplatform.net"
    private const val HOST = "appassets.androidplatform.net"

    /** Las comprobaciones del arranque (startup.js): sin ellas el arranque esperaría 5 min a que estén las cuatro. */
    private val ARRANQUE = setOf("/api/local-tts/status", "/api/lmstudio/status", "/api/local-stt/status", "/guardian/api/health")

    fun isLocal(url: String?): Boolean = url != null && Uri.parse(url).host == HOST

    fun url(theme: String): String = ORIGIN + VoiceboxWeb.path(theme, carrusel = true)

    /** Qué contestar a [path]: un fichero de assets, un JSON fijo o null (no es nuestro). Sin Android, para los tests. */
    sealed class Respuesta {
        data class Fichero(val asset: String, val mime: String) : Respuesta()
        data class Json(val status: Int, val body: String) : Respuesta()
        /** Una página que dice que eso necesita la Forja (Guardián y Atlas con ALT + MPI). */
        data class Html(val status: Int, val body: String) : Respuesta()
        /** La música copiada al móvil ([MusicaLocal]). */
        data class Musica(val path: String) : Respuesta()
        object Catalogo : Respuesta()
    }

    fun responder(path: String): Respuesta {
        val p = path.ifEmpty { "/" }
        return when {
            p == "/" || p == "/index.html" -> Respuesta.Fichero("voicebox/index.html", "text/html")
            p.contains("..") -> Respuesta.Json(404, """{"ok":false}""")
            p.startsWith("/static/music/") -> Respuesta.Musica(p)
            p == "/api/music/catalog" -> Respuesta.Catalogo
            p.startsWith("/static/") || p.startsWith("/audio/") -> Respuesta.Fichero("voicebox" + p, mime(p))
            // ALT + OIL PRESS cambia de perfil si su voz está lista; sin red cada perfil tiene su frase grabada.
            p == "/api/local-tts/status" -> Respuesta.Json(200, """{"ok":true,"offline":true,"reference_ready":true}""")
            p in ARRANQUE -> Respuesta.Json(200, """{"ok":true,"offline":true}""")
            p == "/integraciones" || p.startsWith("/guardian/") -> Respuesta.Html(503, SIN_RED_HTML)
            else -> Respuesta.Json(503, """{"ok":false,"offline":true,"error":"Sin red: solo funcionan las órdenes fijas"}""")
        }
    }

    fun intercept(context: Context, url: Uri, requestOrigin: String? = null): WebResourceResponse? {
        if (url.host != HOST) return null
        val settings = PrexSettings(context)
        val cab = cabeceras(requestOrigin, listOf(settings.serverOrigin, settings.tailnetOrigin, ORIGIN))
        fun json(status: Int, body: String) = json(status, body, cab)
        return when (val r = responder(url.path.orEmpty())) {
            is Respuesta.Fichero -> try {
                WebResourceResponse(r.mime, if (r.mime.startsWith("text/") || r.mime.endsWith("javascript")) "UTF-8" else null,
                    200, "OK", cab, context.assets.open(r.asset))
            } catch (_: FileNotFoundException) {
                json(404, """{"ok":false}""")
            }
            is Respuesta.Json -> json(r.status, r.body)
            is Respuesta.Html -> WebResourceResponse("text/html", "UTF-8", r.status, "Offline", cab,
                ByteArrayInputStream(r.body.toByteArray()))
            is Respuesta.Catalogo -> json(200, MusicaLocal.catalogoJson(context))
            is Respuesta.Musica -> MusicaLocal.fichero(context, r.path)?.let {
                WebResourceResponse(mime(it.name), null, 200, "OK", cab, it.inputStream())
            } ?: json(404, """{"ok":false,"error":"Esa canción no está copiada en el móvil"}""")
        }
    }

    /** El intermediario de la página (sw-prex.js) pide aquí desde el origen de PREX: sin estas cabeceras el navegador
     *  no le dejaría leer la respuesta ni saber que viene de la copia (X-Prex-Sin-Red). */
    private const val SIN_RED_HTML = """<!doctype html><meta charset="utf-8"><meta name="viewport" content="width=device-width">
<body style="margin:0;background:#07110d;color:#ffe228;font:bold 26px Arial,sans-serif;display:flex;align-items:center;justify-content:center;height:90vh;text-align:center;padding:0 24px">
Sin conexión con la Forja.<br>Guardián y Atlas vuelven cuando vuelva la conexión.</body>"""

    /** El interceptor del service worker es común a toda la app (también al navegador del Tesla), así que con «*» una web
     * cualquiera podría leer el catálogo y la música copiados. Solo los orígenes de PREX pueden leer la respuesta; sin
     * cabecera Origin (misma página o no-cors, respuesta opaca) se deja «*». Puro, para tests. */
    fun cabeceras(requestOrigin: String?, permitidos: List<String>): Map<String, String> {
        val o = requestOrigin?.trim().orEmpty()
        val permitido = when {
            o.isEmpty() -> "*"
            permitidos.any { it.isNotEmpty() && PrexUrl.sameOrigin(o, it) } -> o
            else -> null
        }
        return if (permitido == null) CABECERAS - "Access-Control-Allow-Origin" - "Access-Control-Expose-Headers"
        else CABECERAS + ("Access-Control-Allow-Origin" to permitido) + if (permitido != "*") mapOf("Vary" to "Origin") else emptyMap()
    }

    private val CABECERAS = mapOf(
        "Access-Control-Allow-Origin" to "*",
        "Access-Control-Expose-Headers" to "X-Prex-Sin-Red",
        "X-Prex-Sin-Red" to "1",
        "Cache-Control" to "no-store",
    )

    private fun json(status: Int, body: String, cab: Map<String, String>) = WebResourceResponse(
        "application/json", "UTF-8", status, if (status == 200) "OK" else "Offline", cab,
        ByteArrayInputStream(body.toByteArray()),
    )

    fun mime(path: String): String = when (path.substringAfterLast('.', "").lowercase()) {
        "html" -> "text/html"
        "css" -> "text/css"
        "js" -> "application/javascript"
        "json" -> "application/json"
        "wav" -> "audio/wav"
        "mp3" -> "audio/mpeg"
        "ogg" -> "audio/ogg"
        "m4a", "aac" -> "audio/mp4"
        "flac" -> "audio/flac"
        "webp" -> "image/webp"
        "png" -> "image/png"
        "jpg", "jpeg" -> "image/jpeg"
        "ico" -> "image/x-icon"
        "svg" -> "image/svg+xml"
        "woff2" -> "font/woff2"
        "woff" -> "font/woff"
        else -> "application/octet-stream"
    }
}
