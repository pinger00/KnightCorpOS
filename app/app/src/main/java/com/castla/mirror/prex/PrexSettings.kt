package com.castla.mirror.prex

import android.content.Context
import android.content.SharedPreferences
import com.castla.mirror.R
import com.castla.mirror.server.MirrorServer

/**
 * PREX configuration. Secrets (device token) are Keystore-encrypted; the
 * Tesla access phrase stays where MirrorServer reads it (`castla_settings`).
 */
class PrexSettings(context: Context) {
    private val tailnetDefault: String = context.getString(R.string.prex_tailnet_origin)   // res/values/casa.xml
    private val prefs: SharedPreferences = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
    private val mirrorPrefs = context.getSharedPreferences(MIRROR_PREFS, Context.MODE_PRIVATE)
    private val secrets = SecretStore(TOKEN_KEY_ALIAS)
    private val tunnelSecrets = SecretStore(TUNNEL_KEY_ALIAS)

    var serverOrigin: String
        get() = prefs.getString(KEY_ORIGIN, "").orEmpty()
        set(value) = prefs.edit().putString(KEY_ORIGIN, value).apply()

    /** 1.0.7: second route to the same server inside the tailnet (tailscale serve), tried when the tunnel fails. */
    var tailnetOrigin: String
        get() = prefs.getString("tailnet_origin", tailnetDefault).orEmpty()
        set(value) = prefs.edit().putString("tailnet_origin", value).apply()

    val deviceId: String get() = prefs.getString(KEY_DEVICE_ID, "").orEmpty()

    val deviceToken: String? get() = secrets.decrypt(prefs.getString(KEY_TOKEN, null))

    val isPaired: Boolean get() = serverOrigin.isNotEmpty() && deviceToken != null

    fun savePairing(origin: String, deviceId: String, token: String) {
        prefs.edit()
            .putString(KEY_ORIGIN, origin)
            .putString(KEY_DEVICE_ID, deviceId)
            .putString(KEY_TOKEN, secrets.encrypt(token))
            .apply()
    }

    fun forgetPairing() {
        prefs.edit().remove(KEY_DEVICE_ID).remove(KEY_TOKEN).apply()
    }

    var mirrorPort: Int
        get() = prefs.getInt(KEY_MIRROR_PORT, 9191)   // El 9190 es el de KnightCorp OS
        set(value) = prefs.edit().putInt(KEY_MIRROR_PORT, value.coerceIn(1024, 65535)).apply()

    /** Longest side of the image sent to the Tesla. */
    var castMaxSide: Int
        get() = prefs.getInt(KEY_CAST_MAX_SIDE, 1024)
        set(value) = prefs.edit().putInt(KEY_CAST_MAX_SIDE, value.coerceIn(640, 1920)).apply()

    var castFps: Int
        get() = prefs.getInt(KEY_CAST_FPS, 10)
        set(value) = prefs.edit().putInt(KEY_CAST_FPS, value.coerceIn(2, 30)).apply()

    /** «video» (the picture, as always) or «ligero» (the Tesla draws the voicebox; far less data). */
    var castMode: String
        get() = "video"   // El ligero pide los ficheros al servidor, y este solo se ve desde el propio móvil
        set(value) = prefs.edit().putString(KEY_CAST_MODE, if (value == "ligero") "ligero" else "video").apply()

    var castQuality: Int
        get() = prefs.getInt(KEY_CAST_QUALITY, 65)
        set(value) = prefs.edit().putInt(KEY_CAST_QUALITY, value.coerceIn(30, 95)).apply()

    /** Public HTTPS URL the Tesla opens (tunnel to this phone). Shown, never required. */
    var teslaUrl: String
        get() = mirrorPrefs.getString(KEY_REMOTE_URL, "").orEmpty()
        set(value) = mirrorPrefs.edit().putString(KEY_REMOTE_URL, value.trim()).apply()

    /** Cloudflare tunnel token for the Tesla hostname; Keystore-encrypted, never exported. */
    val tunnelToken: String? get() = tunnelSecrets.decrypt(prefs.getString(KEY_TUNNEL_TOKEN, null))

    val hasTunnelToken: Boolean get() = prefs.getString(KEY_TUNNEL_TOKEN, null) != null

    fun saveTunnelToken(token: String) {
        prefs.edit().putString(KEY_TUNNEL_TOKEN, tunnelSecrets.encrypt(token.trim())).apply()
    }

    fun clearTunnelToken() {
        prefs.edit().remove(KEY_TUNNEL_TOKEN).apply()
    }

    var tunnelEnabled: Boolean
        get() = prefs.getBoolean(KEY_TUNNEL_ENABLED, true)
        set(value) = prefs.edit().putBoolean(KEY_TUNNEL_ENABLED, value).apply()

    var tunnelProtocol: String
        get() = prefs.getString(KEY_TUNNEL_PROTOCOL, "auto").orEmpty()
        set(value) = prefs.edit().putString(KEY_TUNNEL_PROTOCOL, value.takeIf { it in TunnelCommand.PROTOCOLS } ?: "auto").apply()

    fun snapshot() = ConfigTransfer.Snapshot(serverOrigin, teslaUrl, mirrorPort, castMaxSide, castFps,
        castQuality, tunnelEnabled, tunnelProtocol)

