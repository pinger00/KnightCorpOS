package com.castla.mirror.server

import android.os.SystemClock
import org.json.JSONObject
import java.security.SecureRandom
import java.util.Locale

/** Short-lived signaling. The test counter travels over the browser data channel. */
internal class WifiProbe {
    private data class Session(
        val owner: String,
        val offer: String,
        val expiresAt: Long,
        var answer: String? = null,
    )

    private val sessions = mutableMapOf<String, Session>()
    private val random = SecureRandom()

    @Synchronized
    fun create(owner: String, sdp: String): String? {
        val now = SystemClock.elapsedRealtime()
        sessions.entries.removeIf { it.value.expiresAt <= now }
        if (sessions.size >= 4) return null
        var code: String
        do {
            code = String.format(Locale.ROOT, "%08x", random.nextInt())
        } while (code in sessions)
        sessions[code] = Session(owner, sdp, now + 120_000)
        return code
    }

    @Synchronized
    fun read(token: String, code: String): JSONObject? {
        val session = find(code) ?: return null
        return if (token == session.owner) JSONObject().put("answer", session.answer)
        else JSONObject().put("offer", session.offer)
    }

    @Synchronized
    fun answer(token: String, code: String, sdp: String): Boolean {
        val session = find(code) ?: return false
        if (token == session.owner || session.answer != null) return false
        session.answer = sdp
        return true
    }

    private fun find(code: String): Session? {
        return sessions[code]?.takeIf { it.expiresAt > SystemClock.elapsedRealtime() }
    }
}
