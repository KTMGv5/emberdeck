package com.emberdeck.emu.model

import kotlin.math.abs
import kotlin.math.roundToInt

/** How often the screen should show a new picture, so that each frame of a game stays there for the same time. */
object ScreenRate {
    /** Consoles aren't at exactly 60, and a Game Boy is the furthest off. One repeated frame in a few seconds can't be seen. */
    private const val CLOSE = 0.01f

    /**
     * The highest of [rates] that shows every frame equally often at [fps], as the next picture then comes sooner after a
     * button. Null if there is none, or for 0, when the system may do as it likes.
     */
    fun pick(rates: Collection<Float>, fps: Float): Float? {
        if (fps < 1f) return null
        return rates.filter {
            val times = (it / fps).roundToInt()
            times >= 1 && abs(it / (fps * times) - 1f) <= CLOSE
        }.maxOrNull()
    }
}
