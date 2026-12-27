package com.castla.mirror.prex

/**
 * Talking to an OBDLink (STN chip, ELM327 commands) to listen to the Model S powertrain CAN for PREX's dashboard.
 * The driver's adapter sits on the diagnostic connector under the touchscreen, the bus Scan My Tesla reads; PREX
 * decodes those frames as its «smt» source (server app/prex_salpicadero_fuentes.py, Traccion, OVMS layouts).
 *
 * Listen only: the adapter is set up to monitor with pass filters for the ids the panels use and never asked to
 * send anything on the bus. Pure (no Bluetooth here) so it is tested on the PC.
 * */
object ObdLinkProtocol {
    /** The ids the current car model's decoder uses ([CarModel.obdIds]). */
    val IDS: List<Int> get() = CarModels.current.obdIds

    /** Multiplexed ids: their first byte says which group of values the frame carries, so each group is kept apart. */
    val MULTIPLEXED: Set<Int> get() = CarModels.current.multiplexed

    /**
     * Commands before monitoring, in order. Each answers with text and the «>» prompt.
     * ATZ reset, ATE0 no echo, ATL0 no extra line feeds, ATS0 no spaces, ATH1 show the id, ATD0 no length,
     * ATCAF0 raw CAN (no ISO-TP formatting), ATSP6 = CAN 11-bit 500 kbit/s, STFAC clears the STN filters.
     */
    val SETUP = listOf("ATZ", "ATE0", "ATL0", "ATS0", "ATH1", "ATD0", "ATCAF0", "ATSP6", "STFAC")

    /**
     * A plain ELM327 (the driver's Nexas NexLink, ELM327 v2.2) has no STN filters and refuses STFAC. Unfiltered
     * it would flood, so it listens to one id at a time: ATCRA <id> (receive only that id) and ATMA, stopped as
     * soon as the frame came, then the next id. ATCSM1 = CAN silent monitoring: the adapter never acknowledges
     * a frame on the bus. The order of the ids is the model's ([CarModel.elmRound]).
     *     */
    const val ELM_SILENT = "ATCSM1"
    val ELM_ROUND: List<Int> get() = CarModels.current.elmRound
    fun elmFilter(id: Int) = "ATCRA %03X".format(id)
    const val ELM_MONITOR = "ATMA"
    /** How long to wait for an id; 0x6F2 carries many groups (one per frame), so it gets longer. */
    fun elmWindowMs(id: Int) = if (id in MULTIPLEXED) 1500L else 600L
    /** Groups of a multiplexed id worth waiting for before moving on. */
    const val ELM_MUX_GROUPS = 12

    /** One pass filter per id (STN: pattern, mask). */
    fun filters(ids: List<Int> = IDS): List<String> = ids.map { "STFAP %03X,7FF".format(it) }

    /** Monitor with the filters above; any byte sent afterwards stops it. */
    const val MONITOR = "STM"

    /** An answer the adapter refuses: «?» or an error word. */
    fun refused(answer: String): Boolean {
        val a = answer.trim().uppercase()
        return a == "?" || a.contains("ERROR") || a.contains("UNABLE")
    }

    data class Frame(val id: Int, val data: ByteArray) {
        val key: Int get() = if (id in MULTIPLEXED && data.isNotEmpty()) (id shl 8) or (data[0].toInt() and 0xFF) else id shl 8
        fun hex(): String = data.joinToString("") { "%02X".format(it.toInt() and 0xFF) }
        override fun equals(other: Any?) = other is Frame && other.id == id && other.data.contentEquals(data)
        override fun hashCode() = 31 * id + data.contentHashCode()
    }

    /**
     * One monitor line («1020A1B2C3D4E5F6071» with ATS0, or «102 0A 1B …» if spaces stayed on) to a frame,
     * or null for anything else (prompt, «BUFFER FULL», «STOPPED», noise, an odd number of hex digits).
     */
    fun parse(line: String): Frame? {
        val s = line.replace(" ", "").trim().uppercase()
        if (s.length < 3 || s.length > 3 + 16 || (s.length - 3) % 2 != 0) return null
        if (!s.all { it in '0'..'9' || it in 'A'..'F' }) return null
        val id = s.substring(0, 3).toInt(16)
        if (id > 0x7FF) return null
        val data = ByteArray((s.length - 3) / 2) { s.substring(3 + 2 * it, 5 + 2 * it).toInt(16).toByte() }
        return Frame(id, data)
    }
}

/**
 * The newest frame of each kind, handed out for sending: what changed since the last send, and every
 * [fullEveryMs] all of them (PREX drops a source's values 3 s after they stop coming, and a value that does not
 * change, standing still, must not vanish). Nothing old is ever queued: a newer frame replaces the waiting one.
 */
class LatestFrames(private val fullEveryMs: Long = 2000) {
    private val latest = LinkedHashMap<Int, Pair<ObdLinkProtocol.Frame, Long>>()
    private val changed = LinkedHashSet<Int>()
    private var lastFullOk: Long? = null

    @Synchronized
    fun put(frame: ObdLinkProtocol.Frame, tMs: Long) {
        val prev = latest[frame.key]
        if (prev == null || prev.first != frame) changed.add(frame.key)
        latest[frame.key] = frame to tMs
    }

    /** Frames to send now (empty if nothing new) and whether they are the full set. */
    @Synchronized
    fun take(nowMs: Long): Pair<List<Pair<ObdLinkProtocol.Frame, Long>>, Boolean> {
        val full = lastFullOk == null || nowMs - lastFullOk!! >= fullEveryMs
        val out = if (full) latest.values.toList() else changed.mapNotNull { latest[it] }
        changed.clear()
        return out to full
    }

    @Synchronized
    fun sent(full: Boolean, ok: Boolean, nowMs: Long) {
        if (!ok) lastFullOk = null          // lost: the next send carries everything, newest values
        else if (full) lastFullOk = nowMs
    }

    /** The JSON body PREX's POST /api/salpicadero/fuente/smt takes: {"ahora": s, "modelo": key, "tramas": [[t, id, "hex"], …]}. */
    fun body(frames: List<Pair<ObdLinkProtocol.Frame, Long>>, nowMs: Long): String = buildString {
        append("{\"ahora\":").append(seconds(nowMs))
        append(",\"modelo\":\"").append(CarModels.current.key).append("\",\"tramas\":[")
        frames.forEachIndexed { i, (f, t) ->
            if (i > 0) append(',')
            append('[').append(seconds(t)).append(',').append(f.id).append(",\"").append(f.hex()).append("\"]")
        }
        append("]}")
    }

    /** Epoch ms as plain decimal seconds: Kotlin would print a Double this size as «1.79E9». */
    private fun seconds(ms: Long) = "${ms / 1000}.${"%03d".format(ms % 1000)}"
}
