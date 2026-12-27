package com.castla.mirror.prex

import android.os.SystemClock
import android.util.Log
import java.net.DatagramPacket
import java.net.DatagramSocket
import java.net.Inet4Address
import java.net.InetAddress
import java.net.InetSocketAddress

/**The panda's chassis frames from PrexPilot's P30. That P30 rides in airplane mode with Wi-Fi, joined to this
 * phone's hotspot, and sends 20 times a second the latest frame of each chassis id the dashboard uses (PrexPilot
 * MotorShare.java). They are decoded on this phone by the car model's panda decoder ([ChassisCan] for the Tesla) and
 * win over the OBD's motor, gear and speedometer while they keep coming.
 *
 * Only from a private address (the hotspot's network) and only the model's ids ([CarModel.pandaIds]); any other id
 * is ignored. They feed the sound and the dashboard, nothing that drives anything. */
class PandaMotorReceiver(private val port: Int = PORT) {
    @Volatile private var socket: DatagramSocket? = null
    data class Reception(val packets: Long = 0, val packetAt: Long? = null, val door: DoorSample? = null)
    data class DoorSample(val open: Boolean, val at: Long)

    @Volatile var reception = Reception()
        private set
    /** Where PrexPilot's frames come from (the P30 on this hotspot) and when, for «prepara auto». */
    @Volatile private var pilot: InetAddress? = null
    @Volatile private var pilotAt = 0L

    /** The chassis frames also go to PREX's server through this ([SalpicaderoUplink] on [SalpicaderoUplink.CAN_PATH]),
     *  so PREX, KITT and KARR have them too. Null: not sent. */
    @Volatile var forward: LatestFrames? = null

    @Volatile var startError: String? = null
        private set

    val listening: Boolean get() = socket != null

    fun start() {
        if (socket != null) return
        val s = try {
            DatagramSocket(port)
        } catch (e: Exception) {
            startError = e.message ?: e.javaClass.simpleName
            Log.w(TAG, "No se puede escuchar el puerto $port", e)
            return
        }
        startError = null
        socket = s
        current = this
        Thread({
            val buf = ByteArray(1500)   // 14 chassis frames are ~160 bytes; room for more
            while (socket === s) {
                try {
                    val p = DatagramPacket(buf, buf.size)
                    s.receive(p)
                    val from = p.address
                    if (from !is Inet4Address || !(from.isSiteLocalAddress || from.isLoopbackAddress)) continue
                    val frames = parse(p.data, p.length) ?: continue
                    if (frames.isEmpty()) continue
                    val now = System.currentTimeMillis()
                    val receivedAt = SystemClock.elapsedRealtime()
                    val previous = reception
                    var door = previous.door
                    for (frame in frames) {
                        if (frame.id == NAP_ID) LocalCarData.feedNap(frame.data, now)
                        else if (frame.id == ACC_ID) LocalCarData.feedAcc(frame.data, now)
                        else {
                            forward?.put(frame, now)
                            LocalCarData.feedPanda(frame, now)?.let { door = DoorSample(it, receivedAt) }
                        }
                    }
                    val reencontrado = pilot != from || now - pilotAt > PILOT_FRESH_MS
                    pilot = from; pilotAt = now
                    if (reencontrado) ultimoPerfil?.let { perfil(it) }   // El P30 vuelve: que hable con el perfil activo
                    reception = Reception(previous.packets + 1, receivedAt, door)
                } catch (e: Exception) {
                    if (socket !== s) break
                }
            }
        }, "prex-panda-motor").apply { isDaemon = true }.start()
        Log.i(TAG, "Escuchando el motor de la panda en el puerto $port")
    }

    /** «Prepara auto»: asks PrexPilot to wake its camera and model, to the P30 that sent frames in the last 3 s. Only
     *  wakes: engaging is still the stalk's double pull. False if PrexPilot is not heard or the send fails. */
    fun prepare(): Boolean = send(PREPARE)

    /** PrexPilot's adaptive cruise on/off by voice. */
    fun cruise(on: Boolean): Boolean = send(if (on) CRUISE_ON else CRUISE_OFF)
    /** PrexPilot 2.14: «PREX, reset» vuelve al volante bueno; «PREX, calibra» lo mide con el GPS. */
    fun volante(calibra: Boolean): Boolean = send(if (calibra) VOLANTE_CALIBRA else VOLANTE_RESET)
    /** PrexPilot 2.23: distancia del adaptativo, 1 corta, 2 media, 3 larga. */
    fun distancia(n: Int): Boolean = if (n in 1..3) send("PXW1distancia$n".toByteArray(Charsets.US_ASCII)) else false
    /** PrexPilot habla con la voz del perfil activo (prex, kitt o karr). */
    fun perfil(p: String): Boolean = if (p in PERFILES) send("PXW1perfil$p".toByteArray(Charsets.US_ASCII)) else false

