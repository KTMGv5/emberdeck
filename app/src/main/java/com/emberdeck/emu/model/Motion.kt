package com.emberdeck.emu.model

/**
 * How the phone moves, as each console's core wants to know it. The phone says it in its own axes:
 * x to the right, y to the top and z out of the screen, with +1 g on the one that points up at rest.
 */
object Motion {
    /** [v] by the way the screen is turned, in quarter turns like Display.getRotation. */
    fun onScreen(v: FloatArray, turns: Int): FloatArray = when (turns) {
        1 -> floatArrayOf(-v[1], v[0], v[2])
        2 -> floatArrayOf(-v[0], -v[1], v[2])
        3 -> floatArrayOf(v[1], -v[0], v[2])
        else -> v.copyOf()
    }

    /** Acceleration in g. */
    fun acceleration(system: ConsoleSystem, sideways: Boolean, v: FloatArray): FloatArray = when (system) {
        ConsoleSystem.WII -> remote(v, sideways)
        // The way things fall instead of what holds them up. On a 3DS, y comes out of the lower screen.
        ConsoleSystem.N3DS -> floatArrayOf(v[0], -v[2], -v[1])
        else -> floatArrayOf(-v[0], -v[1], -v[2])
    }

    /** Turning, in radians a second. */
    fun turning(system: ConsoleSystem, sideways: Boolean, v: FloatArray): FloatArray = when (system) {
        ConsoleSystem.WII -> remote(v, sideways)
        ConsoleSystem.N3DS -> floatArrayOf(-v[0], v[2], v[1])
        else -> v.copyOf()
    }

    /**
     * The top of the screen is the front of the Wii Remote, or its left edge if the remote is held [sideways].
     * A remote's x goes to its left, y to its back and z up.
     */
    private fun remote(v: FloatArray, sideways: Boolean) =
        if (sideways) floatArrayOf(-v[1], v[0], v[2]) else floatArrayOf(-v[0], -v[1], v[2])
}
