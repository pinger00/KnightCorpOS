package com.castla.mirror.prex

import android.annotation.SuppressLint
import android.content.Context
import android.content.pm.PackageManager
import android.graphics.Color
import android.net.Uri
import android.net.http.SslError
import android.util.Log
import android.view.View
import android.webkit.ConsoleMessage
import android.webkit.CookieManager
import android.webkit.JavascriptInterface
import android.webkit.JsResult
import android.webkit.PermissionRequest
import android.webkit.SslErrorHandler
import android.webkit.WebChromeClient
import android.webkit.WebResourceError
import android.webkit.WebResourceRequest
import android.webkit.WebResourceResponse
import android.webkit.WebSettings
import android.webkit.WebView
import android.webkit.WebViewClient
import androidx.core.content.ContextCompat
import com.castla.mirror.server.VoiceEntryBridge
import java.net.URLEncoder

/** WebView setup shared by the phone screen and the Tesla virtual display. */
object VoiceboxWeb {
    interface Host {
        fun onVoiceboxLoaded() {}
        /** La copia local del voicebox ([LocalVoicebox], sin red) ha cargado. */
        fun onLocalVoiceboxLoaded() {}
        /** El intermediario de la página (sw-prex.js) dice si PREX contesta (false) o contesta la copia (true). */
        fun onSinRed(sinRed: Boolean) {}
        /** La página va a usar el micrófono (true) o lo ha soltado (false): Vosk se aparta mientras tanto. */
        fun onPaginaEscucha(escucha: Boolean) {}
        fun onOffline(reason: String) {}
        /** The device token was rejected (revoked on the PC): pairing must be redone. */
        fun onUnauthorized() {}
        fun onExternalLink(uri: Uri) {}
        /** A page alert(); the phone shows it, the car window only logs it. */
        fun onAlert(message: String) {}
        /**
         * The page asked for fullscreen (OIL PRESS). Without an answer the WebView waits
         * forever and the voicebox hangs; by default leave fullscreen straight away.
         */
        fun onEnterFullscreen(view: View, callback: WebChromeClient.CustomViewCallback) {
            callback.onCustomViewHidden()
        }
        fun onExitFullscreen() {}
    }

    @SuppressLint("SetJavaScriptEnabled")
    fun configure(webView: WebView, origin: String, host: Host) = configure(webView, { origin }, host)

