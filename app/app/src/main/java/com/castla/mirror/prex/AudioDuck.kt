package com.castla.mirror.prex

import android.content.Context
import android.media.AudioAttributes
import android.media.AudioFocusRequest
import android.media.AudioManager
import android.os.Handler
import android.os.Looper

/**While PREX says a road warning, other apps' music (Spotify) is lowered by Android and comes back after.
 * Transient focus with ducking, like a navigation app's voice. Released by the page when it finishes, or
 * after [MAX_MS] if it never does. */
class AudioDuck(context: Context) {
    private val audio = context.applicationContext.getSystemService(AudioManager::class.java)
    private val main = Handler(Looper.getMainLooper())
    private val request = AudioFocusRequest.Builder(AudioManager.AUDIOFOCUS_GAIN_TRANSIENT_MAY_DUCK)
        .setAudioAttributes(
            AudioAttributes.Builder()
                .setUsage(AudioAttributes.USAGE_ASSISTANCE_NAVIGATION_GUIDANCE)
                .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH)
                .build()
        )
        .setOnAudioFocusChangeListener { }
        .build()
    private var held = false
    private val giveBack = Runnable { set(false) }

    @Synchronized
    fun set(on: Boolean) {
        main.removeCallbacks(giveBack)
        if (on) {
            if (!held) held = audio?.requestAudioFocus(request) == AudioManager.AUDIOFOCUS_REQUEST_GRANTED
            main.postDelayed(giveBack, MAX_MS)
        } else if (held) {
            audio?.abandonAudioFocusRequest(request)
            held = false
        }
    }

    companion object {
        const val MAX_MS = 30_000L
    }
}
