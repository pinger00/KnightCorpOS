package com.castla.mirror.server

import com.castla.mirror.shizuku.ShellArg
import com.castla.mirror.BuildConfig
import android.content.Context
import android.util.Log
import fi.iki.elonen.NanoWSD
import fi.iki.elonen.NanoWSD.WebSocket
import org.json.JSONObject
import java.security.SecureRandom
import java.util.Base64
import java.util.concurrent.ConcurrentHashMap
import com.castla.mirror.security.AccessPhrase
import com.castla.mirror.diagnostics.DiagnosticEvent
import com.castla.mirror.diagnostics.MirrorDiagnostics
import com.castla.mirror.utils.AppCategoryClassifier
import com.castla.mirror.ott.OttCatalog

data class TouchEvent(val action: String, val x: Float, val y: Float, val pointerId: Int, val pane: String = "primary")

/**
 * @param voiceboxOnly PREX mode: the Tesla page skips the phone's app launcher, never lists
 *   installed apps and goes straight to the MJPEG stream of the voicebox display.
 */
class MirrorServer(
    private val context: Context,
    port: Int = DEFAULT_PORT,
    private val voiceboxOnly: Boolean = false,
) : NanoWSD(port) {

    companion object {
        private const val TAG = "MirrorServer"

        /**
         * Rate-limit key. Behind cloudflared every connection comes from loopback, so the
         * real client is CF-Connecting-IP; the header is trusted only from loopback.
         */
        fun clientKeyFor(remoteIp: String?, headers: Map<String, String>): String {
            val peer = remoteIp.orEmpty()
            val loopback = peer == "127.0.0.1" || peer == "::1" || peer == "0:0:0:0:0:0:0:1"
            val forwarded = headers["cf-connecting-ip"]?.trim().orEmpty()
            return if (loopback && forwarded.isNotEmpty() && forwarded.length <= 64 &&
                forwarded.all { it.isLetterOrDigit() || it == '.' || it == ':' }) forwarded else peer
        }
        const val DEFAULT_PORT = 9190
        const val AUTH_VERSION = 2
        private val WEBSOCKET_PATHS = setOf("/ws/video", "/ws/control", "/ws/audio")
        // Prefix only: the tag carries ?v=<version> since pre11.5, and the exact old tag no longer matched,
        // so the voicebox-only flag was never injected and the car stayed on «Loading...».
        private const val VOICEBOX_MARKER = "<script src=\"js/decoder.js"
        private const val VOICEBOX_ONLY_SNIPPET =
            "<script>window.PREX_VOICEBOX_ONLY=true;</script>" +
            "<style>#web-launcher,#split-drawer,#home-btn{display:none!important}</style>\n    "
    }

    private val primaryVideoSockets = mutableSetOf<VideoStreamSocket>()
    private val secondaryVideoSockets = mutableSetOf<VideoStreamSocket>()
    private val controlSockets = mutableSetOf<ControlSocket>()
    private val audioSockets = mutableSetOf<AudioStreamSocket>()
    private val videoCodecGate = VideoCodecGate()

    private var onTouchListener: ((TouchEvent) -> Unit)? = null
    private var onCodecModeListener: ((String) -> Unit)? = null
    private var onViewportChangeListener: ((String, Int, Int, String) -> Unit)? = null
    private var onTextInputListener: ((String) -> Unit)? = null
    private var onKeyEventListener: ((Int) -> Unit)? = null
    private var onCompositionUpdateListener: ((Int, String) -> Unit)? = null
    private var onAudioCodecListener: ((String) -> Unit)? = null
    private var onPrimaryKeyframeRequest: (() -> Unit)? = null
    private var onSecondaryKeyframeRequest: (() -> Unit)? = null
    private var networkCongestionListener: (() -> Unit)? = null
    
    // Web Launcher specific listeners
    private var onGoHomeListener: (() -> Unit)? = null
    private var onAppLaunchListener: ((String, String?, Boolean, String) -> Unit)? = null
    private var onCloseSplitListener: (() -> Unit)? = null
    private var onDisplayDensityListener: ((Float) -> Unit)? = null
    private var onQualityReportListener: ((Int, Double, Int) -> Unit)? = null
    private var onBubbleClosedListener: (() -> Unit)? = null

    // Track active connection status
    private var isBrowserConnected = false
    private var onBrowserConnectionListener: ((Boolean) -> Unit)? = null
    private var onAudioSocketConnectedListener: (() -> Unit)? = null

    // Cached thermal status JSON — sent immediately to new control sockets
    // to prevent race where browser connects before thermal broadcast arrives.
    @Volatile private var cachedThermalJson: String? = null

    private var cachedSpsPps: ByteArray? = null

    // Persisted so a restart of the cast service does not make the Tesla ask for the phrase again.
    private val webSessions = WebSessionStore { context.getSharedPreferences("castla_web_sessions", Context.MODE_PRIVATE) }
    private val authLock = Any()
    private val authGuard = WebAuthGuard()
    private val wifiProbe = WifiProbe()
    private val wifiNativeProbe = WifiNativeProbe(context)
    private data class PendingPhraseChallenge(val value: AccessChallenge, val client: String, val phraseCiphertext: String,
                                              val voiceCode: List<String> = emptyList())
    // Challenge ids whose voice code was read aloud near the phone; the Tesla page collects its session.
    private val voiceVerified = ConcurrentHashMap.newKeySet<String>()
    private val voiceAttempts = ArrayDeque<Long>()
    private val pendingChallenges = ConcurrentHashMap<String, PendingPhraseChallenge>()
    private val sessionRandom = SecureRandom()

    /** Datos del respaldo local para la página del Tesla (los pone PrexCastService); null = sin respaldo. */
    @Volatile var respaldoInfo: (() -> JSONObject)? = null

    private fun encryptedPhrase(): String = context.getSharedPreferences("castla_settings", Context.MODE_PRIVATE)
        .getString("web_access_phrase_encrypted", "") ?: ""

    // PREX never serves anonymously: the mirror may be published through a
    // tunnel, so without a configured phrase every API and socket stays closed.
    private fun isWebAuthRequired(): Boolean = true

    private fun sessionToken(session: IHTTPSession): String? {
        val cookie = session.headers["cookie"] ?: return null
        return cookie.split(';').asSequence().map { it.trim() }
            .firstOrNull { it.startsWith("castla_session=") }
            ?.substringAfter('=')?.takeIf { it.length in 40..64 }
    }

    fun isWebSessionValid(session: IHTTPSession): Boolean {
        if (!isWebAuthRequired()) return true
        if (encryptedPhrase().isEmpty()) return false
        val token = sessionToken(session) ?: return false
        val savedPhrase = encryptedPhrase()
        return webSessions.isValid(token, savedPhrase, System.currentTimeMillis())
    }

    private fun sameOrigin(session: IHTTPSession): Boolean {
        val origin = session.headers["origin"] ?: return false
        val host = session.headers["host"] ?: return false
        return try {
            val uri = java.net.URI(origin)
            (uri.scheme == "https" || uri.scheme == "http") && uri.rawAuthority.equals(host, ignoreCase = true)
        } catch (_: Exception) { false }
    }

    override fun serve(session: IHTTPSession): Response {
        val websocketRequested = isWebsocketRequested(session)
        if (websocketRequested && session.uri !in WEBSOCKET_PATHS) {
            return newFixedLengthResponse(Response.Status.NOT_FOUND, "text/plain", "Not Found")
        }
        if (!isWebAuthRequired()) return super.serve(session)
        if (websocketRequested) {
            if (!isWebSessionValid(session) || !sameOrigin(session)) {
                return newFixedLengthResponse(Response.Status.FORBIDDEN, "text/plain", "Forbidden")
            }
        } else {
            val path = session.uri
            val authRoute = path == "/api/auth/status" || path == "/api/auth/challenge" || path == "/api/auth/verify" ||
                path == "/api/auth/voice" || path == "/api/auth/logout" || path == "/api/auth/adopt"
            if (path.startsWith("/api/") && !authRoute && !isWebSessionValid(session)) {
                return jsonResponse(Response.Status.UNAUTHORIZED, JSONObject().put("error", "Authentication required"))
            }
        }
        return super.serve(session)
    }

    private fun jsonResponse(status: Response.IStatus, json: JSONObject): Response =
        newFixedLengthResponse(status, "application/json; charset=utf-8", json.toString()).also {
            it.addHeader("Cache-Control", "no-store")
            it.addHeader("X-Content-Type-Options", "nosniff")
        }

    private fun readRequestBody(session: IHTTPSession): String? = try {
        val files = HashMap<String, String>()
        session.parseBody(files)
        files["postData"]
    } catch (_: Exception) { null }

    private fun clientKey(session: IHTTPSession): String = clientKeyFor(session.remoteIpAddress, session.headers)

    private fun challenge(session: IHTTPSession): Response = synchronized(authLock) {
        val savedPhrase = encryptedPhrase()
        if (savedPhrase.isEmpty()) return jsonResponse(Response.Status.CONFLICT, JSONObject().put("error", "Access phrase is not configured"))
        val now = System.currentTimeMillis()
        val client = clientKey(session)
        if (!authGuard.allowChallenge(client, now)) {
            return jsonResponse(Response.Status.TOO_MANY_REQUESTS, JSONObject().put("error", "Try again later"))
        }
        pendingChallenges.entries.removeIf { it.value.value.expiresAt < now || it.value.client == client }
        if (pendingChallenges.size >= 128) return jsonResponse(Response.Status.TOO_MANY_REQUESTS, JSONObject().put("error", "Too many active challenges"))
        val phrase = try { AccessPhrase.read(savedPhrase) }
        catch (_: Exception) { return jsonResponse(Response.Status.SERVICE_UNAVAILABLE, JSONObject().put("error", "Access phrase unavailable on this device")) }
        val challengeId = Base64.getUrlEncoder().withoutPadding().encodeToString(ByteArray(24).also(sessionRandom::nextBytes))
        val value = AccessChallengeFactory.create(challengeId, phrase, AccessPhrase.challengeWordPool(), now)
        val voiceCode = VoiceEntry.newCode(AccessPhrase.challengeWordPool(), phrase)
        pendingChallenges[challengeId] = PendingPhraseChallenge(value, client, savedPhrase, voiceCode)
        val choices = org.json.JSONArray()
        value.choices.forEach { row -> choices.put(org.json.JSONArray(row)) }
        return jsonResponse(Response.Status.OK, JSONObject()
            .put("id", challengeId)
            .put("expiresInMs", AccessChallengeFactory.LIFETIME_MS)
            .put("choices", choices)
            .put("voiceCode", org.json.JSONArray(voiceCode)))
    }

    private fun verifyChallenge(session: IHTTPSession): Response {
        val contentLength = session.headers["content-length"]?.toLongOrNull()
        if (contentLength != null && contentLength > 4096L) {
            return jsonResponse(Response.Status.PAYLOAD_TOO_LARGE, JSONObject().put("error", "Invalid request"))
        }
        if (contentLength == null || contentLength <= 0 || session.headers.containsKey("transfer-encoding") ||
            !session.headers["content-type"].orEmpty().substringBefore(';').trim().equals("application/json", true)) {
            return jsonResponse(Response.Status.BAD_REQUEST, JSONObject().put("error", "Invalid request"))
        }
        val rawBody = readRequestBody(session)
        if (rawBody != null && rawBody.toByteArray(Charsets.UTF_8).size > 4096) {
            return jsonResponse(Response.Status.PAYLOAD_TOO_LARGE, JSONObject().put("error", "Invalid request"))
        }
        val body = try { JSONObject(rawBody ?: "{}") } catch (_: Exception) { JSONObject() }
        return synchronized(authLock) { verifyChallengeBody(session, body) }
    }

    private fun verifyChallengeBody(session: IHTTPSession, body: JSONObject): Response {
        val savedPhrase = encryptedPhrase()
        if (savedPhrase.isEmpty()) return jsonResponse(Response.Status.CONFLICT, JSONObject().put("error", "Access phrase is not configured"))
        val client = clientKey(session)
        val now = System.currentTimeMillis()
        val result = authGuard.verify(client, now) {
            val pending = pendingChallenges.remove(body.optString("id", ""))
            val answers = try {
                body.getJSONArray("answers").let { array -> List(array.length()) { array.getString(it) } }
            } catch (_: Exception) { emptyList() }
            pending != null && pending.client == client && pending.phraseCiphertext == savedPhrase && pending.value.verify(answers, now)
        }
        when (result) {
            WebAuthGuard.VerificationResult.LIMITED -> return jsonResponse(Response.Status.TOO_MANY_REQUESTS, JSONObject().put("error", "Try again later"))
            WebAuthGuard.VerificationResult.FAILED -> return jsonResponse(Response.Status.UNAUTHORIZED, JSONObject().put("error", "Phrase challenge failed"))
            WebAuthGuard.VerificationResult.VERIFIED -> Unit
        }
        return startWebSession(session, savedPhrase, now)
    }

    /** The voicebox heard something while a Tesla waits at the entry screen: does it match a code? */
    fun voiceAttempt(heard: String): Boolean = synchronized(authLock) {
        val now = System.currentTimeMillis()
        while (voiceAttempts.isNotEmpty() && now - voiceAttempts.first() > 60_000L) voiceAttempts.removeFirst()
        if (voiceAttempts.size >= 20) return false
        voiceAttempts.addLast(now)
        val match = pendingChallenges.entries.firstOrNull { (_, pending) ->
            pending.value.expiresAt >= now && pending.voiceCode.isNotEmpty() && VoiceEntry.matches(pending.voiceCode, heard)
        } ?: return false
        voiceVerified.add(match.key)
        true
    }

    fun hasPendingVoiceEntry(): Boolean {
        val now = System.currentTimeMillis()
        return pendingChallenges.values.any { it.value.expiresAt >= now && it.voiceCode.isNotEmpty() }
    }

    /** The Tesla page asks whether its code was read aloud; if so it receives its session here. */
    private fun voiceSession(session: IHTTPSession): Response = synchronized(authLock) {
        // Same body limits as /api/auth/verify: a small JSON object, nothing else.
        val contentLength = session.headers["content-length"]?.toLongOrNull()
        if (contentLength == null || contentLength <= 0 || contentLength > 1024 || session.headers.containsKey("transfer-encoding") ||
            !session.headers["content-type"].orEmpty().substringBefore(';').trim().equals("application/json", true)) {
            return jsonResponse(Response.Status.BAD_REQUEST, JSONObject().put("error", "Invalid request"))
        }
        val savedPhrase = encryptedPhrase()
        if (savedPhrase.isEmpty()) return jsonResponse(Response.Status.CONFLICT, JSONObject().put("error", "Access phrase is not configured"))
        val raw = readRequestBody(session)
        val id = try { JSONObject(raw ?: "{}").optString("id", "") } catch (_: Exception) { "" }
        val now = System.currentTimeMillis()
        val pending = pendingChallenges[id]
        if (pending == null || pending.client != clientKey(session) || pending.value.expiresAt < now) {
            return jsonResponse(Response.Status.NOT_FOUND, JSONObject().put("error", "No active challenge"))
        }
        if (!voiceVerified.remove(id) || pending.phraseCiphertext != savedPhrase) {
            return jsonResponse(Response.Status.OK, JSONObject().put("pending", true))
        }
        pendingChallenges.remove(id)
        return startWebSession(session, savedPhrase, now)
    }

    private fun startWebSession(session: IHTTPSession, savedPhrase: String, now: Long): Response {
        val tokenBytes = ByteArray(32).also(sessionRandom::nextBytes)
        val token = Base64.getUrlEncoder().withoutPadding().encodeToString(tokenBytes)
        if (!webSessions.add(token, savedPhrase, now)) {
            return jsonResponse(Response.Status.TOO_MANY_REQUESTS, JSONObject().put("error", "Too many active sessions"))
        }
        val response = jsonResponse(Response.Status.OK, JSONObject().put("ok", true))
        val secure = session.headers["x-forwarded-proto"]?.equals("https", true) == true ||
            session.headers["origin"]?.startsWith("https://", true) == true
        response.addHeader("Set-Cookie", "castla_session=$token; Path=/; Max-Age=${WebSessionStore.COOKIE_MAX_AGE_S}; HttpOnly; SameSite=Strict" + if (secure) "; Secure" else "")
        return response
    }

    fun setTouchListener(listener: (TouchEvent) -> Unit) {
        onTouchListener = listener
    }

    fun setCodecModeListener(listener: (String) -> Unit) {
        onCodecModeListener = listener
    }

    fun setViewportChangeListener(listener: (String, Int, Int, String) -> Unit) {
        onViewportChangeListener = listener
    }

    fun setTextInputListener(listener: (String) -> Unit) {
        onTextInputListener = listener
    }

    fun setKeyEventListener(listener: (Int) -> Unit) {
        onKeyEventListener = listener
    }

    fun setCompositionUpdateListener(listener: (Int, String) -> Unit) {
        onCompositionUpdateListener = listener
    }

    fun setAudioCodecListener(listener: (String) -> Unit) {
        onAudioCodecListener = listener
    }

    fun setKeyframeRequester(channel: String = "primary", requester: () -> Unit) {
        if (channel == "secondary") onSecondaryKeyframeRequest = requester else onPrimaryKeyframeRequest = requester
    }
    
    fun setNetworkCongestionListener(listener: () -> Unit) {
        networkCongestionListener = listener
    }

    fun setBrowserConnectionListener(listener: ((Boolean) -> Unit)?) {
        onBrowserConnectionListener = listener
        // Fire immediately if already connected
        if (isBrowserConnected) listener?.invoke(true)
    }

    fun setAudioSocketConnectedListener(listener: (() -> Unit)?) {
        onAudioSocketConnectedListener = listener
    }

    fun setGoHomeListener(listener: () -> Unit) {
        onGoHomeListener = listener
    }
    
    fun setAppLaunchListener(listener: (String, String?, Boolean, String) -> Unit) {
        onAppLaunchListener = listener
    }

    fun setCloseSplitListener(listener: () -> Unit) {
        onCloseSplitListener = listener
    }

    fun setDisplayDensityListener(listener: (Float) -> Unit) {
        onDisplayDensityListener = listener
    }

    fun setQualityReportListener(listener: (Int, Double, Int) -> Unit) {
        onQualityReportListener = listener
    }

    fun setBubbleClosedListener(listener: () -> Unit) {
        onBubbleClosedListener = listener
    }

    fun isBrowserConnected(): Boolean = isBrowserConnected


    fun onCloseSplitRequest() {
        onCloseSplitListener?.invoke()
    }

    fun onDisplayDensityChange(scale: Float) {
        onDisplayDensityListener?.invoke(scale)
    }

    private fun updateConnectionState() {
        val connected = primaryVideoSockets.isNotEmpty() || secondaryVideoSockets.isNotEmpty() || controlSockets.isNotEmpty()
        if (connected != isBrowserConnected) {
            isBrowserConnected = connected
            if (!connected) {
                MirrorDiagnostics.log(DiagnosticEvent.SOCKET_DISCONNECTED,
                    "all browser sockets closed")
            }
            onBrowserConnectionListener?.invoke(connected)
        }
    }

    fun registerVideoSocket(channel: String, socket: VideoStreamSocket) {
        synchronized(videoCodecGate) {
            val sockets = if (channel == "secondary") secondaryVideoSockets else primaryVideoSockets
            sockets.add(socket)
            Log.i(TAG, "$channel video client connected (total: ${sockets.size})")

            val cached = if (channel == "secondary") cachedSecondarySpsPps else cachedPrimarySpsPps
            if (videoCodecGate.allowsCodecConfig()) cached?.let {
                socket.sendBinary(it)
                Log.i(TAG, "Sent cached SPS/PPS to new $channel video client")
            }
        }

        updateConnectionState()
        onKeyframeRequest(channel)
    }

    fun unregisterVideoSocket(channel: String, socket: VideoStreamSocket) {
        synchronized(videoCodecGate) {
            val sockets = if (channel == "secondary") secondaryVideoSockets else primaryVideoSockets
            sockets.remove(socket)
            Log.i(TAG, "$channel video client disconnected (total: ${sockets.size})")
        }
        updateConnectionState()
    }

    /** PREX light cast: status from the Tesla page, and a request to resend the whole voicebox page. */
    @Volatile var mirrorListener: ((ok: Boolean?) -> Unit)? = null   // null = resync / new viewer
    fun onMirrorStatus(ok: Boolean) { mirrorListener?.invoke(ok) }
    fun onMirrorResync() { mirrorListener?.invoke(null) }

    // Sends never on the caller's (main) thread: Android forbids network there (NetworkOnMainThreadException).
    private val controlSender = java.util.concurrent.Executors.newSingleThreadExecutor { r -> Thread(r, "PrexMirrorSend").apply { isDaemon = true } }

    private val mirrorQueue = MirrorQueue()

    fun broadcastControl(text: String) {
        if (!mirrorQueue.offer(text)) return   // the running drain will send it, merged if possible
        controlSender.execute {
            while (true) {
                val next = mirrorQueue.next() ?: break
                val sockets = synchronized(controlSockets) { controlSockets.toList() }
                for (socket in sockets) {
                    try { socket.send(next) } catch (e: Exception) { Log.w(TAG, "Mirror message not sent", e) }
                }
            }
        }
    }

    /** True when a Tesla control socket comes straight to this phone (local address), not through
     *  cloudflared, which reaches the server from loopback. */
    fun teslaLocal(): Boolean = synchronized(controlSockets) {
        controlSockets.any { !RespaldoLocal.esLoopback(it.handshakeRequest.remoteIpAddress) }
    }

    fun registerControlSocket(socket: ControlSocket) {
        mirrorListener?.invoke(null)
        controlSockets.add(socket)
        Log.i(TAG, "Control client connected (total: ${controlSockets.size})")

        // Replay cached thermal status to new client immediately
        cachedThermalJson?.let { json ->
            try { socket.send(json) }
            catch (e: Exception) { Log.w(TAG, "Failed to send cached thermal status", e) }
        }

        updateConnectionState()
    }

    fun unregisterControlSocket(socket: ControlSocket) {
        controlSockets.remove(socket)
        Log.i(TAG, "Control client disconnected (total: ${controlSockets.size})")
        updateConnectionState()
    }

    fun registerAudioSocket(socket: AudioStreamSocket) {
        audioSockets.add(socket)
        Log.i(TAG, "Audio client connected (total: ${audioSockets.size})")
        onAudioSocketConnectedListener?.invoke()
        cachedAudioConfig?.let {
            socket.sendBinary(it)
            Log.i(TAG, "Replayed audio config to new client (${it.size} bytes)")
        }
    }

    fun unregisterAudioSocket(socket: AudioStreamSocket) {
        audioSockets.remove(socket)
        Log.i(TAG, "Audio client disconnected (total: ${audioSockets.size})")
    }

    private var primaryFrameSeqNum: Int = 0
    private var secondaryFrameSeqNum: Int = 0

    private fun fillVideoHeader(data: ByteArray, flags: Byte, seq: Int) {
        val tsMs = android.os.SystemClock.elapsedRealtime().toInt()
        data[0] = flags
        data[1] = (seq and 0xFF).toByte()
        data[2] = ((seq shr 8) and 0xFF).toByte()
        data[3] = (tsMs and 0xFF).toByte()
        data[4] = ((tsMs shr 8) and 0xFF).toByte()
        data[5] = ((tsMs shr 16) and 0xFF).toByte()
        data[6] = ((tsMs shr 24) and 0xFF).toByte()
        data[7] = 0.toByte() // reserved
    }

    private fun buildVideoHeader(flags: Byte, seq: Int): ByteArray {
        val tsMs = android.os.SystemClock.elapsedRealtime().toInt()
        val buf = java.nio.ByteBuffer.allocate(8).order(java.nio.ByteOrder.LITTLE_ENDIAN)
        buf.put(flags)
        buf.putShort(seq.toShort())  // seqLo, seqHi (2 bytes LE)
        buf.putInt(tsMs)             // tsMs_0~3 (4 bytes LE)
        buf.put(0.toByte())          // reserved
        return buf.array()
    }

    private var cachedPrimarySpsPps: ByteArray? = null
    private var cachedSecondarySpsPps: ByteArray? = null

    fun broadcastSpsPps(data: ByteArray, channel: String = "primary") = synchronized(videoCodecGate) {
        if (!videoCodecGate.allowsCodecConfig()) return
        val buffer = ByteArray(8 + data.size)
        fillVideoHeader(buffer, 0x02, 0)
        System.arraycopy(data, 0, buffer, 8, data.size)
        val sockets = if (channel == "secondary") secondaryVideoSockets else primaryVideoSockets
        if (channel == "secondary") cachedSecondarySpsPps = buffer else cachedPrimarySpsPps = buffer

        val deadSockets = mutableListOf<VideoStreamSocket>()
        for (socket in sockets) {
            try {
                socket.sendBinary(buffer)
            } catch (e: Exception) {
                deadSockets.add(socket)
            }
        }
        deadSockets.forEach { unregisterVideoSocket(channel, it) }
    }

    fun broadcastFrame(data: ByteArray, isKeyFrame: Boolean, channel: String = "primary") = synchronized(videoCodecGate) {
        if (!videoCodecGate.allowsFrame(data)) return
        val seq = if (channel == "secondary") ++secondaryFrameSeqNum else ++primaryFrameSeqNum
        val flags: Byte = if (isKeyFrame) 0x01 else 0x00
        
        // Check if this is a pre-allocated array from VideoEncoder (size > 8)
        val frame = if (data.size > 8 && data[8] == 0.toByte() && data[9] == 0.toByte() && data[10] == 0.toByte() && data[11] == 1.toByte()) {
            // New VideoEncoder: The 8-byte padding is already at the start, just fill it in
            fillVideoHeader(data, flags, seq)
            data
        } else if (data.size > 8 && (data[0] == 0.toByte() && data[1] == 0.toByte() && data[2] == 0.toByte() && data[3] == 0.toByte())) {
            // New VideoEncoder: The 8 bytes are empty. Fill them.
            fillVideoHeader(data, flags, seq)
            data
        } else {
            // Fallback for MJPEG Encoder or old pipelines that don't pre-allocate 8 bytes
            val header = buildVideoHeader(flags, seq)
            header + data
        }

        val sockets = if (channel == "secondary") secondaryVideoSockets else primaryVideoSockets
        val deadSockets = mutableListOf<VideoStreamSocket>()
        for (socket in sockets) {
            try {
                socket.sendBinary(frame)
            } catch (e: Exception) {
                deadSockets.add(socket)
            }
        }
        deadSockets.forEach { unregisterVideoSocket(channel, it) }
    }

    private var cachedAudioConfig: ByteArray? = null

    fun broadcastAudio(data: ByteArray) {
        if (data.isNotEmpty() && data[0] == 0x00.toByte()) {
            cachedAudioConfig = data
        }

        val deadSockets = mutableListOf<AudioStreamSocket>()
        for (socket in audioSockets) {
            try {
                socket.sendBinary(data)
            } catch (e: Exception) {
                deadSockets.add(socket)
            }
        }
        deadSockets.forEach { unregisterAudioSocket(it) }
    }

    fun controlSocketCount(): Int = controlSockets.size

    fun broadcastControlMessage(json: String) {
        // Cache thermal status so new control sockets receive it immediately
        if (json.contains("\"thermalStatus\"")) {
            cachedThermalJson = json
        }
        val deadSockets = mutableListOf<ControlSocket>()
        for (socket in controlSockets) {
            try {
                if (!isWebSessionValid(socket.handshakeRequest)) {
                    try { socket.close(NanoWSD.WebSocketFrame.CloseCode.PolicyViolation, "session expired", false) } catch (_: Exception) {}
                    deadSockets.add(socket)
                    continue
                }
                socket.send(json)
            } catch (e: Exception) {
                deadSockets.add(socket)
            }
        }
        deadSockets.forEach { unregisterControlSocket(it) }
    }
    
    // Callbacks from ControlSocket
    fun onTouchEvent(event: TouchEvent) {
        onTouchListener?.invoke(event)
    }
    
    fun onKeyframeRequest(channel: String = "primary") {
        if (channel == "secondary") onSecondaryKeyframeRequest?.invoke() else onPrimaryKeyframeRequest?.invoke()
    }
    
    fun onNetworkCongestion() {
        networkCongestionListener?.invoke()
    }
    
    fun onCodecModeRequest(mode: String) {
        // Serialize the switch with frame enqueueing. Once control acknowledges
        // MJPEG, a newly opened video socket cannot receive the old H.264 stream.
        synchronized(videoCodecGate) {
            videoCodecGate.requestMode(mode)
            if (!videoCodecGate.allowsCodecConfig()) {
                cachedPrimarySpsPps = null
                cachedSecondarySpsPps = null
            }
        }
        onCodecModeListener?.invoke(mode)
    }
    
    fun onViewportChange(pane: String, width: Int, height: Int, layoutMode: String = "") {
        onViewportChangeListener?.invoke(pane, width, height, layoutMode)
    }
    
    fun onTextInput(text: String) {
        onTextInputListener?.invoke(text)
    }
    
    fun onKeyEvent(keyCode: Int) {
        onKeyEventListener?.invoke(keyCode)
    }
    
    fun onCompositionUpdate(backspaces: Int, text: String) {
        onCompositionUpdateListener?.invoke(backspaces, text)
    }
    
    fun onGoHomeRequest() {
        onGoHomeListener?.invoke()
    }
    
    fun onAudioCodecRequest(codec: String) {
        onAudioCodecListener?.invoke(codec)
    }
    
    fun onAppLaunchRequest(pkg: String, componentName: String? = null, splitMode: Boolean = false, pane: String = if (splitMode) "secondary" else "primary") {
        // El nombre acaba en órdenes de shell («am force-stop …»): vacío (cerrar el panel) o un nombre de app, nada más
        if ((pkg.isNotEmpty() && !ShellArg.esApp(pkg)) || (componentName != null && !ShellArg.esApp(componentName))) {
            Log.w(TAG, "App con nombre no válido: no se abre")
            return
        }
        onAppLaunchListener?.invoke(pkg, componentName, splitMode, pane)
    }

    fun onQualityReport(droppedFrames: Int, avgDelayMs: Double, backlogDrops: Int) {
        onQualityReportListener?.invoke(droppedFrames, avgDelayMs, backlogDrops)
    }

    fun onBubbleClosed() {
        onBubbleClosedListener?.invoke()
    }


    override fun openWebSocket(handshake: IHTTPSession): WebSocket {
        val uri = handshake.uri
        val channel = handshake.parameters["channel"]?.firstOrNull()
            ?: if (uri.contains("secondary")) "secondary" else "primary"

        return when (uri) {
            "/ws/video" -> VideoStreamSocket(handshake, this, channel)
            "/ws/control" -> ControlSocket(handshake, this)
            "/ws/audio" -> AudioStreamSocket(handshake, this)
            else -> throw IllegalArgumentException("Unknown WebSocket route")
        }
    }

    override fun serveHttp(session: IHTTPSession): Response {
        var uri = session.uri
        if (uri == "/") uri = "/index.html"

        if (uri == "/api/auth/status") {
            return jsonResponse(Response.Status.OK, JSONObject()
                .put("authVersion", AUTH_VERSION)
                .put("required", isWebAuthRequired())
                .put("authenticated", isWebSessionValid(session)))
        }
        if (uri == "/api/auth/challenge") {
            if (session.method != Method.GET) return jsonResponse(Response.Status.METHOD_NOT_ALLOWED, JSONObject().put("error", "GET required"))
            return challenge(session)
        }
        if (uri == "/api/auth/verify") {
            if (session.method != Method.POST) return jsonResponse(Response.Status.METHOD_NOT_ALLOWED, JSONObject().put("error", "POST required"))
            return verifyChallenge(session)
        }
        if (uri == "/api/auth/voice") {
            if (session.method != Method.POST) return jsonResponse(Response.Status.METHOD_NOT_ALLOWED, JSONObject().put("error", "POST required"))
            return voiceSession(session)
        }
        if (uri == "/api/auth/adopt") {
            // La página del túnel salta a la dirección local con su sesión; aquí se guarda como cookie de este
            // otro origen. Solo vale una sesión que ya existe y sigue viva: no crea ninguna.
            if (session.method != Method.POST) return jsonResponse(Response.Status.METHOD_NOT_ALLOWED, JSONObject().put("error", "POST required"))
            val token = try { JSONObject(readRequestBody(session) ?: "").optString("token") } catch (_: Exception) { "" }
            val phrase = encryptedPhrase()
            if (token.length !in 40..64 || phrase.isEmpty() || !webSessions.isValid(token, phrase, System.currentTimeMillis())) {
                return jsonResponse(Response.Status.UNAUTHORIZED, JSONObject().put("error", "Sesión no válida"))
            }
            return jsonResponse(Response.Status.OK, JSONObject().put("ok", true)).also {
                it.addHeader("Set-Cookie", "castla_session=$token; Path=/; Max-Age=${WebSessionStore.COOKIE_MAX_AGE_S}; HttpOnly; SameSite=Strict")
            }
        }
        if (uri == "/api/respaldo") {
            // Ya autenticada (puerta de serve). La sesión va a la página para poder entrar por la dirección local.
            val info = respaldoInfo?.invoke() ?: JSONObject()
            return jsonResponse(Response.Status.OK, info.put("token", sessionToken(session)))
        }
        if (uri == "/api/auth/logout") {
            sessionToken(session)?.let(webSessions::remove)
            return jsonResponse(Response.Status.OK, JSONObject().put("ok", true)).also {
                it.addHeader("Set-Cookie", "castla_session=; Path=/; Max-Age=0; HttpOnly; SameSite=Strict; Secure")
            }
        }
        
        if (voiceboxOnly && uri == "/api/wifi-probe") return serveWifiProbe(session)
        if (voiceboxOnly && uri == "/api/wifi-probe/native") return serveNativeWifiProbe(session)

        // Handle API routes for Native Web Launcher
        if (voiceboxOnly && (uri == "/api/apps" || uri.startsWith("/api/icon"))) {
            return newFixedLengthResponse(Response.Status.NOT_FOUND, "text/plain", "Not Found")
        }
        if (uri == "/api/apps") {
            return serveAppList()
        } else if (uri.startsWith("/api/icon")) {
            val pkg = session.parameters["pkg"]?.firstOrNull()
            if (pkg != null) {
                return serveAppIcon(pkg)
            }
        }
        
        return serveAsset(uri)
    }
    
    private fun serveWifiProbe(session: IHTTPSession): Response {
        val token = sessionToken(session)
            ?: return jsonResponse(Response.Status.UNAUTHORIZED, JSONObject().put("error", "Authentication required"))
        val code = session.parameters["code"]?.firstOrNull()?.lowercase().orEmpty()
        val notFound = { jsonResponse(Response.Status.NOT_FOUND, JSONObject().put("error", "Código caducado o incorrecto.")) }
        if (session.method == Method.GET) {
            return wifiProbe.read(token, code)?.let { jsonResponse(Response.Status.OK, it) } ?: notFound()
        }
        if (session.method != Method.POST || !sameOrigin(session)) {
            return jsonResponse(Response.Status.FORBIDDEN, JSONObject().put("error", "Solicitud no permitida."))
        }
        val sdp = readWifiSdp(session)
            ?: return jsonResponse(Response.Status.BAD_REQUEST, JSONObject().put("error", "Descripción de conexión inválida."))
        if (code.isNotEmpty()) {
            return if (wifiProbe.answer(token, code, sdp)) jsonResponse(Response.Status.OK, JSONObject().put("ok", true)) else notFound()
        }
        val created = wifiProbe.create(token, sdp)
            ?: return jsonResponse(Response.Status.TOO_MANY_REQUESTS, JSONObject().put("error", "Hay varias pruebas abiertas. Espera dos minutos."))
        return jsonResponse(Response.Status.OK, JSONObject().put("code", created))
    }

    override fun stop() {
        wifiNativeProbe.close()
        super.stop()
    }

    private fun readWifiSdp(session: IHTTPSession): String? {
        val length = session.headers["content-length"]?.toLongOrNull()
        if (length == null || length !in 1..16_384 || session.headers.containsKey("transfer-encoding") ||
            session.headers["content-type"].orEmpty().substringBefore(';').trim() != "application/json") return null
        val sdp = try { JSONObject(readRequestBody(session).orEmpty()).optString("sdp") } catch (_: Exception) { "" }
        return sdp.takeIf { it.startsWith("v=0") && it.length <= 15_000 }
    }

    private fun serveNativeWifiProbe(session: IHTTPSession): Response {
        if (session.method != Method.POST || !sameOrigin(session)) {
            return jsonResponse(Response.Status.FORBIDDEN, JSONObject().put("error", "Solicitud no permitida."))
        }
        val sdp = readWifiSdp(session)
            ?: return jsonResponse(Response.Status.BAD_REQUEST, JSONObject().put("error", "Descripción de conexión inválida."))
        return try {
            jsonResponse(Response.Status.OK, wifiNativeProbe.answer(sdp))
        } catch (error: Exception) {
            Log.w(TAG, "No se pudo iniciar la prueba Wi-Fi", error)
            jsonResponse(Response.Status.SERVICE_UNAVAILABLE,
                JSONObject().put("error", error.message ?: "No se pudo iniciar la prueba en KnightCorp OS."))
        }
    }

    private fun serveAppList(): Response {
        try {
            val pm = context.packageManager
            val intent = android.content.Intent(android.content.Intent.ACTION_MAIN).apply {
                addCategory(android.content.Intent.CATEGORY_LAUNCHER)
            }
            val resolveInfos = pm.queryIntentActivities(intent, android.content.pm.PackageManager.MATCH_ALL)
            
            val jsonArray = org.json.JSONArray()
            resolveInfos.forEach { ri ->
                if (ri.activityInfo.packageName != context.packageName) {
                    val obj = JSONObject().apply {
                        val pkgName = ri.activityInfo.packageName
                        val className = ri.activityInfo.name
                        val componentName = android.content.ComponentName(pkgName, className)
                            .flattenToShortString()
                        val label = ri.loadLabel(pm).toString()
                        put("packageName", pkgName)
                        put("className", className)
                        put("componentName", componentName)
                        put("label", label)
                        put("category", AppCategoryClassifier.classify(pkgName, label))
                        
                        // Check if it's a DRM-restricted OTT app
                        val ottTarget = OttCatalog.resolve(pkgName)
                        put("isWeb", ottTarget != null)
                        put("webUrl", ottTarget?.webUrl ?: JSONObject.NULL)
                        put("launchMode", if (ottTarget != null) "EXTERNAL_BROWSER_URL" else "STANDARD_APP")
                    }
                    jsonArray.put(obj)
                }
            }
            
            val responseObj = JSONObject().apply {
                put("isPremium", true)
                put("fitMode", "contain")
                put("autoFit", true)
                put("layoutMode", "single")
                put("apps", jsonArray)
            }
            
            return newFixedLengthResponse(Response.Status.OK, "application/json", responseObj.toString())
        } catch (e: Exception) {
            Log.e(TAG, "Failed to serve app list", e)
            return newFixedLengthResponse(Response.Status.INTERNAL_ERROR, "text/plain", e.message)
        }
    }
    
    private fun serveAppIcon(packageName: String): Response {
        try {
            val pm = context.packageManager
            val icon = pm.getApplicationIcon(packageName)
            val bmp = android.graphics.Bitmap.createBitmap(
                icon.intrinsicWidth.coerceAtLeast(1), 
                icon.intrinsicHeight.coerceAtLeast(1), 
                android.graphics.Bitmap.Config.ARGB_8888
            )
            val canvas = android.graphics.Canvas(bmp)
            icon.setBounds(0, 0, canvas.width, canvas.height)
            icon.draw(canvas)
            
            val stream = java.io.ByteArrayOutputStream()
            bmp.compress(android.graphics.Bitmap.CompressFormat.PNG, 100, stream)
            val bytes = stream.toByteArray()
            
            return newFixedLengthResponse(Response.Status.OK, "image/png", java.io.ByteArrayInputStream(bytes), bytes.size.toLong())
        } catch (e: Exception) {
            return newFixedLengthResponse(Response.Status.NOT_FOUND, "text/plain", "Icon not found")
        }
    }

    // After an app update the car kept the previous viewer scripts (no light mode): always revalidate.
    private fun Response.noCache() = addHeader("Cache-Control", "no-cache")

    private fun serveAsset(uri: String): Response {
        return try {
            var path = uri.trimStart('/')
            if (path.isEmpty()) path = "index.html"
            val stream = context.assets.open("web/$path")
            val mimeType = when {
                path.endsWith(".html") -> "text/html"
                path.endsWith(".js") -> "application/javascript"
                path.endsWith(".css") -> "text/css"
                path.endsWith(".ico") -> "image/x-icon"
                path.endsWith(".png") -> "image/png"
                path.endsWith(".svg") -> "image/svg+xml"
                path.endsWith(".webp") -> "image/webp"
                path.endsWith(".jpg") || path.endsWith(".jpeg") -> "image/jpeg"
                else -> "application/octet-stream"
            }
            if (path == "index.html") {
                val html = stream.bufferedReader(Charsets.UTF_8).use { it.readText() }
                    .replace("__PREX_VERSION__", BuildConfig.VERSION_NAME)
                    .let { if (voiceboxOnly) it.replace(VOICEBOX_MARKER, VOICEBOX_ONLY_SNIPPET + VOICEBOX_MARKER) else it }
                return newFixedLengthResponse(Response.Status.OK, mimeType, html).apply { noCache() }
            }
            newChunkedResponse(Response.Status.OK, mimeType, stream).apply { noCache() }
        } catch (e: Exception) {
            newFixedLengthResponse(Response.Status.NOT_FOUND, "text/plain", "Not Found")
        }
    }
}
