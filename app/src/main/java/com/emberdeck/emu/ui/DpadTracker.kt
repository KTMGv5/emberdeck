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
    /** Never two directions at once, for games in which a diagonal only gets in the way. */
    var fourWay = false

    /** From -1 (left, up) to 1 (right, down). */
    var x = 0
        private set
    var y = 0
        private set

    private var centerX = 0f
    private var centerY = 0f
    private var leash = 0f
    private var dead = 0f
    private var back = 0f

    /** The furthest the finger has been in the direction it presses, for each axis. */
    private var farX = 0f
    private var besideX = 0f
    private var farY = 0f
    private var besideY = 0f

    fun press(fingerX: Float, fingerY: Float, padX: Float, padY: Float, reach: Float) {
        x = 0
        y = 0
        centerX = padX
        centerY = padY
        leash = reach * LEASH
        dead = reach * DEAD
        back = reach * BACK
        move(fingerX, fingerY)
    }

    fun move(fingerX: Float, fingerY: Float) {
        if (turnedBack(fingerX, fingerY)) return
        val dx = fingerX - centerX
        val dy = fingerY - centerY
        val dist = hypot(dx, dy)
        if (dist < dead) return // too close to tell, so the last direction stays
        if (fourWay) {
            // The way it goes already is a little easier to keep
            val across = if (x != 0) abs(dx) * STAY >= abs(dy) else if (y != 0) abs(dx) > abs(dy) * STAY else abs(dx) >= abs(dy)
            set(if (!across) 0 else if (dx < 0) -1 else 1, if (across) 0 else if (dy < 0) -1 else 1, fingerX, fingerY)
        } else {
            val second = if ((x == 0) != (y == 0)) SECOND else DIAGONAL
            val needX = if (x == 0) second else DIAGONAL
            val needY = if (y == 0) second else DIAGONAL
            set(if (abs(dx) > dist * needX) (if (dx < 0) -1 else 1) else 0, if (abs(dy) > dist * needY) (if (dy < 0) -1 else 1) else 0, fingerX, fingerY)
        }
        if (dist > leash) {
            centerX = fingerX - dx / dist * leash
            centerY = fingerY - dy / dist * leash
        }
    }

    /**
     * A thumb that goes back the way it came wants the opposite direction at once. It moves in an
     * arc, so without this it would press up or down for a moment on its way from left to right.
     */
    private fun turnedBack(fingerX: Float, fingerY: Float): Boolean {
        val wayX = (farX - fingerX) * x
        val wayY = (farY - fingerY) * y
        if (x != 0 && wayX > back && wayX > abs(fingerY - besideX) * MOSTLY) {
            centerX = fingerX + x * leash
            centerY = fingerY
            set(-x, 0, fingerX, fingerY)
            return true
        }
        if (y != 0 && wayY > back && wayY > abs(fingerX - besideY) * MOSTLY) {
            centerX = fingerX
            centerY = fingerY + y * leash
            set(0, -y, fingerX, fingerY)
            return true
        }
        return false
    }

    private fun set(newX: Int, newY: Int, fingerX: Float, fingerY: Float) {
        if (newX != x || (fingerX - farX) * newX >= 0) {
            farX = fingerX
            besideX = fingerY
        }
        if (newY != y || (fingerY - farY) * newY >= 0) {
            farY = fingerY
            besideY = fingerX
        }
        x = newX
        y = newY
    }

    fun release() {
        x = 0
        y = 0
    }

    companion object {
        /** Parts of the pad's reach. */
        private const val LEASH = 0.33f
        private const val DEAD = 0.12f
        private const val BACK = 0.20f

        /** sin(30 degrees): between two arms both are pressed, but a bit less readily than one. */
        private const val DIAGONAL = 0.50f

        /** sin(36 degrees): with one pressed, a sloppy movement along it doesn't add the other. */
        private const val SECOND = 0.59f
        private const val STAY = 1.35f
        private const val MOSTLY = 1.2f
    }
}
