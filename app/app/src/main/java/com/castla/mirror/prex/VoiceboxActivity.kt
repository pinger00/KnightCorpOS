package com.castla.mirror.prex

import android.Manifest
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.SystemClock
import android.util.TypedValue
import android.view.Gravity
import android.view.View
import android.view.ViewGroup.LayoutParams.MATCH_PARENT
import android.view.ViewGroup.LayoutParams.WRAP_CONTENT
import android.webkit.WebView
import android.widget.Button
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.TextView
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.OnBackPressedCallback
import androidx.activity.result.contract.ActivityResultContracts
import androidx.core.content.ContextCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.repeatOnLifecycle
import com.castla.mirror.R
import com.castla.mirror.network.NetworkMonitor
import com.castla.mirror.server.RespaldoLocal
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.withContext
import kotlinx.coroutines.launch

/** Launcher: goes straight to the PREX voicebox, with casting and settings tucked in a corner. */
class VoiceboxActivity : ComponentActivity(), VoiceboxWeb.Host {
    private lateinit var settings: PrexSettings
    /** The phone's GPS for the road warnings while the voicebox is on the phone screen without casting. */
    private var gps: PhoneGpsUplink? = null
    private lateinit var webView: WebView
    /** The OBD's values (while casting) straight into this WebView too. */
    private val localData = LocalCarPush({ if (::webView.isInitialized) webView else null }, { if (::settings.isInitialized) settings.fuelSound else null })
    private lateinit var offlineView: View
    private lateinit var offlineReason: TextView
    private lateinit var offlineCountdown: TextView
    private lateinit var castPanel: View
    private lateinit var castStatus: TextView
    private lateinit var castUrl: TextView
    private lateinit var castLocalUrl: TextView
    private lateinit var castPandaStatus: TextView
    private lateinit var castTunnel: TextView
    private lateinit var castPhrase: TextView
    private lateinit var castButton: Button
    private var retryJob: Job? = null
    /** «prepara auto» sin servidor (Vosk en el móvil), solo mientras se ve la pantalla de sin enlace. */
    private var escucha: EscuchaSinConexion? = null
    private lateinit var offlineOrden: TextView
    private var ultimaOrden = 0L
    private lateinit var root: FrameLayout
    private var fullscreenView: View? = null
    private var fullscreenCallback: android.webkit.WebChromeClient.CustomViewCallback? = null
    private var casting = false
    /** Se ve la copia local del voicebox (sin red, interruptor encendido). */
    private var sinRed = false
    /** La página de PREX está contestando con la copia del móvil (intermediario sw-prex.js). */
    private var sinRedPagina = false
    /** La página está grabando (conversación): Vosk se aparta para no pelear por el micrófono. */
    private var paginaEscuchando = false
    private var loadedTheme: String? = null
    /** Con qué cerebro y voz se abrió la página: si cambia en los ajustes, se vuelve a abrir. */
    private var loadedFirma: String? = null

