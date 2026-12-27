package com.castla.mirror.server

import org.json.JSONArray
import org.json.JSONObject

/**
 * Outgoing light-cast messages, merged while the Tesla link is busy.
 *
 * The voicebox repaints ~60 LEDs every frame, so the phone emits a delta every 66 ms. Sent one by one
 * through an unbounded queue, a slow mobile link fell further and further behind: the Tesla showed
 * what happened seconds ago. Deltas only carry the latest class/style/html of each element, so
 * pending ones can be merged into one without losing anything: the lag stays at one send. A snapshot
 * replaces everything pending. Other control messages keep their order.
 * */
class MirrorQueue {
    private val gaugeIds = listOf("kp-spd", "kp-rpm", "kp-set", "kp-arc")
    private var snapshot: String? = null
    private val attrs = LinkedHashMap<String, JSONArray>()
    private val html = LinkedHashMap<String, String>()
    private var leds: String? = null
    private val gauges = LinkedHashMap<String, String>()
    private val others = ArrayDeque<String>()
    private var draining = false

    /** Adds [text]; true when the caller must start draining (nobody is sending right now). */
    @Synchronized
    fun offer(text: String): Boolean {
        val msg = try { JSONObject(text) } catch (_: Exception) { null }
        when {
            msg?.optString("type") == "vbMirror" && msg.optString("t") == "s" -> {
                snapshot = text
                attrs.clear()
                html.clear()
                leds = null
                gauges.clear()
            }
            msg?.optString("type") == "vbMirror" && msg.optString("t") == "d" && isWellFormed(msg) -> {
                msg.optJSONArray("h")?.let { list ->
                    for (i in 0 until list.length()) list.optJSONArray(i)?.let { html[it.getString(0)] = it.getString(1) }
                }
                (msg.opt("l") as? String)?.let { leds = it }
                msg.optJSONObject("g")?.let { fields ->
                    for (id in gaugeIds) (fields.opt(id) as? String)?.let { gauges[id] = it }
                }
                msg.optJSONArray("a")?.let { list ->
                    for (i in 0 until list.length()) list.optJSONArray(i)?.let { attrs[it.getString(0)] = it }
                }
            }
            else -> others.addLast(text)
        }
        if (draining) return false
        draining = true
        return true
    }

    /** Anything unexpected is sent as it came instead of being merged. */
    private fun isWellFormed(msg: JSONObject): Boolean = try {
        msg.optJSONArray("h")?.let { l -> for (i in 0 until l.length()) l.getJSONArray(i).let { it.getString(0); it.getString(1) } }
        msg.optJSONArray("a")?.let { l -> for (i in 0 until l.length()) l.getJSONArray(i).getString(0) }
        true
    } catch (_: Exception) { false }

    /** The next message to send, or null when everything is sent (draining stops). */
    @Synchronized
    fun next(): String? {
        others.removeFirstOrNull()?.let { return it }
        snapshot?.let { snapshot = null; return it }
        if (attrs.isNotEmpty() || html.isNotEmpty() || leds != null || gauges.isNotEmpty()) {
            val h = JSONArray()
            html.forEach { (id, value) -> h.put(JSONArray().put(id).put(value)) }
            val merged = JSONObject().put("type", "vbMirror").put("t", "d")
                .put("a", JSONArray(attrs.values.toList())).put("h", h)
            leds?.let { merged.put("l", it) }
            if (gauges.isNotEmpty()) {
                val fields = JSONObject()
                gauges.forEach { (id, value) -> fields.put(id, value) }
                merged.put("g", fields)
            }
            leds = null
            gauges.clear()
            attrs.clear()
            html.clear()
            return merged.toString()
        }
        draining = false
        return null
    }
}
