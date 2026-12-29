package com.emberdeck.emu.model

/** The lights in the hinge of the DS and 3DS, which do what the game makes them do. */
class ConsoleLights(private val system: ConsoleSystem) {
    private var traffic = 0
    private var busyUntil = 0L

    /**
     * The colors from left to right, or 0 for a light that is dark now. [core] has what
     * NativeEmulator.nativeLights returns, and [charging] is whether the phone charges.
     */
    fun colors(core: IntArray, now: Long, charging: Boolean): List<Int> = if (system == ConsoleSystem.N3DS) {
        if (core[1] != traffic) {
            traffic = core[1]
            busyUntil = now + BUSY_MS
        }
        // The wireless light flickers as long as something is sent or received, and is dark otherwise
        listOf(BLUE, if (now < busyUntil && !blinksOff(now, FLICKER_MS)) ORANGE else 0, notification(core[2]))
    } else {
        // DS games make the power light blink fast while they use wireless
        val dark = when (core[0]) {
            1 -> blinksOff(now, SLOW_MS)
            3 -> blinksOff(now, FAST_MS)
            else -> false
        }
        listOf(if (dark) 0 else GREEN, if (charging) ORANGE else 0) // the second one is the charging light
    }

    private fun blinksOff(now: Long, half: Long) = now / half % 2 == 1L

    /** The console dims this light with its color, but a dark brown would look like no light at all. */
    private fun notification(rgb: Int): Int {
        val parts = listOf(16, 8, 0).map { rgb shr it and 0xFF }
        val most = parts.max()
        if (most < 8) return 0
        return parts.fold(most.coerceIn(90, 255)) { all, part -> all shl 8 or part * 255 / most }
    }

    companion object {
        const val GREEN = 0xFF60E278.toInt()
        const val ORANGE = 0xFFFFA83E.toInt()
        const val BLUE = 0xFF4FA8FF.toInt()
        private const val FAST_MS = 250L
        private const val SLOW_MS = 1000L
        private const val FLICKER_MS = 160L
        private const val BUSY_MS = 700L

        /** Before a game says anything. */
        fun steady(system: ConsoleSystem) = ConsoleLights(system).colors(IntArray(3), 0, false)
    }
}
