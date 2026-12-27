package com.castla.mirror.server

import android.content.Context
import android.util.Log
import com.castla.mirror.network.NetworkMonitor
import org.json.JSONObject
import java.io.File
import java.util.concurrent.atomic.AtomicReference

/** An isolated, short-lived pulse test served by the phone on its private Wi-Fi address. */
internal class WifiNativeProbe(private val context: Context) {
    private val process = AtomicReference<Process?>()
    @Volatile private var stopped = false

    @Synchronized
    fun answer(offer: String): JSONObject {
        check(!stopped) { "La proyección está detenida." }
        val ip = NetworkMonitor(context).getDeviceIp(privateOnly = true)
        check(ip != "0.0.0.0") { "KnightCorp OS no encuentra su dirección Wi-Fi local." }
        val binary = File(context.applicationInfo.nativeLibraryDir, "libwifiprobe.so")
        check(binary.canExecute()) { "Falta el componente de prueba Wi-Fi en esta instalación." }
        process.getAndSet(null)?.destroy()
        val child = ProcessBuilder(binary.absolutePath, ip).start()
        process.set(child)
        if (stopped) {
            close()
            error("La proyección está detenida.")
        }
        Thread({
            child.errorStream.bufferedReader().useLines { lines ->
                lines.forEach { Log.w("WifiNativeProbe", it) }
            }
        }, "PrexWifiProbeLog").apply { isDaemon = true }.start()
        try {
            child.outputStream.bufferedWriter().use { it.write(JSONObject().put("type", "offer").put("sdp", offer).toString()) }
            val answer = child.inputStream.bufferedReader().use { it.readLine() }
            check(answer != null) { "KnightCorp OS no pudo abrir el canal de prueba en $ip." }
            return JSONObject(answer).put("ip", ip)
        } catch (error: Exception) {
            process.compareAndSet(child, null)
            child.destroy()
            throw error
        }
    }

    fun close() {
        stopped = true
        process.getAndSet(null)?.destroy()
    }
}
