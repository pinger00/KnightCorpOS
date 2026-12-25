package com.castla.mirror.prex

import android.content.Context
import android.net.ConnectivityManager
import android.net.LinkProperties
import android.net.Network
import android.os.SystemClock
import android.os.Handler
import android.os.Looper
import android.util.Log
import java.io.File
import kotlin.concurrent.thread

/** What the Tesla-side tunnel is doing, shown on the cast panel. */
enum class TunnelState { OFF, STARTING, CONNECTED, RETRYING, ERROR }

/** Pure parts of running cloudflared, kept testable. */
object TunnelCommand {
    val PROTOCOLS = listOf("auto", "http2", "quic")

    /** Arguments only; the token travels in the environment so `ps` never shows it. */
    fun arguments(protocol: String): List<String> = buildList {
        addAll(listOf("tunnel", "--no-autoupdate", "--loglevel", "info"))
        if (protocol in PROTOCOLS && protocol != "auto") addAll(listOf("--protocol", protocol))
        add("run")
    }

    /** A remotely managed tunnel token is base64 JSON; reject obvious paste mistakes early. */
    fun looksLikeToken(token: String): Boolean {
        val t = token.trim()
        return t.length in 80..2048 && t.all { it.isLetterOrDigit() || it in "+/=-_" }
    }

    /** Network came back or changed while the tunnel is down: restart at once, not after the backoff. */
    fun restartOnNetwork(connected: Boolean, msSinceLastLaunch: Long): Boolean =
        !connected && msSinceLastLaunch >= NETWORK_RESTART_GAP_MS

    const val NETWORK_RESTART_GAP_MS = 5_000L

    /** What one log line means for the tunnel; noise returns null. */
    enum class Event { CONNECTION_UP, CONNECTION_DOWN, FATAL }

    fun eventFor(line: String): Event? {
        val l = line.lowercase()
        return when {
            "registered tunnel connection" in l -> Event.CONNECTION_UP
            "unauthorized" in l || "invalid tunnel secret" in l || "tunnel token is not valid" in l ||
                "failed to get tunnel" in l -> Event.FATAL
            // cloudflared logs several harmless ERR lines (optional features, its own DNS
            // helper); only a lost or unregistered connection changes the tunnel state.
            "connection terminated" in l || "unregistered tunnel connection" in l ||
                "lost connection" in l || "serve tunnel error" in l -> Event.CONNECTION_DOWN
            else -> null
        }
    }
}

/**
 * Runs the bundled cloudflared (built by tools/build-cloudflared.sh) for as long as the
 * cast runs, restarting it with backoff if it exits. Traffic goes to the public hostname
 * configured for that token in Cloudflare (coche.tu-dominio → http://localhost:9190).
 */
