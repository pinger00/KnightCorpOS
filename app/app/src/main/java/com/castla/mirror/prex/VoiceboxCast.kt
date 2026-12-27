package com.castla.mirror.prex

import android.content.Context
import android.graphics.PixelFormat
import android.graphics.Color
import android.hardware.display.DisplayManager
import android.hardware.display.VirtualDisplay
import android.net.Uri
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.util.Log
import android.view.Display
import android.view.InputDevice
import android.view.KeyEvent
import android.view.MotionEvent
import android.view.ViewGroup.LayoutParams.MATCH_PARENT
import android.view.WindowManager
import android.webkit.JavascriptInterface
import android.webkit.WebView
import android.widget.FrameLayout
import com.castla.mirror.capture.JpegEncoder
import com.castla.mirror.server.TouchEvent
import org.json.JSONObject

/**
 * Renders the voicebox on a private virtual display owned by this app and encodes it
 * as MJPEG for the Tesla. Only this app's own window can appear on that display, so
 * the car never sees the rest of the phone, and no screen-capture permission is needed.
 *
 * All methods must be called on the main thread.
 */
class VoiceboxCast(
    private val context: Context,
    private val origin: String,
    private val token: String,
    private val maxSide: Int,
    private val fps: Int,
    private val quality: Int,
    private val theme: String,
    private val onFrame: (ByteArray) -> Unit,
    private val listener: VoiceboxWeb.Host,
    /** «Ligero»: the Tesla draws the page itself from [onMirror] messages; video is the fallback. */
    private val light: Boolean = false,
    private val onMirror: (String) -> Unit = {},
    /** True while the Tesla is on the phone's local address: no mobile data to save, faster LEDs. */
    private val fastMirror: () -> Boolean = { false },
    /** Dashboard panels around the voicebox in the Tesla (setting «Paneles del salpicadero»). */
    private val panels: Boolean = false,
) {
    /** Frames stop only once the Tesla confirms it is drawing the page; any doubt means video. */
    private var mirrorConfirmed = false
    private val displayManager = context.getSystemService(DisplayManager::class.java)
    private var size = CastGeometry.fit(1280, 720, maxSide)
    private var encoder: JpegEncoder? = null
    private var display: VirtualDisplay? = null
    private var presentation: VoiceboxWindow? = null
    private val main = Handler(Looper.getMainLooper())
    /** The OBD's values straight into this WebView, without the server. */
    private val localData = LocalCarPush({ presentation?.webView }, { PrexSettings(context).fuelSound })
    @Volatile private var lastSentAt = 0L
    private var touchDownTime = 0L
    private var activePointer: Int? = null

    /** Load the remote page once per cast. The browser fits this display to its current viewport. */
    fun start() {
        // Nothing to render until a viewer connects; see resize() and resendLastFrame().
    }

    fun resize(viewportWidth: Int, viewportHeight: Int) {
        if (display != null) return
        main.removeCallbacks(createWithDefault)
        create(CastGeometry.fit(viewportWidth, viewportHeight, maxSide))
    }

    private val createWithDefault = Runnable { if (display == null) create(size) }

    private fun create(target: CastSize) {
        size = target
        val encoder = newEncoder(size)
        display = displayManager.createVirtualDisplay(
            "PREX-Tesla", size.width, size.height, size.dpi, encoder.createInputSurface(),
            DisplayManager.VIRTUAL_DISPLAY_FLAG_PRESENTATION
        )
        encoder.start { frame, _ -> send(frame) }
        this.encoder = encoder
        showPresentation()
        main.postDelayed(heartbeat, HEARTBEAT_MS)
        main.postDelayed(busyCheck, BUSY_CHECK_MS)
        localData.start()
        boostFps()
        Log.i(TAG, "Voicebox cast started at ${size.width}x${size.height}@${size.dpi}")
    }

    /** New viewers get the current picture immediately, even if nothing is moving. */
    fun resendLastFrame() {
        if (display == null) {
            // A viewer connected: give it a moment to report its viewport, then use the default.
            main.removeCallbacks(createWithDefault)
            main.postDelayed(createWithDefault, FIRST_VIEWPORT_WAIT_MS)
            return
        }
        encoder?.lastFrame?.let(::send)
    }

    /**
     * The voicebox LEDs animate constantly, so the encoder would run at full rate all the
     * time. Run at the configured rate for a while after each touch, and at IDLE_FPS
     * otherwise: enough for the LEDs, a fraction of the CPU and mobile data.
     */
    private fun boostFps() {
        encoder?.setFps(fps)
        main.removeCallbacks(idleFps)
        main.postDelayed(idleFps, IDLE_AFTER_MS)
    }

    private val idleFps = Runnable { encoder?.setFps(minOf(fps, IDLE_FPS)) }

    /** Full rate also while PREX speaks or music plays, not only after a touch (it looked frozen at 5 fps). */
    private val busyCheck = object : Runnable {
        override fun run() {
            if (display == null) return
            presentation?.webView?.evaluateJavascript("!!(window.PrexVoicebox && window.PrexVoicebox.busy())") {
                if (it == "true") boostFps()
            }
            main.postDelayed(this, BUSY_CHECK_MS)
        }
    }

    /** From the Tesla page: true = drawing, false = failed, null = new viewer or resync wanted. */
    fun mirrorStatus(ok: Boolean?) {
        if (!light) return
        if (ok == null) {
            mirrorConfirmed = false
            presentation?.webView?.evaluateJavascript("window.PrexMirror && window.PrexMirror.snapshot();", null)
            encoder?.lastFrame?.let(::send)
        } else {
            mirrorConfirmed = ok
            Log.i(TAG, if (ok) "Light cast confirmed by the Tesla" else "Light cast failed; back to video")
        }
    }

    private fun send(frame: ByteArray) {
        if (light && mirrorConfirmed) return
        lastSentAt = SystemClock.uptimeMillis()
        onFrame(frame)
    }

    /** A still voicebox yields no frames; keep the viewer (and the tunnel) sure we are alive. */
    private val heartbeat = object : Runnable {
        override fun run() {
            if (display == null) return
            if (SystemClock.uptimeMillis() - lastSentAt >= HEARTBEAT_MS) resendLastFrame()
            main.postDelayed(this, HEARTBEAT_MS)
        }
    }

    fun touch(event: TouchEvent) {
        val target = presentation ?: return
        val action = when (event.action) {
            "down" -> MotionEvent.ACTION_DOWN
            "move" -> MotionEvent.ACTION_MOVE
            "up" -> MotionEvent.ACTION_UP
            "cancel" -> MotionEvent.ACTION_CANCEL
            else -> return
        }
        // One finger drives the voicebox. The web client numbers every new touch (0, 1, 2…),
        // so follow whichever pointer went down first instead of a fixed id.
        if (action == MotionEvent.ACTION_DOWN) {
            boostFps()
            if (activePointer != null) return
            activePointer = event.pointerId
            touchDownTime = SystemClock.uptimeMillis()
        } else if (event.pointerId != activePointer) {
            return
        }
        val (x, y) = CastGeometry.toPixels(event.x, event.y, size)
        val motion = MotionEvent.obtain(touchDownTime, SystemClock.uptimeMillis(), action, x, y, 0)
        motion.source = InputDevice.SOURCE_TOUCHSCREEN
        target.dispatchTouchEvent(motion)
        motion.recycle()
        if (action == MotionEvent.ACTION_UP || action == MotionEvent.ACTION_CANCEL) activePointer = null
    }

    /** Text typed on the Tesla keyboard goes into the focused field of the voicebox. */
    fun typeText(text: String) {
        val js = "document.execCommand('insertText', false, ${JSONObject.quote(text)});"
        presentation?.webView?.evaluateJavascript(js, null)
    }

    fun keyEvent(keyCode: Int) {
        val webView = presentation?.webView ?: return
        val now = SystemClock.uptimeMillis()
        webView.dispatchKeyEvent(KeyEvent(now, now, KeyEvent.ACTION_DOWN, keyCode, 0))
        webView.dispatchKeyEvent(KeyEvent(now, now, KeyEvent.ACTION_UP, keyCode, 0))
    }

    fun reload() {
        presentation?.webView?.let { VoiceboxWeb.open(it, origin, token, theme, panels) }
    }

    fun stop() {
        main.removeCallbacks(heartbeat)
        main.removeCallbacks(createWithDefault)
        main.removeCallbacks(idleFps)
        main.removeCallbacks(busyCheck)
        localData.stop()
        presentation?.let { old -> presentation = null; old.dismiss() }
        display?.release()
        display = null
        encoder?.release()
        encoder = null
        Log.i(TAG, "Voicebox cast stopped")
    }

    private fun newEncoder(size: CastSize) = JpegEncoder(size.width, size.height, fps, quality)

    private fun showPresentation() {
        val target = display?.display ?: return
        presentation = VoiceboxWindow(target)
    }

    /**
     * The voicebox as a private-presentation window on our own display. Not a
     * [android.app.Presentation]: on Android 10 that class cancels itself on display
     * changes (seen on the P30 Pro), which left the car on a black screen.
     */
    private inner class VoiceboxWindow(display: Display) {
        private val displayContext = context.createDisplayContext(display)
        private val windowManager = displayContext.getSystemService(WindowManager::class.java)
        val webView = WebView(displayContext).apply { setBackgroundColor(Color.BLACK) }
        private val cameraYield = CameraYield(context, webView)
        private val callYield = CallYield(context, webView)
        private val root = FrameLayout(displayContext).apply {
            setBackgroundColor(Color.BLACK)
            addView(webView, FrameLayout.LayoutParams(MATCH_PARENT, MATCH_PARENT))
        }

        init {
            VoiceboxWeb.configure(webView, origin, object : VoiceboxWeb.Host by listener {
                // Links cannot open on the car; «llama al 112» opens the phone's dialler instead.
                override fun onExternalLink(uri: Uri) { EmergencyDial.open(context, uri) }
                override fun onVoiceboxLoaded() {
                    localData.pageLoaded()
                    listener.onVoiceboxLoaded()
                    // The mirror script comes from PREX itself and runs only in this window.
                    if (light) webView.evaluateJavascript(MIRROR_LOADER, null)
                }
            })
            if (light) webView.addJavascriptInterface(object {
                @JavascriptInterface fun send(message: String) {
                    if (message.length <= MAX_MIRROR_MESSAGE) main.post { onMirror(message) }
                }
                @JavascriptInterface fun fast(): Boolean = fastMirror()
            }, "PrexMirrorBridge")
            // Medidas exactas: si se cambia el idioma de la app en los ajustes de Android (13+), MATCH_PARENT toma las
            // del teléfono y al Tesla solo le llega una esquina del voicebox (visto en Android 14).
            val params = WindowManager.LayoutParams(
                size.width, size.height,
                WindowManager.LayoutParams.TYPE_PRIVATE_PRESENTATION,
                WindowManager.LayoutParams.FLAG_HARDWARE_ACCELERATED or WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON,
                PixelFormat.OPAQUE,
            ).apply { title = "KnightCorp Móvil voicebox" }
            windowManager.addView(root, params)
            VoiceboxWeb.open(webView, origin, token, theme, panels)
            cameraYield.start()
            callYield.start()
        }

        fun dispatchTouchEvent(event: MotionEvent) = root.dispatchTouchEvent(event)

        fun dismiss() {
            cameraYield.stop()
            callYield.stop()
            try { windowManager.removeViewImmediate(root) } catch (e: IllegalArgumentException) {
                Log.w(TAG, "Voicebox window already removed", e)
            }
            webView.destroy()
        }
    }

    private companion object {
        const val TAG = "VoiceboxCast"
        const val HEARTBEAT_MS = 10_000L
        const val FIRST_VIEWPORT_WAIT_MS = 1_500L
        const val IDLE_FPS = 5
        const val IDLE_AFTER_MS = 15_000L
        const val BUSY_CHECK_MS = 1_000L
        const val MAX_MIRROR_MESSAGE = 3_000_000
        const val MIRROR_LOADER = "if(!window.PrexMirror){var s=document.createElement('script');" +
            "s.src='/static/prex-mirror.js?v=3&compact=1';document.head.appendChild(s);}"
    }
}
