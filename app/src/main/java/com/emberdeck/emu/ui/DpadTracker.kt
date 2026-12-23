package com.emberdeck.emu.ui

import kotlin.math.abs
import kotlin.math.hypot

/**
 * Turns one finger on the D-pad into directions, the way a thumb rolls over a real one. Once on the
 * pad the finger counts until it lifts, however far it goes. The point directions are measured from
 * trails behind the finger on a short leash, so a small roll is enough to turn, and there is no
 * moment in between at which nothing is pressed.
 */
class DpadTracker {
    /** From -1 (left, up) to 1 (right, down). */
    var x = 0
        private set
    var y = 0
        private set

    private var centerX = 0f
    private var centerY = 0f
    private var leash = 0f
    private var dead = 0f

    fun press(fingerX: Float, fingerY: Float, padX: Float, padY: Float, reach: Float) {
        x = 0
        y = 0
        centerX = padX
        centerY = padY
        leash = reach * LEASH
        dead = reach * DEAD
        move(fingerX, fingerY)
    }

    fun move(fingerX: Float, fingerY: Float) {
        val dx = fingerX - centerX
        val dy = fingerY - centerY
        val dist = hypot(dx, dy)
        if (dist < dead) return // too close to tell, so the last direction stays
        x = if (abs(dx) > dist * DIAGONAL) (if (dx < 0) -1 else 1) else 0
        y = if (abs(dy) > dist * DIAGONAL) (if (dy < 0) -1 else 1) else 0
        if (dist > leash) {
            centerX = fingerX - dx / dist * leash
            centerY = fingerY - dy / dist * leash
        }
    }

    fun release() {
        x = 0
        y = 0
    }

    companion object {
        /** Parts of the pad's reach. */
        private const val LEASH = 0.33f
        private const val DEAD = 0.12f

        /** sin(30 degrees): between two arms both are pressed, but a bit less readily than one. */
        private const val DIAGONAL = 0.50f
    }
}
