package com.castla.mirror.prex

import org.json.JSONObject

/**
 * Settings export/import. Secrets never leave the phone: no device token, no tunnel
 * token, no access phrase. Importing only touches the fields present and valid.
 */
object ConfigTransfer {
    const val FORMAT = "knightcorp-os-config"
    const val VERSION = 1

    data class Snapshot(
        val serverOrigin: String,
        val teslaUrl: String,
        val mirrorPort: Int,
        val castMaxSide: Int,
        val castFps: Int,
        val castQuality: Int,
        val tunnelEnabled: Boolean,
        val tunnelProtocol: String,
    )

    fun toJson(s: Snapshot): String = JSONObject()
        .put("format", FORMAT).put("version", VERSION)
        .put("serverOrigin", s.serverOrigin).put("teslaUrl", s.teslaUrl)
        .put("mirrorPort", s.mirrorPort)
        .put("castMaxSide", s.castMaxSide).put("castFps", s.castFps).put("castQuality", s.castQuality)
        .put("tunnelEnabled", s.tunnelEnabled).put("tunnelProtocol", s.tunnelProtocol)
        .toString(2)

    /** Returns null when the text is not a KnightCorp OS export. */
    fun fromJson(text: String, current: Snapshot): Snapshot? {
        val j = try { JSONObject(text) } catch (_: Exception) { return null }
        if (j.optString("format") != FORMAT) return null
        fun int(key: String, range: IntRange, fallback: Int) =
            if (j.has(key)) j.optInt(key, fallback).takeIf { it in range } ?: fallback else fallback
        return Snapshot(
            serverOrigin = j.optString("serverOrigin").let { PrexUrl.normalize(it) } ?: current.serverOrigin,
            teslaUrl = j.optString("teslaUrl", current.teslaUrl).trim().take(300),
            mirrorPort = int("mirrorPort", 1024..65535, current.mirrorPort),
            castMaxSide = int("castMaxSide", 640..1920, current.castMaxSide),
            castFps = int("castFps", 2..30, current.castFps),
            castQuality = int("castQuality", 30..95, current.castQuality),
            tunnelEnabled = if (j.has("tunnelEnabled")) j.optBoolean("tunnelEnabled") else current.tunnelEnabled,
            tunnelProtocol = j.optString("tunnelProtocol").takeIf { it in TunnelCommand.PROTOCOLS } ?: current.tunnelProtocol,
        )
    }
}