    /** 1.0.7: el origen puede cambiar (túnel ↔ Tailscale) sin volver a configurar el WebView. */
    @SuppressLint("SetJavaScriptEnabled")
    fun configure(webView: WebView, originNow: () -> String, host: Host) {
        webView.setBackgroundColor(Color.BLACK)
        with(webView.settings) {
            javaScriptEnabled = true
            domStorageEnabled = true
            // PREX speaks its answers without a fresh tap on the page.
            mediaPlaybackRequiresUserGesture = false
            mixedContentMode = WebSettings.MIXED_CONTENT_NEVER_ALLOW
            allowFileAccess = false
            allowContentAccess = false
            setSupportMultipleWindows(false)
            javaScriptCanOpenWindowsAutomatically = false
        }
        CookieManager.getInstance().setAcceptCookie(true)
        // Voice entry for the Tesla browser: the voicebox asks whether a Tesla waits at the entry
        // screen and hands over what Whisper heard; only true/false comes back, never the code.
        // duckOthers: other apps' music lowers while PREX says a road warning.
        val duck = AudioDuck(webView.context)
        webView.addJavascriptInterface(object {
            @JavascriptInterface fun voiceEntryPending(): Boolean = VoiceEntryBridge.pending()
            @JavascriptInterface fun voiceEntry(heard: String): Boolean = VoiceEntryBridge.attempt(heard)
            @JavascriptInterface fun duckOthers(on: Boolean) = duck.set(on)
            // «Prepara auto»: wakes PrexPilot's camera and model over the hotspot; never engages anything.
            @JavascriptInterface fun prexPilotPrepare(): Boolean = PandaMotorReceiver.prepare()
            // Crucero adaptativo: PrexPilot solo mira; aquí solo se le pide activar o desactivar.
            @JavascriptInterface fun prexPilotCruise(on: Boolean): Boolean = PandaMotorReceiver.cruise(on)
            // PrexPilot 2.14: «PREX, reset» / «PREX, calibra» del volante.
            @JavascriptInterface fun prexPilotVolante(calibra: Boolean): Boolean = PandaMotorReceiver.volante(calibra)
            // PrexPilot 2.23: «PREX, distancia corta/media/larga» del adaptativo (1–3).
            @JavascriptInterface fun prexPilotDistancia(n: Int): Boolean = PandaMotorReceiver.distancia(n)
            // La voz de PrexPilot sigue al perfil (PREX, KITT o KARR) de esta página.
            @JavascriptInterface fun prexPilotPerfil(perfil: String): Boolean = PandaMotorReceiver.perfil(perfil)
            // El intermediario sin red (sw-prex.js) solo con el interruptor «Prepara auto sin red».
            @JavascriptInterface fun offlineMode(): Boolean = PrexSettings(webView.context).offlineMode
            @JavascriptInterface fun sinRed(valor: Boolean) { webView.post { host.onSinRed(valor) } }
            @JavascriptInterface fun paginaEscucha(valor: Boolean) { webView.post { host.onPaginaEscucha(valor) } }
            // WhatsApp por voz. La página recoge lo nuevo y, tras el «sí» del conductor, pide contestar.
            @JavascriptInterface fun whatsappNuevos(): String = WhatsAppBuzon.recoger()
            @JavascriptInterface fun whatsappEstado(): String {
                WhatsAppListener.asegurar(webView.context.applicationContext)
                return WhatsAppBuzon.resumen()
            }
            @JavascriptInterface fun whatsappResponder(key: String, texto: String): Boolean =
                WhatsAppBuzon.responder(webView.context.applicationContext, key, texto)
            // El informe PDF y el CSV de Guardián, a Descargas del móvil.
            @JavascriptInterface fun guardarArchivo(nombre: String, base64: String): Boolean =
                Descargas.guardar(webView.context.applicationContext, nombre, base64)
        }, "PrexAndroid")
        // Lo que pide el intermediario a la copia del móvil pasa por aquí, no por el WebViewClient de la página.
        android.webkit.ServiceWorkerController.getInstance().setServiceWorkerClient(object : android.webkit.ServiceWorkerClient() {
            override fun shouldInterceptRequest(request: WebResourceRequest): WebResourceResponse? =
                LocalVoicebox.intercept(webView.context.applicationContext, request.url, request.requestHeaders?.entries?.firstOrNull { it.key.equals("Origin", true) }?.value)
        })

        webView.webViewClient = object : WebViewClient() {
            override fun shouldOverrideUrlLoading(view: WebView, request: WebResourceRequest): Boolean {
                if (PrexUrl.sameOrigin(request.url.toString(), originNow()) || LocalVoicebox.isLocal(request.url.toString())) return false
                host.onExternalLink(request.url)
                return true
            }

            override fun shouldInterceptRequest(view: WebView, request: WebResourceRequest): WebResourceResponse? =
                LocalVoicebox.intercept(view.context, request.url, request.requestHeaders?.entries?.firstOrNull { it.key.equals("Origin", true) }?.value)

            override fun onPageFinished(view: WebView, url: String?) {
                if (LocalVoicebox.isLocal(url)) return host.onLocalVoiceboxLoaded()
                if (PrexUrl.sameOrigin(url, originNow()) && !url.orEmpty().contains("/auth/device")) {
                    host.onVoiceboxLoaded()
                }
            }

            override fun onReceivedError(view: WebView, request: WebResourceRequest, error: WebResourceError) {
                if (request.isForMainFrame && !LocalVoicebox.isLocal(request.url.toString())) host.onOffline(error.description?.toString() ?: Idioma.de("Error de red", "Network error"))
            }

            override fun onReceivedHttpError(view: WebView, request: WebResourceRequest, response: WebResourceResponse) {
                if (!request.isForMainFrame) return
                when {
                    response.statusCode == 401 && request.url.path == "/auth/device" -> host.onUnauthorized()
                    response.statusCode == 429 -> host.onOffline(Idioma.de("KnightCorp OS limita los intentos; espera un momento", "KnightCorp OS is limiting attempts; wait a moment"))
                    response.statusCode >= 500 -> host.onOffline(Idioma.de("KnightCorp OS no responde (HTTP ${response.statusCode})", "KnightCorp OS is not responding (HTTP ${response.statusCode})"))
                }
            }

            @SuppressLint("WebViewClientOnReceivedSslError")
            override fun onReceivedSslError(view: WebView, handler: SslErrorHandler, error: SslError) {
                handler.cancel()
                host.onOffline(Idioma.de("Certificado HTTPS no válido", "Invalid HTTPS certificate"))
            }
        }

        webView.webChromeClient = object : WebChromeClient() {
            // The voicebox reports failures (microphone, STT) through the console and
            // alert(); the cast window cannot show dialogs, so keep them in logcat.
            override fun onConsoleMessage(message: ConsoleMessage): Boolean {
                if (message.messageLevel() == ConsoleMessage.MessageLevel.ERROR ||
                    message.messageLevel() == ConsoleMessage.MessageLevel.WARNING) {
                    Log.w(TAG, "console: ${message.message()} (${message.sourceId()?.substringAfterLast('/')}:${message.lineNumber()})")
                }
                return true
            }

            override fun onJsAlert(view: WebView, url: String?, message: String?, result: JsResult): Boolean {
                Log.w(TAG, "alert: $message")
                host.onAlert(message.orEmpty())
                result.confirm()
                return true
            }

            override fun onShowCustomView(view: View, callback: CustomViewCallback) {
                host.onEnterFullscreen(view, callback)
            }

            override fun onHideCustomView() {
                host.onExitFullscreen()
            }

            override fun onPermissionRequest(request: PermissionRequest) {
                val micOnly = request.resources.all { it == PermissionRequest.RESOURCE_AUDIO_CAPTURE }
                val fromPrex = PrexUrl.sameOrigin(request.origin?.toString(), originNow())
                if (micOnly && fromPrex && hasMicPermission(webView.context)) {
                    request.grant(arrayOf(PermissionRequest.RESOURCE_AUDIO_CAPTURE))
                } else {
                    request.deny()
                }
            }
        }
    }

    /** Log the WebView in with the device token and land on the voicebox. */
    fun open(webView: WebView, origin: String, token: String, theme: String = "kitt", panels: Boolean? = null,
             carrusel: Boolean = false) {
        val next = URLEncoder.encode(path(theme, panels, carrusel), "UTF-8")
        val body = "token=" + URLEncoder.encode(token, "UTF-8") + "&next=" + next
        webView.postUrl("$origin/auth/device", body.toByteArray())
    }

    /** The voicebox page. [panels] turns the dashboard panels on or off in this WebView (the Tesla sees this WebView
     *  as video, so «?paneles=1» typed in the car's address bar never reached it); null leaves them. */
    fun path(theme: String, panels: Boolean? = null, carrusel: Boolean = false): String =
        "/?theme=$theme" + when {
            carrusel -> "&paneles=carrusel"   // En el móvil, cada panel una pantalla deslizando desde el voicebox
            panels == null -> ""
            panels -> "&paneles=1"
            else -> "&paneles=0"
        }

    private const val TAG = "VoiceboxWeb"

    fun hasMicPermission(context: Context): Boolean =
        ContextCompat.checkSelfPermission(context, android.Manifest.permission.RECORD_AUDIO) ==
            PackageManager.PERMISSION_GRANTED
}
