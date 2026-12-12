package com.deskdeck.app.net

/**
 * Network speed between this phone and the PC in bytes per second, with one and with four parallel connections
 * each way. Measured with generated data that neither side saves, so storage speed doesn't count. 0 = not measured.
 */
data class SpeedResult(
    val up1: Double = 0.0,
    val up4: Double = 0.0,
    val down1: Double = 0.0,
    val down4: Double = 0.0,
    /** When it was measured (wall clock, ms). */
    val atMs: Long = 0,
) {
    /** Connections to use for sending files: four only if they were clearly faster. */
    val upLanes get() = best(up1, up4)
    val downLanes get() = best(down1, down4)
    val complete get() = up1 > 0 && up4 > 0 && down1 > 0 && down4 > 0

    companion object {
        /** Four connections cost more CPU and battery, so they have to win by a few percent. */
        fun best(one: Double, four: Double) = if (four > one * 1.03) 4 else 1
    }
}

/** Keeps the last complete speed test, so later transfers use whatever was fastest. */
interface SpeedStore {
    fun load(): SpeedResult?
    fun save(r: SpeedResult)

    class Memory : SpeedStore {
        @Volatile private var r: SpeedResult? = null
        override fun load() = r
        override fun save(r: SpeedResult) { this.r = r }
    }
}

/** The speed test as the Files screen shows it. */
data class SpeedTestState(
    val running: Boolean = false,
    /** What is being measured right now, e.g. "Phone → PC, 4 connections". */
    val step: String? = null,
    /** Speed of the current step so far, bytes per second. */
    val live: Double = 0.0,
    /** Results so far (while running) or the last complete result. */
    val result: SpeedResult? = null,
    val error: String? = null,
)