    private val permissions = registerForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) { granted ->
        if (granted[Manifest.permission.RECORD_AUDIO] == false) {
            Toast.makeText(this, R.string.prex_mic_needed, Toast.LENGTH_LONG).show()
        }
    }

    private var cameraYield: CameraYield? = null
    private var callYield: CallYield? = null

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        settings = PrexSettings(this)
        // Solo móvil: PREX va dentro. Si no pudiera arrancar, la pantalla de «sin enlace» deja reintentar.
        runCatching { com.castla.mirror.movil.MiniPrex.asegurar(this) }
            .onFailure { android.util.Log.e("MiniPrex", "no arranca", it) }
        if (!settings.isPaired) {
            openPairing(revoked = false)
            return
        }
        setContentView(buildLayout())
        // In the car the voicebox is the dashboard: never let the phone screen time out on it.
        window.addFlags(android.view.WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        VoiceboxWeb.configure(webView, { origen }, this)
        cameraYield = CameraYield(this, webView).also { it.start() }
        callYield = CallYield(this, webView).also { it.start() }
        requestPermissionsIfNeeded()
        onBackPressedDispatcher.addCallback(this, object : OnBackPressedCallback(true) {
            override fun handleOnBackPressed() {
                when {
                    fullscreenView != null -> fullscreenCallback?.onCustomViewHidden()
                    !casting && webView.canGoBack() -> webView.goBack()
                    else -> finish()
                }
            }
        })
        lifecycleScope.launch {
            repeatOnLifecycle(Lifecycle.State.STARTED) {
                PrexCastService.castState.combine(PrexCastService.castError) { s, e -> s to e }
                    .collect { (state, error) -> renderCast(state, error) }
            }
        }
        lifecycleScope.launch {
            repeatOnLifecycle(Lifecycle.State.STARTED) {
                PrexCastService.tunnelState.combine(PrexCastService.tunnelMessage) { s, m -> s to m }
                    .collect { (state, message) -> renderTunnel(state, message) }
            }
        }
        lifecycleScope.launch {
            repeatOnLifecycle(Lifecycle.State.STARTED) {
                val monitor = NetworkMonitor(applicationContext)
                PrexCastService.mirrorPort.collectLatest { port ->
                    if (port == null) {
                        renderLocalAddress(null, null)
                        return@collectLatest
                    }
                    while (true) {
                        val ip = withContext(Dispatchers.IO) { monitor.getDeviceIp(privateOnly = true) }
                        val tailscale = withContext(Dispatchers.IO) { RespaldoLocal.urlLocal(port) }
                        renderLocalAddress(tailscale, PrexUrl.localMirror(ip, port))
                        // Hotspot changes do not always appear in ConnectivityManager callbacks.
                        delay(3_000)
                    }
                }
            }
        }
        lifecycleScope.launch {
            repeatOnLifecycle(Lifecycle.State.STARTED) {
                PrexCastService.pandaReceiver.collectLatest { receiver ->
                    castPandaStatus.visibility = if (receiver == null) View.GONE else View.VISIBLE
                    if (receiver == null) return@collectLatest
                    while (true) {
                        renderPandaStatus(receiver)
                        delay(500)
                    }
                }
            }
        }
        openVoicebox()
    }

    override fun onResume() {
        super.onResume()
        if (::webView.isInitialized) webView.onResume()
        localData.start()
        // Coming back from Settings with another voicebox theme: show it right away.
        val firma = com.castla.mirror.movil.MovilSettings(this).firma
        if (::webView.isInitialized && loadedTheme != null && (loadedTheme != settings.voiceboxTheme || firma != loadedFirma)) openVoicebox()
    }

    override fun onPause() {
        localData.stop()
        gps?.stop()
        gps = null
        if (::webView.isInitialized) webView.onPause()
        super.onPause()
    }

    /**
     * Las direcciones del punto de acceso, sin salir a internet: la de Tailscale (la que abre la MCU2, que rechaza
     * las 192.168.x) y la de la red local, para los coches que la admitan.
     */
    private fun renderLocalAddress(tailscale: String?, lan: String?) {
        val lines = listOfNotNull(
            tailscale?.let { getString(R.string.prex_cast_tailscale_url, it) }
                ?: getString(R.string.prex_cast_no_tailscale).takeIf { lan != null },
            lan?.let { getString(R.string.prex_cast_lan_url, it) }
        )
        val text = lines.joinToString("\n")
        if (castLocalUrl.text.toString() != text) castLocalUrl.text = text
        castLocalUrl.visibility = if (lines.isEmpty()) View.GONE else View.VISIBLE
    }

    private fun renderPandaStatus(receiver: PandaMotorReceiver) {
        val status = receiver.reception
        val now = SystemClock.elapsedRealtime()
        val packetAt = status.packetAt
        val packets = when {
            !receiver.listening -> getString(
                R.string.prex_panda_unavailable, PandaMotorReceiver.PORT, receiver.startError.orEmpty()
            )
            packetAt == null -> getString(R.string.prex_panda_waiting)
            now - packetAt >= LocalCarData.FRESH_MS -> getString(R.string.prex_panda_stale, status.packets)
            else -> getString(R.string.prex_panda_packets, status.packets)
        }
        val sample = status.door
        val door = getString(when {
            sample == null -> R.string.prex_panda_door_waiting
            now - sample.at >= LocalCarData.FRESH_MS -> R.string.prex_panda_door_stale
            sample.open -> R.string.prex_panda_door_open
            else -> R.string.prex_panda_door_closed
        })
        val text = "$packets\n$door"
        if (castPandaStatus.text != text) castPandaStatus.text = text
    }

    override fun onStart() {
        super.onStart()
        if (::offlineView.isInitialized) {
            aplicarModoSinConexion()
            if (offlineView.visibility == View.VISIBLE || sinRed || sinRedPagina) escucharSinConexion()
        }
    }

    override fun onStop() {
        escucha?.stop()
        super.onStop()
    }

    /** El interruptor de Ajustes: apagado, ni botón ni micrófono; la pantalla de sin enlace de siempre. */
    private fun aplicarModoSinConexion() {
        val on = settings.offlineMode
        offlineOrden.visibility = if (on) View.VISIBLE else View.GONE
        if (!on) escucha?.stop()
        if (!on && sinRed) openVoicebox()
    }

    private fun escucharSinConexion() {
        if (!settings.offlineMode || paginaEscuchando) return
        if (ContextCompat.checkSelfPermission(this, Manifest.permission.RECORD_AUDIO) != PackageManager.PERMISSION_GRANTED) return
        val e = escucha ?: EscuchaSinConexion(applicationContext) { o -> runOnUiThread { orden(o) } }.also { escucha = it }
        e.start()
    }

    /** Las órdenes de los botones: la página pulsa el suyo, como si lo tocara el conductor. Con la página que no es la
     *  de PREX ni su copia (la pantalla de sin enlace) no hay botones y no se hace nada. */
    private fun orden(o: OrdenesSinConexion.Orden) {
        if (o == OrdenesSinConexion.Orden.PREPARA_AUTO) return preparaAuto()
        if (!settings.offlineMode || offlineView.visibility == View.VISIBLE) return
        val ahora = android.os.SystemClock.elapsedRealtime()
        if (ahora - ultimaOrden < 2000) return
        ultimaOrden = ahora
        android.util.Log.i("SinConexion", "orden por voz: $o")
        OrdenesSinConexion.pulsar(o)?.let { webView.evaluateJavascript(it, null) }
    }

    /** Por voz: pide a PrexPilot que despierte (el mismo UDP que con red) y contesta con la voz de PREX grabada. Mientras suena se deja de escuchar, para
     *  no oírse a sí misma («preparando el auto»). */
    private fun preparaAuto() {
        if (!settings.offlineMode) return
        val ahora = android.os.SystemClock.elapsedRealtime()
        if (ahora - ultimaOrden < 5000) return
        ultimaOrden = ahora
        val ok = PandaMotorReceiver.prepare()
        offlineOrden.setText(if (ok) R.string.prex_offline_prepared else R.string.prex_offline_no_pilot)
        if (sinRed) android.widget.Toast.makeText(this, if (ok) R.string.prex_offline_prepared else R.string.prex_offline_no_pilot,
            android.widget.Toast.LENGTH_SHORT).show()
        escucha?.stop()
        EscuchaSinConexion.decir(this, if (ok) "preparando" else "no-veo")
        lifecycleScope.launch {
            delay(3000)
            if ((offlineView.visibility == View.VISIBLE || sinRed || sinRedPagina) && lifecycle.currentState.isAtLeast(Lifecycle.State.STARTED)) escucharSinConexion()
        }
    }

    override fun onDestroy() {
        escucha?.close()
        cameraYield?.stop()
        callYield?.stop()
        if (::webView.isInitialized) webView.destroy()
        super.onDestroy()
    }

    // --- VoiceboxWeb.Host -----------------------------------------------------------

    override fun onVoiceboxLoaded() {
        localData.pageLoaded()
        retryJob?.cancel()
        offlineView.visibility = View.GONE
        sinRed = false
        MusicaLocal.sincronizarEnSegundoPlano(this, origen)   // solo con el interruptor y por Wi‑Fi
        // Si la ha servido el intermediario sin PREX, la propia página lo dice (onSinRed), quizá antes que esto.
        if (!sinRedPagina) escucha?.stop()
    }

    override fun onSinRed(sinRed: Boolean) {
        android.util.Log.i("SinConexion", "intermediario: ${if (sinRed) "contesta la copia del móvil" else "contesta PREX"}")
        sinRedPagina = sinRed
        if (sinRed) escucharSinConexion() else if (!this.sinRed && offlineView.visibility != View.VISIBLE) escucha?.stop()
    }

    override fun onPaginaEscucha(escucha: Boolean) {
        paginaEscuchando = escucha
        if (escucha) this.escucha?.stop()
        else if ((sinRed || sinRedPagina) && lifecycle.currentState.isAtLeast(Lifecycle.State.STARTED)) escucharSinConexion()
    }

    override fun onLocalVoiceboxLoaded() {
        localData.pageLoaded()
        offlineView.visibility = View.GONE
    }

    /** Sin red y con el interruptor: la copia del voicebox que lleva la app, Vosk escuchando y, de fondo, mirar cada
     *  20 s si PREX vuelve a responder (sin tocar la página hasta que responda, para no parpadear). */
    /** Con el interruptor sin red, la voicebox arranca SIEMPRE desde la copia del móvil y pasa a PREX solo cuando este
     *  responde. Con el bloqueo de LaLiga la página del servidor ni fallaba: se quedaba en negro. */
    private var prexConfirmado = false

    private fun abrirSinRed(primeraPrueba: Long = 20_000) {
        if (!sinRed) {
            android.util.Log.i("SinConexion", "sin intermediario: se abre la copia del móvil")
            sinRed = true
            loadedTheme = settings.voiceboxTheme
            webView.loadUrl(LocalVoicebox.url(settings.voiceboxTheme))
        }
        offlineView.visibility = View.GONE
        escucharSinConexion()
        retryJob?.cancel()
        retryJob = lifecycleScope.launch {
            var espera = primeraPrueba
            while (true) {
                delay(espera)
                espera = 20_000
                val o = withContext(Dispatchers.IO) { origenQueResponde() }
                if (o != null) { usarOrigen(o); prexConfirmado = true; openVoicebox(); break }
            }
        }
    }

    /** 1.0.7: el origen con el que se abre la voicebox (túnel o, si este no responde, Tailscale). */
    private val origen: String get() = PrexRuta.activoO(settings.serverOrigin)

    private fun origenQueResponde(): String? =
        PrexRuta.elegir(PrexRuta.candidatos(settings.serverOrigin, settings.tailnetOrigin), PrexRuta::responde)

    private fun usarOrigen(o: String) {
        if (o == origen) return
        android.util.Log.i("SinConexion", "PREX por ${if (PrexRuta.esTailnet(o)) "Tailscale" else "el túnel"}: $o")
        PrexRuta.activo = o
        gps?.let { it.stop(); gps = null }   // el GPS sigue al origen nuevo
        android.widget.Toast.makeText(this, if (PrexRuta.esTailnet(o)) Idioma.de("KnightCorp OS por Tailscale", "KnightCorp OS over Tailscale") else Idioma.de("KnightCorp OS por el túnel", "KnightCorp OS over the tunnel"), android.widget.Toast.LENGTH_SHORT).show()
    }

    override fun onOffline(reason: String) {
        if (settings.offlineMode && !casting) { prexConfirmado = false; return abrirSinRed() }
        offlineReason.text = reason
        offlineView.visibility = View.VISIBLE
        escucharSinConexion()
        retryJob?.cancel()
        retryJob = lifecycleScope.launch {
            for (left in RETRY_SECONDS downTo 1) {
                offlineCountdown.text = getString(R.string.prex_offline_auto, left)
                delay(1000)
            }
            withContext(Dispatchers.IO) { origenQueResponde() }?.let { usarOrigen(it) }
            openVoicebox()
        }
    }

    override fun onUnauthorized() {
        onOffline(Idioma.de("No he podido abrir la sesión. Cierra la app y vuelve a abrirla.", "Could not open the session. Close the app and open it again."))
    }

    override fun onEnterFullscreen(view: View, callback: android.webkit.WebChromeClient.CustomViewCallback) {
        if (fullscreenView != null) { callback.onCustomViewHidden(); return }
        fullscreenView = view
        fullscreenCallback = callback
        root.addView(view, FrameLayout.LayoutParams(MATCH_PARENT, MATCH_PARENT))
        androidx.core.view.WindowCompat.getInsetsController(window, window.decorView).apply {
            hide(androidx.core.view.WindowInsetsCompat.Type.systemBars())
            systemBarsBehavior = androidx.core.view.WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
        }
    }

    override fun onExitFullscreen() {
        val view = fullscreenView ?: return
        root.removeView(view)
        fullscreenView = null
        fullscreenCallback = null
        androidx.core.view.WindowCompat.getInsetsController(window, window.decorView)
            .show(androidx.core.view.WindowInsetsCompat.Type.systemBars())
    }

    override fun onAlert(message: String) {
        if (message.isNotBlank()) Toast.makeText(this, message, Toast.LENGTH_LONG).show()
    }

    override fun onExternalLink(uri: Uri) {
        if (uri.scheme == "https") startActivity(Intent(Intent.ACTION_VIEW, uri))
        else if (EmergencyDial.isEmergency(uri)) EmergencyDial.open(this, uri)
    }

    // --- Casting --------------------------------------------------------------------

    private fun toggleCast() {
        if (casting) {
            PrexCastService.stop(this)
            return
        }
        if (!settings.hasAccessPhrase) {
            Toast.makeText(this, R.string.prex_cast_need_phrase, Toast.LENGTH_LONG).show()
            startActivity(Intent(this, PrexSettingsActivity::class.java))
            return
        }
        PrexCastService.start(this)
    }

    private fun renderCast(state: PrexCastService.State, error: String?) {
        val active = state == PrexCastService.State.WAITING_FOR_TESLA || state == PrexCastService.State.CASTING
        castButton.text = getString(if (active) R.string.prex_cast_stop else R.string.prex_cast_start)
        if (active != casting) {
            casting = active
            // One voicebox at a time: while the car has it, the phone shows a status panel
            // so PREX is not heard twice and the PC sees a single session.
            if (active) webView.loadUrl("about:blank") else openVoicebox()
        }
        castPanel.visibility = if (active) View.VISIBLE else View.GONE
        castStatus.text = when {
            error != null -> error
            state == PrexCastService.State.CASTING -> getString(R.string.prex_cast_live)
            else -> getString(R.string.prex_cast_waiting)
        }
        castUrl.text = settings.teslaUrl
        castUrl.visibility = if (settings.teslaUrl.isEmpty()) View.GONE else View.VISIBLE
        // The car asks for these words in order; the phone is where the driver looks.
        castPhrase.text = settings.accessPhraseWords()?.let {
            getString(R.string.prex_cast_phrase) + "\n" + PhraseFormat.numbered(it)
        }.orEmpty()
        if (state == PrexCastService.State.ERROR && error != null) {
            Toast.makeText(this, error, Toast.LENGTH_LONG).show()
        }
    }

    private fun renderTunnel(state: TunnelState, message: String?) {
        val label = getString(when (state) {
            TunnelState.OFF -> R.string.prex_tunnel_off
            TunnelState.STARTING -> R.string.prex_tunnel_starting
            TunnelState.CONNECTED -> R.string.prex_tunnel_connected
            TunnelState.RETRYING -> R.string.prex_tunnel_retrying
            TunnelState.ERROR -> R.string.prex_tunnel_error
        })
        castTunnel.text = if (message != null && state != TunnelState.CONNECTED) "$label\n$message" else label
        castTunnel.setTextColor(if (state == TunnelState.CONNECTED) 0xFF39FF14.toInt() else Knight.TEXT_DIM_ARGB)
    }

    // --- Helpers --------------------------------------------------------------------

    private fun openVoicebox() {
        if (casting) return
        runCatching { com.castla.mirror.movil.MiniPrex.asegurar(this) }
        loadedFirma = com.castla.mirror.movil.MovilSettings(this).firma
        val token = settings.deviceToken ?: return onUnauthorized()
        if (settings.offlineMode && !prexConfirmado) return abrirSinRed(primeraPrueba = 0)   // copia primero
        prexConfirmado = false   // cada vez que se vuelva a abrir (detener la copia al Tesla...), otra vez copia primero
        loadedTheme = settings.voiceboxTheme
        VoiceboxWeb.open(webView, origen, token, settings.voiceboxTheme, carrusel = true)   // Paneles deslizando (alrededor no cabían)
    }

    private fun openPairing(revoked: Boolean) {
        Toast.makeText(this, Idioma.de("No se ha podido iniciar", "Could not start"), Toast.LENGTH_LONG).show()
        finish()
    }

    private fun requestPermissionsIfNeeded() {
        val wanted = buildList {
            add(Manifest.permission.RECORD_AUDIO)
            if (Build.VERSION.SDK_INT >= 33) add(Manifest.permission.POST_NOTIFICATIONS)
        }.filter { ContextCompat.checkSelfPermission(this, it) != PackageManager.PERMISSION_GRANTED }
        if (wanted.isNotEmpty()) permissions.launch(wanted.toTypedArray())
    }

    private fun dp(value: Int) = TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_DIP, value.toFloat(), resources.displayMetrics).toInt()

    private fun knightButton(text: String, onClick: () -> Unit) = Button(this).apply {
        this.text = text
        isAllCaps = true
        setTextColor(Knight.RED_ARGB)
        setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f)
        typeface = Typeface.MONOSPACE
        background = GradientDrawable().apply {
            setColor(0xCC000000.toInt())
            setStroke(dp(1), Knight.RED_ARGB)
            cornerRadius = dp(4).toFloat()
        }
        minHeight = 0; minimumHeight = 0; minWidth = 0; minimumWidth = 0
        setPadding(dp(10), dp(6), dp(10), dp(6))
        setOnClickListener { onClick() }
    }

    private fun label(sizeSp: Float, color: Int, bold: Boolean = false) = TextView(this).apply {
        setTextColor(color)
        setTextSize(TypedValue.COMPLEX_UNIT_SP, sizeSp)
        typeface = if (bold) Typeface.create(Typeface.MONOSPACE, Typeface.BOLD) else Typeface.MONOSPACE
        gravity = Gravity.CENTER
    }

    private fun buildLayout(): View {
        root = FrameLayout(this).apply { setBackgroundColor(Knight.BLACK_ARGB) }
        webView = WebView(this)
        root.addView(webView, FrameLayout.LayoutParams(MATCH_PARENT, MATCH_PARENT))

        offlineReason = label(14f, 0xFFEDEDED.toInt())
        offlineCountdown = label(12f, Knight.TEXT_DIM_ARGB)
        offlineView = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER
            setBackgroundColor(Knight.BLACK_ARGB)
            setPadding(dp(32), dp(12), dp(32), dp(12))   // En horizontal no cabía el estado de «prepara auto»
            addView(label(22f, Knight.RED_ARGB, bold = true).apply { setText(R.string.prex_offline_title) })
            addView(offlineReason, LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT).apply { topMargin = dp(16) })
            addView(offlineCountdown, LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT).apply { topMargin = dp(8) })
            addView(knightButton(getString(R.string.prex_offline_retry)) { retryJob?.cancel(); openVoicebox() },
                LinearLayout.LayoutParams(WRAP_CONTENT, WRAP_CONTENT).apply { topMargin = dp(14) })
            offlineOrden = label(13f, Knight.TEXT_DIM_ARGB).apply { setText(R.string.prex_offline_listening) }
            addView(offlineOrden, LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT).apply { topMargin = dp(6) })
            visibility = View.GONE
            isClickable = true
        }
        root.addView(offlineView, FrameLayout.LayoutParams(MATCH_PARENT, MATCH_PARENT))

        castStatus = label(14f, 0xFFEDEDED.toInt())
        castUrl = label(13f, Knight.RED_ARGB).apply { setTextIsSelectable(true) }
        castLocalUrl = label(13f, 0xFFEDEDED.toInt()).apply {
            setTextIsSelectable(true)
            visibility = View.GONE
        }
        castPandaStatus = label(13f, 0xFFEDEDED.toInt()).apply { visibility = View.GONE }
        castPanel = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER
            setBackgroundColor(Knight.BLACK_ARGB)
            setPadding(dp(32), dp(32), dp(32), dp(32))
            addView(label(22f, Knight.RED_ARGB, bold = true).apply { setText(R.string.prex_cast_title) })
            addView(castStatus, LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT).apply { topMargin = dp(16) })
            addView(label(12f, Knight.TEXT_DIM_ARGB).apply { setText(R.string.prex_cast_open_on_tesla) },
                LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT).apply { topMargin = dp(24) })
            addView(castUrl, LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT).apply { topMargin = dp(4) })
            addView(castLocalUrl, LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT).apply { topMargin = dp(6) })
            addView(castPandaStatus, LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT).apply { topMargin = dp(8) })
            castPhrase = label(18f, Knight.RED_ARGB, bold = true).apply { setLineSpacing(0f, 1.25f) }
            addView(castPhrase, LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT).apply { topMargin = dp(24) })
            castTunnel = label(12f, Knight.TEXT_DIM_ARGB)
            addView(castTunnel, LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT).apply { topMargin = dp(16) })
            visibility = View.GONE
            isClickable = true
        }
        root.addView(castPanel, FrameLayout.LayoutParams(MATCH_PARENT, MATCH_PARENT))

        castButton = knightButton(getString(R.string.prex_cast_start)) { toggleCast() }
        val controls = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            alpha = 0.85f
            addView(castButton)
            addView(knightButton("⚙") { startActivity(Intent(this@VoiceboxActivity, PrexSettingsActivity::class.java)) },
                LinearLayout.LayoutParams(WRAP_CONTENT, WRAP_CONTENT).apply { marginStart = dp(8) })
        }
        root.addView(controls, FrameLayout.LayoutParams(WRAP_CONTENT, WRAP_CONTENT, Gravity.BOTTOM or Gravity.END).apply {
            setMargins(dp(12), dp(12), dp(12), dp(20))
        })
        return root
    }

    private companion object {
        const val RETRY_SECONDS = 10
    }
}
