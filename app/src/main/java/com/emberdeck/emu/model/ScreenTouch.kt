package com.emberdeck.emu.model

/** Which finger touches the console's screen, when there may be several on the picture. */
class ScreenFinger {
    private var finger = NONE
    private var freeAt = 0L

    /**
     * The finger to follow after an event, or null if the screen isn't touched now. [down]: all fingers
     * on the glass, but for one that is just being lifted. Another one only takes over a moment later,
     * or the game would see one touch that jumps.
     */
    fun follow(down: List<Int>, time: Long): Int? {
        if (finger in down) return finger
        if (finger != NONE) {
            finger = NONE
            freeAt = time + PAUSE_MS
        }
        if (down.isEmpty()) freeAt = 0
        if (down.isEmpty() || time < freeAt) return null
        finger = down.first()
        return finger
    }

    private companion object {
        const val NONE = -1
        const val PAUSE_MS = 50L // three frames
    }
}

/** Where on the game's picture something shown at a place is. Both from 0 to 1. */
object PictureCurve {
    /** The CRT filter bends the picture like the glass of a TV. The same sum as in its shader. */
    fun crt(x: Float, y: Float): Pair<Float, Float> {
        val cx = x * 2 - 1
        val cy = y * 2 - 1
        return (cx * (1 + cy * cy * 0.022f) * 0.5f + 0.5f) to (cy * (1 + cx * cx * 0.034f) * 0.5f + 0.5f)
    }
}