    /** The server is only taken from an import while unpaired: the device token belongs to it. */
    fun apply(s: ConfigTransfer.Snapshot) {
        if (!isPaired) serverOrigin = s.serverOrigin
        teslaUrl = s.teslaUrl; mirrorPort = s.mirrorPort
        castMaxSide = s.castMaxSide; castFps = s.castFps; castQuality = s.castQuality
        tunnelEnabled = s.tunnelEnabled; tunnelProtocol = s.tunnelProtocol
    }

    /** Dashboard: listen to the paired OBDLink while casting and send its frames to PREX. Off by default. */
    var obdEnabled: Boolean
        get() = prefs.getBoolean(KEY_OBD_ENABLED, false)
        set(value) = prefs.edit().putBoolean(KEY_OBD_ENABLED, value).apply()

    /** Dashboard panels around the voicebox sent to the Tesla. On by default here. */
    var panelsEnabled: Boolean
        get() = prefs.getBoolean(KEY_PANELS, true)
        set(value) = prefs.edit().putBoolean(KEY_PANELS, value).apply()

    /** Part of the paired adapter's Bluetooth name. */
    var obdName: String
        get() = prefs.getString(KEY_OBD_NAME, "OBDLink").orEmpty().ifBlank { "OBDLink" }
        set(value) = prefs.edit().putString(KEY_OBD_NAME, value.trim().take(40)).apply()

    /** «Prepara auto» sin servidor (botón y Vosk en la pantalla de sin enlace). Apagado por defecto. */
    var offlineMode: Boolean
        get() = false   // La página ya sale del móvil
        set(value) = prefs.edit().putBoolean(KEY_OFFLINE, value).apply()

    /** The FUEL button's sound: «turbina» (the original) or «v8» (synthesised, follows the motor). */
    var fuelSound: String
        get() = prefs.getString(KEY_FUEL_SOUND, "turbina").orEmpty().takeIf { it in FUEL_SOUNDS } ?: "turbina"
        set(value) = prefs.edit().putString(KEY_FUEL_SOUND, value.takeIf { it in FUEL_SOUNDS } ?: "turbina").apply()

    /** The car whose CAN is read ([CarModels]); unknown keys fall back to the Tesla Model S legacy. */
    var carModel: CarModel
        get() = CarModels.byKey(prefs.getString(KEY_CAR_MODEL, null))
        set(value) = prefs.edit().putString(KEY_CAR_MODEL, value.key).apply()

    var voiceboxTheme: String
        get() = prefs.getString(KEY_THEME, "prex").orEmpty().takeIf { it in THEMES } ?: "prex"
        set(value) = prefs.edit().putString(KEY_THEME, value.takeIf { it in THEMES } ?: "kitt").apply()

    val hasAccessPhrase: Boolean
        get() = mirrorPrefs.getString(KEY_PHRASE, "").orEmpty().isNotEmpty()

    fun saveAccessPhrase(encrypted: String) {
        mirrorPrefs.edit().putString(KEY_PHRASE, encrypted).apply()
    }

    fun accessPhraseEncrypted(): String = mirrorPrefs.getString(KEY_PHRASE, "").orEmpty()

    /** The 8 words, decrypted on demand for showing on this phone; null if unset or unreadable. */
    fun accessPhraseWords(): List<String>? = accessPhraseEncrypted().takeIf { it.isNotEmpty() }?.let {
        try { com.castla.mirror.security.AccessPhrase.read(it) } catch (_: Exception) { null }
    }

    companion object {
        const val PREFS = "prex_settings"
        const val MIRROR_PREFS = "castla_settings"
        private const val TOKEN_KEY_ALIAS = "prex_device_token_v1"
        private const val TUNNEL_KEY_ALIAS = "prex_tunnel_token_v1"
        private const val KEY_TUNNEL_TOKEN = "tunnel_token_enc"
        private const val KEY_TUNNEL_ENABLED = "tunnel_enabled"
        private const val KEY_TUNNEL_PROTOCOL = "tunnel_protocol"
        private const val KEY_THEME = "voicebox_theme"
        private const val KEY_OBD_ENABLED = "obd_enabled"
        private const val KEY_OBD_NAME = "obd_name"
        private const val KEY_PANELS = "panels_enabled"
        private const val KEY_OFFLINE = "offline_mode"
        val THEMES = listOf("kitt", "prex")
        private const val KEY_FUEL_SOUND = "fuel_sound"
        private const val KEY_CAR_MODEL = "car_model"
        val FUEL_SOUNDS = listOf("turbina", "v8")
        private const val KEY_ORIGIN = "server_origin"
        private const val KEY_DEVICE_ID = "device_id"
        private const val KEY_TOKEN = "device_token_enc"
        private const val KEY_MIRROR_PORT = "mirror_port"
        private const val KEY_CAST_MAX_SIDE = "cast_max_side"
        private const val KEY_CAST_FPS = "cast_fps"
        private const val KEY_CAST_QUALITY = "cast_quality"
        private const val KEY_CAST_MODE = "cast_mode"
        private const val KEY_REMOTE_URL = "remote_https_url"
        private const val KEY_PHRASE = "web_access_phrase_encrypted"
    }
}
