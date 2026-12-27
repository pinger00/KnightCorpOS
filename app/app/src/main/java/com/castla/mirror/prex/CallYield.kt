package com.castla.mirror.prex

import android.content.Context
import android.media.AudioManager
import android.os.Handler
import android.os.Looper
import android.webkit.WebView

/**
 * During a phone call (or while it rings) the voicebox stops listening and talking, and
 * comes back when the call ends. Reads the audio mode, so it needs no phone permission; polled
 * because the mode-change listener only exists from Android 12 and the P30 runs Android 10.
 */
class CallYield(context: Context, private val webView: WebView) {
    private val audio = context.getSystemService(AudioManager::class.java)
    private val handler = Handler(Looper.getMainLooper())
    private var inCall = false

    private val poll = object : Runnable {
        override fun run() {
            val now = audio.mode in CALL_MODES
            if (now != inCall) {
                inCall = now
                webView.evaluateJavascript("window.PrexMic && window.PrexMic.yieldTo($now, 'call');", null)
            }
            handler.postDelayed(this, 1000)
        }
    }

    fun start() = handler.post(poll)

    fun stop() {
        handler.removeCallbacks(poll)
        if (inCall) webView.evaluateJavascript("window.PrexMic && window.PrexMic.yieldTo(false, 'call');", null)
        inCall = false
    }

    companion object {
        // Not MODE_IN_COMMUNICATION (VoIP): the WebView's own microphone capture may set it, and the
        // voicebox would then yield to itself.
        val CALL_MODES = setOf(AudioManager.MODE_RINGTONE, AudioManager.MODE_IN_CALL)
    }
}
