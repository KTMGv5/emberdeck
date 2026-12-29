package com.emberdeck.emu.model

import kotlin.math.abs

/**
 * Tells a phone that was turned to be held the other way from one that is swung or used as a steering
 * wheel: it stays still on its side for a moment.
 */
class TurnWatch {
    private var still: FloatArray? = null
    private var since = 0L

    /** [v]: what the phone feels in g, with x to the right of the picture and y to its top. True while the picture should turn. */
    fun wantsTurn(v: FloatArray, now: Long): Boolean {
        val before = still
        if (before == null || v.indices.any { abs(v[it] - before[it]) > MOVED }) {
            still = v.copyOf()
            since = now
            return false
        }
        // Upside down doesn't count, as that is an arm hanging down
        return abs(v[0]) > ON_ITS_SIDE && now - since >= WAIT_MS
    }

    private companion object {
        const val MOVED = 0.15f
        const val ON_ITS_SIDE = 0.85f
        const val WAIT_MS = 700L
    }
}
