package com.castla.mirror.prex

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.os.Build
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import android.util.Log
import androidx.core.app.NotificationCompat
import androidx.core.app.ServiceCompat
import androidx.core.content.ContextCompat
import com.castla.mirror.R
import com.castla.mirror.server.MirrorServer
import com.castla.mirror.server.VoiceEntryBridge
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow

/**
 * Serves the voicebox to the Tesla: the phrase-protected mirror server on
 * [PrexSettings.mirrorPort] plus the private virtual display that renders PREX.
 */
class PrexCastService : Service() {
    enum class State { STOPPED, WAITING_FOR_TESLA, CASTING, ERROR }

    private val main = Handler(Looper.getMainLooper())
    private var server: MirrorServer? = null
    private var cast: VoiceboxCast? = null
    private var tunnel: TunnelRunner? = null
    private var obd: ObdLinkReader? = null
    private var uplink: SalpicaderoUplink? = null
    /** The panda's chassis frames to PREX. */
    private var canUplink: SalpicaderoUplink? = null
    private var mirada: MiradaRelay? = null
    private var gps: PhoneGpsUplink? = null

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (intent?.action == ACTION_STOP) {
            stopSelf()
            return START_NOT_STICKY
        }
        if (server != null) return START_NOT_STICKY

        val settings = PrexSettings(this)
        val token = settings.deviceToken
        if (!settings.hasAccessPhrase || token == null || settings.serverOrigin.isEmpty()) {
            // The mirror would otherwise be unreachable or, worse, open. Never start half-configured.
            fail(Idioma.de("Falta emparejar con KnightCorp OS o configurar la frase del Tesla", "Pair with KnightCorp OS or set the Tesla phrase first"))
            return START_NOT_STICKY
        }

