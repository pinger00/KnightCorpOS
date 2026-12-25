package com.castla.mirror.server

import android.content.SharedPreferences
import org.json.JSONObject
import java.security.MessageDigest
import java.util.Base64
import java.util.concurrent.ConcurrentHashMap

/**
 * Tesla page sessions that survive a restart of the mirror server.
 *
 * Before, sessions lived only in memory: whenever the cast service was recreated (coverage
 * loss, Android reclaiming it) the Tesla asked for the phrase again. Only a SHA-256 of each
 * token is stored, so the preferences never hold a usable cookie. A session lasts while it
 * keeps being used ([IDLE_MS]) up to [MAX_MS], and dies when the phrase changes.
 */
class WebSessionStore(private val prefs: () -> SharedPreferences?) {
    companion object {
        const val IDLE_MS = 12L * 60 * 60 * 1000
        const val MAX_MS = 7L * 24 * 60 * 60 * 1000
        const val TOUCH_MS = 60L * 1000
        const val MAX_SESSIONS = 16
        const val COOKIE_MAX_AGE_S = MAX_MS / 1000
        private const val KEY = "sessions"

        fun hash(token: String): String = Base64.getUrlEncoder().withoutPadding()
            .encodeToString(MessageDigest.getInstance("SHA-256").digest(token.toByteArray()))
    }

    private data class Record(val createdAt: Long, val seenAt: Long, val phraseCiphertext: String)

    private val records = ConcurrentHashMap<String, Record>()
    @Volatile private var loaded = false

    private fun alive(r: Record, now: Long, phrase: String) =
        r.phraseCiphertext == phrase && now - r.createdAt <= MAX_MS && now - r.seenAt <= IDLE_MS

    @Synchronized
    private fun load() {
        if (loaded) return
        loaded = true
        val raw = try { prefs()?.getString(KEY, null) } catch (_: Exception) { null } ?: return
        try {
            val json = JSONObject(raw)
            for (key in json.keys()) {
                val o = json.getJSONObject(key)
                records[key] = Record(o.getLong("c"), o.getLong("s"), o.getString("p"))
            }
        } catch (_: Exception) {
            records.clear()
        }
    }

    @Synchronized
    private fun save() {
        val json = JSONObject()
        records.forEach { (k, r) -> json.put(k, JSONObject().put("c", r.createdAt).put("s", r.seenAt).put("p", r.phraseCiphertext)) }
        try { prefs()?.edit()?.putString(KEY, json.toString())?.apply() } catch (_: Exception) {}
    }

    fun isValid(token: String, phrase: String, now: Long): Boolean {
        load()
        val key = hash(token)
        val record = records[key] ?: return false
        if (!alive(record, now, phrase)) {
            records.remove(key)
            save()
            return false
        }
        if (now - record.seenAt > TOUCH_MS) {
            records[key] = record.copy(seenAt = now)
            save()
        }
        return true
    }

    /** False when [MAX_SESSIONS] live sessions already exist. */
    fun add(token: String, phrase: String, now: Long): Boolean {
        load()
        records.entries.removeIf { !alive(it.value, now, phrase) }
        if (records.size >= MAX_SESSIONS) {
            save()
            return false
        }
        records[hash(token)] = Record(now, now, phrase)
        save()
        return true
    }

    fun remove(token: String) {
        load()
        if (records.remove(hash(token)) != null) save()
    }
}
