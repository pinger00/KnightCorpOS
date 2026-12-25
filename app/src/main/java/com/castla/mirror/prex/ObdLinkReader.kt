package com.castla.mirror.prex

import android.annotation.SuppressLint
import android.bluetooth.BluetoothAdapter
import android.bluetooth.BluetoothSocket
import android.util.Log
import java.io.IOException
import java.io.InputStream
import java.io.OutputStream
import java.util.UUID

/**
 * One conversation with the adapter over any pair of streams (Bluetooth in the car, fakes in the tests):
 * [setup] sends [ObdLinkProtocol.SETUP] and the filters, [monitor] listens until the stream ends or [stopped].
 */
class ObdLinkSession(
    private val input: InputStream,
    private val output: OutputStream,
    private val onFrame: (ObdLinkProtocol.Frame) -> Unit,
    private val stopped: () -> Boolean = { false },
) {
    /** Sends one command and returns its answer (text before the «>» prompt). */
    fun command(cmd: String, timeoutMs: Long = 3000): String {
        output.write((cmd + "\r").toByteArray(Charsets.US_ASCII))
        output.flush()
        val sb = StringBuilder()
        val deadline = System.currentTimeMillis() + timeoutMs
        while (System.currentTimeMillis() < deadline && !stopped()) {
            if (input.available() <= 0) { Thread.sleep(5); continue }
            val b = input.read()
            if (b < 0) throw IOException("el OBDLink cerró la conexión")
            if (b == '>'.code) return sb.toString().trim()
            sb.append(b.toChar())
        }
        throw IOException("el OBDLink no contesta a $cmd")
    }

    private val misses = HashMap<Int, Int>()
    private var rounds = 0

    /** True when the adapter is a plain ELM327 (no STN filters): [monitor] then listens one id at a time. */
    var elm = false; private set

    /** Set up for listening: STN filters, or for a plain ELM327 silent monitoring and one id at a time. */
    fun setup() {
        for (cmd in ObdLinkProtocol.SETUP) {
            val answer = command(cmd, if (cmd == "ATZ") 5000 else 2000)
            if (cmd == "STFAC" && ObdLinkProtocol.refused(answer)) { elm = true; break }
            if (cmd != "ATZ" && ObdLinkProtocol.refused(answer)) throw IOException("el OBDLink rechaza $cmd ($answer)")
        }
        if (elm) {
            // Never on the bus: without silent monitoring the adapter could acknowledge frames. Refused = not used.
            val a = command(ObdLinkProtocol.ELM_SILENT)
            if (ObdLinkProtocol.refused(a)) throw IOException("el adaptador no escucha en silencio (${ObdLinkProtocol.ELM_SILENT}: $a)")
            return
        }
        for (f in ObdLinkProtocol.filters()) {
            if (!ObdLinkProtocol.refused(command(f))) continue
            // Newer STN firmware calls it STFPA.
            val alt = f.replaceFirst("STFAP", "STFPA")
            if (ObdLinkProtocol.refused(command(alt))) throw IOException("el OBDLink no admite filtros ($f)")
        }
    }

    /** Listens and hands out every frame; returns when the stream ends, the adapter stops, or [stopped]. */
    fun monitor() {
        if (elm) { monitorElm(); return }
        output.write((ObdLinkProtocol.MONITOR + "\r").toByteArray(Charsets.US_ASCII))
        output.flush()
        val line = StringBuilder()
        while (!stopped()) {
            val b = input.read()
            if (b < 0) return
            when (b) {
                '\r'.code, '\n'.code -> {
                    val s = line.toString()
                    line.setLength(0)
                    if (s.isBlank()) continue
                    val f = ObdLinkProtocol.parse(s)
                    if (f != null) onFrame(f)
                    else if (s.contains("BUFFER FULL") || s.contains("STOPPED")) return   // caller starts again
                }
                '>'.code -> return   // monitoring ended
                else -> if (line.length < 64) line.append(b.toChar())
            }
        }
    }

    /** One round of a plain ELM327: each id of [ObdLinkProtocol.ELM_ROUND] in turn, until it came or its window ended. */
    fun monitorElm(round: List<Int> = ObdLinkProtocol.ELM_ROUND) {
        rounds++
        for (id in round) {
            if (stopped()) return
            // Charging, the drive inverter sleeps and its ids never come; waiting for each would make a round
            // 5-6 s and the values expire. An id that stays silent is tried every 2, 4, then 8 rounds.
            val m = misses[id] ?: 0
            if (m > 0 && rounds % (1 shl m) != 0) continue
            var heard = false
            if (ObdLinkProtocol.refused(command(ObdLinkProtocol.elmFilter(id)))) throw IOException("el adaptador rechaza ATCRA")
            output.write((ObdLinkProtocol.ELM_MONITOR + "\r").toByteArray(Charsets.US_ASCII))
            output.flush()
            val groups = HashSet<Int>()
            val deadline = System.currentTimeMillis() + ObdLinkProtocol.elmWindowMs(id)
            val line = StringBuilder()
            var prompt = false
            while (!stopped() && System.currentTimeMillis() < deadline) {
                if (input.available() <= 0) { Thread.sleep(2); continue }
                val b = input.read()
                if (b < 0) throw IOException("el adaptador cerró la conexión")
                if (b == '>'.code) { prompt = true; break }
                if (b != '\r'.code && b != '\n'.code) { if (line.length < 64) line.append(b.toChar()); continue }
                val f = ObdLinkProtocol.parse(line.toString()).also { line.setLength(0) } ?: continue
                if (f.id != id) continue
                heard = true
                onFrame(f)
                groups.add(f.key)
                if (id !in ObdLinkProtocol.MULTIPLEXED || groups.size >= ObdLinkProtocol.ELM_MUX_GROUPS) break
            }
            misses[id] = if (heard) 0 else (m + 1).coerceAtMost(3)
            if (!prompt) {
                // Any byte stops ATMA; then wait for the prompt, dropping what was still on its way.
                output.write("\r".toByteArray(Charsets.US_ASCII))
                output.flush()
                val end = System.currentTimeMillis() + 1000
                while (System.currentTimeMillis() < end && !stopped()) {
                    if (input.available() <= 0) { Thread.sleep(2); continue }
                    val b = input.read()
                    if (b < 0) throw IOException("el adaptador cerró la conexión")
                    if (b == '>'.code) break
                }
            }
        }
    }
}