        goForeground()
        try {
            startCast(settings, token)
        } catch (e: Exception) {
            Log.e(TAG, "Cannot start cast", e)
            fail(Idioma.de("No se pudo iniciar la transmisión: ${e.message}", "Could not start sending: ${e.message}"))
        }
        return START_NOT_STICKY
    }

    private fun startCast(settings: PrexSettings, token: String) {
        val cast = VoiceboxCast(
            context = this,
            // Modo ligero: el Tesla carga fuentes e imágenes de este origen y no está en la tailnet → siempre el túnel.
            origin = if (settings.castMode == "ligero") settings.serverOrigin else PrexRuta.activoO(settings.serverOrigin),
            token = token,
            maxSide = settings.castMaxSide,
            fps = settings.castFps,
            quality = settings.castQuality,
            theme = settings.voiceboxTheme,
            onFrame = { frame -> server?.broadcastFrame(frame, true) },
            light = settings.castMode == "ligero",
            onMirror = { message -> server?.broadcastControl(message) },
            fastMirror = { server?.teslaLocal() == true },
            panels = settings.panelsEnabled,
            listener = object : VoiceboxWeb.Host {
                override fun onOffline(reason: String) { lastError.value = reason }
                override fun onVoiceboxLoaded() { lastError.value = null }
                override fun onUnauthorized() { lastError.value = Idioma.de("KnightCorp OS ha revocado este teléfono; vuelve a emparejar", "KnightCorp OS has revoked this phone; pair it again") }
            },
        )
        val port = settings.mirrorPort
        val server = MirrorServer(this, port, voiceboxOnly = true).apply {
            setTouchListener { event -> main.post { cast.touch(event) } }
            mirrorListener = { ok -> main.post { cast.mirrorStatus(ok) } }
            setViewportChangeListener { pane, w, h, _ -> if (pane == "primary") main.post { cast.resize(w, h) } }
            setKeyframeRequester { main.post { cast.resendLastFrame() } }
            setTextInputListener { text -> main.post { cast.typeText(text) } }
            setKeyEventListener { code -> main.post { cast.keyEvent(code) } }
            setBrowserConnectionListener { connected ->
                state.value = if (connected) State.CASTING else State.WAITING_FOR_TESLA
            }
        }
        server.respaldoInfo = {
            org.json.JSONObject()
                .put("local", com.castla.mirror.server.RespaldoLocal.urlLocal(port) ?: org.json.JSONObject.NULL)
                .put("hotspot", com.castla.mirror.server.RespaldoLocal.hotspotActivo(com.castla.mirror.server.RespaldoLocal.interfacesIpv4()))
                .put("tunel", settings.teslaUrl.ifBlank { null } ?: org.json.JSONObject.NULL)
                .put("tunelOk", tunnelStateFlow.value == TunnelState.CONNECTED)
        }
        cast.start()
        server.start(0)
        this.cast = cast
        this.server = server
        VoiceEntryBridge.server = server
        // The phrase is checked above: the tunnel can never publish an unprotected mirror.
        val tunnelToken = settings.tunnelToken
        if (settings.tunnelEnabled && tunnelToken != null) {
            tunnel = TunnelRunner(this, tunnelToken, settings.tunnelProtocol) { state, detail ->
                tunnelStateFlow.value = state
                tunnelDetail.value = detail
            }.also { it.start() }
        } else {
            tunnelStateFlow.value = TunnelState.OFF
        }
        CarModels.select(settings.carModel)   // Which car the OBD and the panda frames belong to
        if (settings.obdEnabled) startObd(settings, token)
        val pandaFrames = LatestFrames()
        canUplink = SalpicaderoUplink(PrexRuta.activoO(settings.serverOrigin), token, pandaFrames, SalpicaderoUplink.CAN_PATH).also { it.start() }
        pandaReception.value = PandaMotorReceiver().also { it.forward = pandaFrames; it.start() }
        mirada?.stop()
        mirada = MiradaRelay({ PrexRuta.activoO(settings.serverOrigin) }, token).also { it.start() }   // Foto de PrexPilot → PREX
        // The car's position for PREX's road warnings: only the panda's CAN gave it, and it is rarely plugged in.
        gps = PhoneGpsUplink(this, PrexRuta.activoO(settings.serverOrigin), token).takeIf { it.start() }
        state.value = State.WAITING_FOR_TESLA
        listeningPort.value = port
        lastError.value = null
        Log.i(TAG, "Casting voicebox on port $port")
    }

    /** Dashboard data while casting: the OBDLink's powertrain frames to PREX. Read only, never sends to the car. */
    private fun startObd(settings: PrexSettings, token: String) {
        val frames = LatestFrames()
        val up = SalpicaderoUplink(PrexRuta.activoO(settings.serverOrigin), token, frames).also { it.start() }
        uplink = up
        obd = ObdLinkReader(settings.obdName, frames) { s ->
            obdStateFlow.value = s
            up.state = s
            // The driver sees it on the phone, and PREX logs it, so a refusing adapter is diagnosed without a cable.
            main.post { if (obd != null) goForeground(Idioma.de("Voicebox en el Tesla · $s", "Voicebox on the Tesla · $s")) }
        }.also { it.start() }
    }

    private fun fail(reason: String) {
        lastError.value = reason
        state.value = State.ERROR
        stopSelf()
    }

    private fun goForeground(text: String = Idioma.de("El coche ve solo el voicebox", "The car sees only the voicebox")) {
        val manager = getSystemService(NotificationManager::class.java)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            manager.createNotificationChannel(
                NotificationChannel(CHANNEL, Idioma.de("Transmisión al Tesla", "Sending to the Tesla"), NotificationManager.IMPORTANCE_LOW)
            )
        }
        val open = PendingIntent.getActivity(
            this, 0, Intent(this, VoiceboxActivity::class.java), PendingIntent.FLAG_IMMUTABLE
        )
        val stop = PendingIntent.getService(
            this, 1, Intent(this, PrexCastService::class.java).setAction(ACTION_STOP), PendingIntent.FLAG_IMMUTABLE
        )
        val notification: Notification = NotificationCompat.Builder(this, CHANNEL)
            .setSmallIcon(R.drawable.ic_notification)
            .setContentTitle("KnightCorp OS en el Tesla")
            .setContentText(text)
            .setOnlyAlertOnce(true)
            .setOngoing(true)
            .setContentIntent(open)
            .addAction(0, "Detener", stop)
            .build()
        // Microphone type: the voicebox listens through the phone while the screen may be off. Location type too
        // when allowed: the GPS keeps reporting with the screen off. Asked only with the permission granted, or
        // Android 14+ refuses to start the service.
        val located = ContextCompat.checkSelfPermission(this, android.Manifest.permission.ACCESS_FINE_LOCATION) ==
            android.content.pm.PackageManager.PERMISSION_GRANTED
        val type = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            ServiceInfo.FOREGROUND_SERVICE_TYPE_MICROPHONE or (if (located) ServiceInfo.FOREGROUND_SERVICE_TYPE_LOCATION else 0)
        } else 0
        ServiceCompat.startForeground(this, NOTIFICATION_ID, notification, type)
    }

    override fun onDestroy() {
        if (VoiceEntryBridge.server === server) VoiceEntryBridge.server = null
        tunnel?.stop()
        tunnel = null
        uplink?.stop()
        uplink = null
        canUplink?.stop()
        canUplink = null
        mirada?.stop()
        mirada = null
        gps?.stop()
        pandaReception.value?.stop()
        pandaReception.value = null
        gps = null
        obd?.stop()
        obd = null
        listeningPort.value = null
        server?.stop()
        server = null
        cast?.stop()
        cast = null
        if (state.value != State.ERROR) state.value = State.STOPPED
        super.onDestroy()
    }

    companion object {
        private const val TAG = "PrexCastService"
        private const val CHANNEL = "prex_cast"
        private const val NOTIFICATION_ID = 9190
        private const val ACTION_STOP = "fyi.knightcorp.os.STOP_CAST"

        private val state = MutableStateFlow(State.STOPPED)
        private val lastError = MutableStateFlow<String?>(null)
        private val listeningPort = MutableStateFlow<Int?>(null)
        val mirrorPort: StateFlow<Int?> = listeningPort
        private val pandaReception = MutableStateFlow<PandaMotorReceiver?>(null)
        val pandaReceiver: StateFlow<PandaMotorReceiver?> = pandaReception
        val castState: StateFlow<State> = state
        val castError: StateFlow<String?> = lastError
        private val tunnelStateFlow = MutableStateFlow(TunnelState.OFF)
        private val tunnelDetail = MutableStateFlow<String?>(null)
        val tunnelState: StateFlow<TunnelState> = tunnelStateFlow
        val tunnelMessage: StateFlow<String?> = tunnelDetail
        private val obdStateFlow = MutableStateFlow<String?>(null)
        val obdState: StateFlow<String?> = obdStateFlow

        fun start(context: Context) {
            ContextCompat.startForegroundService(context, Intent(context, PrexCastService::class.java))
        }

        fun stop(context: Context) {
            context.startService(Intent(context, PrexCastService::class.java).setAction(ACTION_STOP))
        }
    }
}