class TunnelRunner(
    private val context: Context,
    private val token: String,
    private val protocol: String,
    private val onState: (TunnelState, String?) -> Unit,
) {
    private val main = Handler(Looper.getMainLooper())
    @Volatile private var process: Process? = null
    @Volatile private var running = false
    /** A rejected token will not fix itself; stop retrying until the user changes it. */
    @Volatile private var fatal = false
    private var failures = 0
    @Volatile private var connections = 0
    private var launchedAt = 0L

    // Leaving home on 3G the tunnel fell and the Tesla showed Cloudflare's error for a long time.
    // cloudflared waits out its own backoff and keeps the DNS servers of the network it started on, so
    // after a handover it may not come back alone. When a network appears or changes while we are down,
    // start it again right away with that network's DNS.
    private val connectivity = context.getSystemService(ConnectivityManager::class.java)
    private val networkCallback = object : ConnectivityManager.NetworkCallback() {
        override fun onAvailable(network: Network) { main.post(::onNetworkChange) }
        override fun onLinkPropertiesChanged(network: Network, properties: LinkProperties) { main.post(::onNetworkChange) }
    }

    fun start() {
        running = true
        try { connectivity?.registerDefaultNetworkCallback(networkCallback) } catch (e: Exception) { Log.w(TAG, "no network callback", e) }
        launch()
    }

    private fun onNetworkChange() {
        if (!running || fatal) return
        if (!TunnelCommand.restartOnNetwork(connections > 0, SystemClock.elapsedRealtime() - launchedAt)) return
        Log.i(TAG, "network changed while the tunnel is down: restarting cloudflared now")
        main.removeCallbacksAndMessages(null)
        failures = 0
        val old = process
        process = null
        old?.destroy()
        launch()
    }

    fun stop() {
        running = false
        try { connectivity?.unregisterNetworkCallback(networkCallback) } catch (_: Exception) {}
        main.removeCallbacksAndMessages(null)
        process?.destroy()
        process = null
        onState(TunnelState.OFF, null)
    }

    private fun launch() {
        if (!running) return
        val binary = File(context.applicationInfo.nativeLibraryDir, "libcloudflared.so")
        if (!binary.canExecute()) {
            onState(TunnelState.ERROR, Idioma.de("cloudflared no está incluido en esta compilación", "cloudflared is not included in this build"))
            return
        }
        onState(TunnelState.STARTING, null)
        launchedAt = SystemClock.elapsedRealtime()
        connections = 0
        val builder = ProcessBuilder(listOf(binary.absolutePath) + TunnelCommand.arguments(protocol))
            .directory(context.filesDir)
            .redirectErrorStream(true)
        builder.environment().apply {
            put("TUNNEL_TOKEN", token)
            put("HOME", context.filesDir.absolutePath)
            // Read by tools/cloudflared-android-dns.go: Android has no /etc/resolv.conf.
            put("PREX_DNS_SERVERS", activeDnsServers().joinToString(","))
        }
        val started = try { builder.start() } catch (e: Exception) {
            Log.e(TAG, "cannot start cloudflared", e)
            onState(TunnelState.ERROR, "No se pudo arrancar cloudflared")
            return
        }
        process = started
        thread(name = "cloudflared-log", isDaemon = true) {
            // Stopping the tunnel destroys the process, which interrupts this read with an
            // IOException; uncaught, that killed the whole app (seen three times on the P30).
            try {
                started.inputStream.bufferedReader().forEachLine { line -> handleLine(started, line) }
            } catch (e: java.io.IOException) {
                if (running && process === started) Log.w(TAG, "cloudflared output closed: ${e.message}")
            }
            val code = try { started.waitFor() } catch (_: InterruptedException) { -1 }
            main.post { onExit(started, code) }
        }
    }

    private fun handleLine(started: Process, line: String) {
        Log.i(TAG, line)
        val event = TunnelCommand.eventFor(line) ?: return
        val state = when (event) {
            TunnelCommand.Event.CONNECTION_UP -> { connections++; failures = 0; TunnelState.CONNECTED }
            TunnelCommand.Event.CONNECTION_DOWN -> {
                connections = (connections - 1).coerceAtLeast(0)
                if (connections > 0) TunnelState.CONNECTED else TunnelState.RETRYING
            }
            TunnelCommand.Event.FATAL -> { fatal = true; TunnelState.ERROR }
        }
        main.post { if (running && process === started) onState(state, line.takeIf { state == TunnelState.ERROR }) }
    }

    private fun onExit(which: Process, code: Int) {
        if (!running || process !== which) return
        process = null
        connections = 0
        if (fatal) {
            onState(TunnelState.ERROR, Idioma.de("Cloudflare rechaza el token del túnel; revisa Ajustes", "Cloudflare rejects the tunnel token; check Settings"))
            return
        }
        failures++
        val delay = (2_000L shl (failures - 1).coerceAtMost(4)).coerceAtMost(30_000L)
        Log.w(TAG, "cloudflared exited ($code); retry in ${delay}ms")
        onState(TunnelState.RETRYING, Idioma.de("cloudflared terminó ($code); reintento en ${delay / 1000} s", "cloudflared ended ($code); retrying in ${delay / 1000} s"))
        main.postDelayed(::launch, delay)
    }

    private fun activeDnsServers(): List<String> = try {
        val connectivity = context.getSystemService(ConnectivityManager::class.java)
        connectivity.getLinkProperties(connectivity.activeNetwork)?.dnsServers
            ?.mapNotNull { it.hostAddress?.substringBefore('%') }.orEmpty()
    } catch (e: SecurityException) {
        emptyList()
    }

    private companion object {
        const val TAG = "PrexTunnel"
    }
}
