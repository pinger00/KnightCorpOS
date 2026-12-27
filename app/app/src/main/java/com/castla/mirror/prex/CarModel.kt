package com.castla.mirror.prex

/**
 * What changes from one car model to another when PREX listens to its CAN. Each make, and often each generation,
 * puts rpm, speed or the battery in different messages, so everything model-specific lives here and the rest (OBD
 * adapter, panda receiver, local voicebox data, uplink to PREX) only asks [CarModels.current].
 *
 * Listen only, for every model: a model says which frames to wait for, never what to ask the car. Standard OBD-II
 * PIDs (the generic fallback many cars would need) are questions sent on the bus, so they are not a model here.
 *
 * To add a model: a [CarModel] with its ids and a [CarDecoder] giving the panels' own field names (rpm, torque,
 * power, pedal, gear, speedShown, packV, batt, range, odo…; same units), add it to [CarModels.ALL], and the same
 * key with its decoder in the server's MODELOS (server/app/prex_salpicadero_fuentes.py). Fields a model cannot
 * give are simply missing: the panels already live with that.
 * */
interface CarModel {
    /** Stable key: stored in the settings and sent to PREX with the frames. */
    val key: String
    val name: String
    /** The years it is known (or believed) to cover, as said to the user. */
    val years: String
    /** Ids the OBD listens to (STN pass filters). */
    val obdIds: List<Int>
    /** Ids whose first byte says which group of values the frame carries; each group is kept apart. */
    val multiplexed: Set<Int>
    /** A plain ELM327 listens to one id at a time, in this order, over and over. */
    val elmRound: List<Int>
    /** Frames PrexPilot's panda may share (ids as the panda hears them, its own bus); empty if this car has none. */
    val pandaIds: Set<Int>
    /** OBD ids ignored while the panda is bringing fresh frames (it gives the same values, far more often). */
    val obdSkippedWithPanda: Set<Int>
    /** A fresh decoder for the OBD's frames (it keeps state between frames: cells, charge power…). */
    fun decoder(): CarDecoder
    /** A fresh decoder for the panda's frames: its bus is not the OBD's, so the same id may mean something else. */
    fun pandaDecoder(): CarDecoder
}

/** Raw frames → the panels' fields. */
interface CarDecoder {
    fun feed(id: Int, d: ByteArray): Map<String, Any?>
    /** With the frame's time (ms), for decoders that integrate over time (the trip counter). */
    fun feed(id: Int, d: ByteArray, tMs: Long): Map<String, Any?> = feed(id, d)
    fun reset()
}

/**
 * Tesla Model S / X with the old architecture (answer to the driver): a 2013 car is the one checked;
 * 2012–2016 almost certain (the ids are in opendbc's tesla_can.dbc), 2016–2021 probable, not checked; the 2021
 * «Palladium» refresh and the Model 3/Y use other messages. OVMS layouts on the powertrain bus (diagnostic
 * connector, the bus Scan My Tesla reads); the panda hears 0x106/0x116 on the chassis bus as 0x108/0x118.
 * */
object TeslaSLegacy : CarModel {
    override val key = "tesla-s-legacy"
    override val name = "Tesla Model S / X (2012–2021, antes del rediseño)"
    override val years = "2013 comprobado; el resto, sin comprobar"
    override val obdIds = listOf(0x102, 0x106, 0x116, 0x222, 0x256, 0x28C, 0x302, 0x306, 0x338, 0x5D8, 0x6F2)   // 0x106: rpm and torque
    override val multiplexed = setOf(0x6F2)
    /**Speed (0x256) and pack voltage/current (0x102) come round more often; rpm (0x106) every other turn, so the
     * FUEL turbine does not lag; the slow values come round less often for it.     */
    override val elmRound = listOf(
        0x106, 0x256, 0x106, 0x102, 0x106, 0x116, 0x106, 0x302, 0x106, 0x256, 0x106, 0x306,
        0x106, 0x338, 0x106, 0x102, 0x106, 0x256, 0x106, 0x28C, 0x106, 0x222, 0x106, 0x5D8,
        0x106, 0x256, 0x106, 0x116, 0x106, 0x6F2)
    /**
     * (PrexPilot 1.41): every chassis frame the dashboard uses ([ChassisCan.IDS]: motor, gear, speeds, steering,
     * lights, indicators, brake, regen, cruise, doors, 12 V, clock, signal bars, tyres, the car's GPS). While they
     * come, the OBD's motor (0x106), gear (0x116) and speedometer (0x256) are ignored; its battery, cells,
     * temperatures and range stay (the chassis has not those).
     *     */
    override val pandaIds: Set<Int> = ChassisCan.IDS
    override val obdSkippedWithPanda = setOf(0x106, 0x116, 0x256)
    override fun decoder(): CarDecoder = LocalCarData.Traccion()
    override fun pandaDecoder(): CarDecoder = ChassisCan()
}

object CarModels {
    val ALL: List<CarModel> = listOf(TeslaSLegacy)
    val DEFAULT: CarModel = TeslaSLegacy

    /** The model with [key], or the default for an unknown or missing one (an old setting, a removed model). */
    fun byKey(key: String?): CarModel = ALL.firstOrNull { it.key == key } ?: DEFAULT

    /** The car being read now: set from the settings when the OBD or the panda receiver starts. */
    @Volatile var current: CarModel = DEFAULT
        private set

    fun select(model: CarModel) {
        if (model === current) return
        current = model
        LocalCarData.clear()
    }
}