    private fun send(msg: ByteArray): Boolean {
        if (soloLectura) return false
        val s = socket ?: return false
        val to = pilot ?: return false
        if (System.currentTimeMillis() - pilotAt > PILOT_FRESH_MS) return false
        return try {
            s.send(DatagramPacket(msg, msg.size, to, PILOT_PORT)); true
        } catch (e: Exception) { Log.w(TAG, "No se pudo mandar la orden a PrexPilot: ${e.message}"); false }
    }

    fun stop() {
        if (current === this) current = null
        val s = socket
        socket = null
        s?.close()
    }

    companion object {
        private const val TAG = "PandaMotor"
        /** Solo escuchar: no se manda ninguna orden a PrexPilot. La enciende PrexCastService. */
        @Volatile var soloLectura = false
        /** PrexPilot's MotorShare.PORT. */
        const val PORT = 47108
        /** PrexPilot's NapSombra.SHARE_ID («sigue a NAP»): NAP's shadow request and the EPAS wheel angle. */
        const val NAP_ID = 0xFFFE
        /** PrexPilot's NapLoop.ACC_SHARE_ID (2.18.1): the adaptive cruise state, every 0.5 s. */
        const val ACC_ID = 0xFFFD
        /** PrexPilot's PrepareListener.PORT and message. */
        const val PILOT_PORT = 47109
        val PREPARE = "PXW1prepara".toByteArray(Charsets.US_ASCII)
        val CRUISE_ON = "PXW1crucero1".toByteArray(Charsets.US_ASCII)
        val CRUISE_OFF = "PXW1crucero0".toByteArray(Charsets.US_ASCII)
        val VOLANTE_RESET = "PXW1volante0".toByteArray(Charsets.US_ASCII)
        val VOLANTE_CALIBRA = "PXW1volante1".toByteArray(Charsets.US_ASCII)
        val PERFILES = setOf("prex", "kitt", "karr")
        const val PILOT_FRESH_MS = 3000L
        @Volatile var current: PandaMotorReceiver? = null
        /** From the voicebox (PrexAndroid.prexPilotPrepare). */
        fun prepare(): Boolean = current?.prepare() ?: false
        /** From the voicebox (PrexAndroid.prexPilotCruise). */
        fun cruise(on: Boolean): Boolean = current?.cruise(on) ?: false
        /** From the voicebox (PrexAndroid.prexPilotVolante). */
        fun volante(calibra: Boolean): Boolean = current?.volante(calibra) ?: false
        /** From the voicebox (PrexAndroid.prexPilotDistancia). */
        fun distancia(n: Int): Boolean = current?.distancia(n) ?: false
        @Volatile var ultimoPerfil: String? = null
        /** Se recuerda y se repite al volver a mandar «prepara»: el P30 puede no estar conectado cuando cambia. */
        fun perfil(p: String): Boolean { ultimoPerfil = p; return current?.perfil(p) ?: false }

        /** "PXM1", then per frame id (2 bytes, big-endian), length (1 byte), data. Null if it is not one of ours; ids
         *  the car model does not take are skipped. */
        fun parse(p: ByteArray, n: Int): List<ObdLinkProtocol.Frame>? {
            if (n < 4 || p[0] != 'P'.code.toByte() || p[1] != 'X'.code.toByte() || p[2] != 'M'.code.toByte() || p[3] != '1'.code.toByte()) return null
            val out = ArrayList<ObdLinkProtocol.Frame>(2)
            var o = 4
            while (o + 3 <= n) {
                val id = ((p[o].toInt() and 0xFF) shl 8) or (p[o + 1].toInt() and 0xFF)
                val len = p[o + 2].toInt() and 0xFF
                o += 3
                if (len > 8 || o + len > n) return null
                if (id in CarModels.current.pandaIds || (id == NAP_ID && len == 6) || (id == ACC_ID && len == 6)) out.add(ObdLinkProtocol.Frame(id, p.copyOfRange(o, o + len)))
                o += len
            }
            return if (o == n) out else null
        }
    }
}