/**
 * Keeps listening to the paired OBDLink while the voicebox is cast to the Tesla, reconnecting after any drop.
 * The phone's foreground service holds it, so EMUI does not freeze it (unlike Scan My Tesla in the background).
 * While this holds the adapter, Scan My Tesla cannot connect: one Bluetooth link at a time.
 */
class ObdLinkReader(
    private val nameContains: String,
    private val frames: LatestFrames,
    private val onState: (String) -> Unit,
) {
    @Volatile private var running = false
    @Volatile private var socket: BluetoothSocket? = null
    private var thread: Thread? = null

    fun start() {
        if (running) return
        running = true
        thread = Thread({ loop() }, "obdlink").apply { isDaemon = true; start() }
    }

    fun stop() {
        running = false
        try { socket?.close() } catch (_: IOException) {}
        thread?.interrupt()
        thread = null
    }

    @SuppressLint("MissingPermission")   // BLUETOOTH/BLUETOOTH_CONNECT are in the manifest; a refusal lands in catch
    private fun loop() {
        var wait = 2000L
        while (running) {
            try {
                val adapter = BluetoothAdapter.getDefaultAdapter() ?: throw IOException(Idioma.de("este teléfono no tiene Bluetooth", "this phone has no Bluetooth"))
                if (!adapter.isEnabled) throw IOException("Bluetooth apagado")
                val device = adapter.bondedDevices.firstOrNull { (it.name ?: "").contains(nameContains, ignoreCase = true) }
                    ?: throw IOException(Idioma.de("no hay ningún «$nameContains» emparejado", "no paired «$nameContains» found"))
                onState(Idioma.de("conectando con ${device.name}", "connecting to ${device.name}"))
                adapter.cancelDiscovery()
                val s = try {
                    device.createRfcommSocketToServiceRecord(SPP).also { it.connect() }
                } catch (e: IOException) {
                    device.createInsecureRfcommSocketToServiceRecord(SPP).also { it.connect() }
                }
                socket = s
                val session = ObdLinkSession(s.inputStream, s.outputStream,
                    onFrame = {
                        val now = System.currentTimeMillis()
                        frames.put(it, now)
                        LocalCarData.feed(it, now)   // The voicebox on this phone gets it without the server
                    }, stopped = { !running })
                session.setup()
                onState("leyendo ${device.name}" + if (session.elm) " (ELM327, por turnos)" else "")
                wait = 2000L
                while (running && s.isConnected) session.monitor()
            } catch (e: Exception) {
                if (!running) break
                Log.w(TAG, "OBDLink: ${e.message}")
                onState("OBDLink: ${e.message}")
            } finally {
                try { socket?.close() } catch (_: IOException) {}
                socket = null
            }
            if (!running) break
            try { Thread.sleep(wait) } catch (_: InterruptedException) { break }
            wait = (wait * 2).coerceAtMost(30_000L)   // the car may be off: retry, but not hammering
        }
        onState("parado")
    }

    companion object {
        private const val TAG = "ObdLinkReader"
        private val SPP: UUID = UUID.fromString("00001101-0000-1000-8000-00805F9B34FB")
    }
}
