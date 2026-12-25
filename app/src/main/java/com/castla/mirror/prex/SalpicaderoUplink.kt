package com.castla.mirror.prex

import android.util.Log
import java.net.HttpURLConnection
import java.net.URL

/**
 * Posts the OBDLink's frames to PREX (POST /api/salpicadero/fuente/smt), which decodes and merges them for the
 * dashboard panels. Made for bad coverage, as tools/enviar_salpicadero.py: four times a second what changed and
 * every 2 s everything, one request at a time with a 2 s limit, and a failed batch is dropped, never resent late
 * (the next full send carries the newest of everything).
 * */
class SalpicaderoUplink(
    private val origin: String,
    private val token: String,
    private val frames: LatestFrames,
    /** [PATH] for the OBDLink's powertrain frames, [CAN_PATH] for the panda's chassis frames. */
    private val path: String = PATH,
    private val post: (url: String, token: String, body: String) -> Int = ::httpPost,
    private val warn: (String) -> Unit = { Log.w(TAG, it) },
) {
    @Volatile private var running = false
    private var thread: Thread? = null
    @Volatile var sent = 0; private set
    @Volatile var errors = 0; private set
    /** What the OBDLink reader is doing («leyendo …», or why it is not); posted to PREX as source «obd». */
    @Volatile var state: String? = null
    private var stateSent: String? = null
    private var stateSentAt = 0L

    fun start() {
        if (running) return
        running = true
        thread = Thread({ loop() }, "salpicadero").apply { isDaemon = true; start() }
    }

    fun stop() {
        running = false
        thread?.interrupt()
        thread = null
    }

    /** One round: returns true if something was posted successfully. */
    fun once(nowMs: Long = System.currentTimeMillis()): Boolean {
        val (batch, full) = frames.take(nowMs)
        if (batch.isEmpty()) return false
        val ok = try {
            post(origin.trimEnd('/') + path, token, frames.body(batch, nowMs)) in 200..299
        } catch (e: Exception) {
            if (errors % 20 == 0) warn("Salpicadero: ${e.message}")
            false
        }
        frames.sent(full, ok, nowMs)
        if (ok) sent++ else errors++
        return ok
    }

    /** The reader's state to PREX when it changes and every 5 s (PREX forgets values of a source after 10 s). */
    fun stateOnce(nowMs: Long = System.currentTimeMillis()): Boolean {
        val s = state ?: return false
        if (s == stateSent && nowMs - stateSentAt < STATE_EVERY_MS) return false
        val ok = try {
            post(origin.trimEnd('/') + STATE_PATH, token, stateBody(s)) in 200..299
        } catch (e: Exception) { false }
        if (ok) { stateSent = s; stateSentAt = nowMs }
        return ok
    }

    private fun loop() {
        while (running) {
            val t0 = System.currentTimeMillis()
            once(t0)
            stateOnce(t0)
            val rest = PERIOD_MS - (System.currentTimeMillis() - t0)
            if (rest > 0) try { Thread.sleep(rest) } catch (_: InterruptedException) { return }
        }
    }

    companion object {
        private const val TAG = "SalpicaderoUplink"
        const val PATH = "/api/salpicadero/fuente/smt"
        const val CAN_PATH = "/api/salpicadero/fuente/can"
        const val STATE_PATH = "/api/salpicadero/fuente/obd"
        const val STATE_EVERY_MS = 5000L

        /** {"campos":{"obdEstado":"…"}}, the text cut to what PREX keeps (64) and escaped for JSON. */
        fun stateBody(state: String): String {
            val t = state.take(60)
            val esc = buildString {
                for (c in t) when {
                    c == '"' -> append("\\\"")
                    c == '\\' -> append("\\\\")
                    c < ' ' -> append(' ')
                    else -> append(c)
                }
            }
            return "{\"campos\":{\"obdEstado\":\"$esc\"}}"
        }
        const val PERIOD_MS = 250L
        const val LIMIT_MS = 2000

        fun httpPost(url: String, token: String, body: String): Int = httpPost(url, token, body, LIMIT_MS)

        /** La mirada (foto ~100 KB) necesita más que los 2 s del CAN. */
        fun httpPostLargo(url: String, token: String, body: String): Int = httpPost(url, token, body, 15_000)

        fun httpPost(url: String, token: String, body: String, limitMs: Int): Int {
            val c = URL(url).openConnection() as HttpURLConnection
            try {
                c.requestMethod = "POST"
                c.connectTimeout = limitMs
                c.readTimeout = limitMs
                c.doOutput = true
                c.setRequestProperty("Content-Type", "application/json")
                c.setRequestProperty("Authorization", "Bearer $token")
                c.outputStream.use { it.write(body.toByteArray(Charsets.UTF_8)) }
                return c.responseCode.also { c.inputStream.use { s -> s.readBytes() } }
            } finally {
                c.disconnect()
            }
        }
    }
}
