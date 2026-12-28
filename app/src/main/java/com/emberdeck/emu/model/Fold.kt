package com.emberdeck.emu.model

import kotlin.math.abs

/** A handheld that folds: two screens above each other with a hinge between them. Sizes are in its own pixels. */
enum class Fold(
    private val topWidth: Int, private val topHeight: Int,
    private val bottomWidth: Int, private val bottomHeight: Int,
    /** What the core leaves empty between the screens, for the hinge. */
    val gap: Int, val gapOption: String
) {
    DS(256, 192, 256, 192, 40, "melonds_screen_gap"),
    N3DS(400, 240, 320, 240, 46, "citra_screen_gap");

    class Box(val left: Float, val top: Float, val right: Float, val bottom: Float)

    private val height get() = topHeight + gap + bottomHeight

    val aspect get() = topWidth.toFloat() / height

    /** How much of the picture the top screen takes. */
    val topShare get() = topHeight.toFloat() / height

    /** Where both screens are in a picture of that size. */
    fun screens(left: Float, top: Float, width: Float, height: Float): List<Box> {
        val scale = height / this.height
        val middle = left + width / 2
        val half = bottomWidth * scale / 2
        return listOf(
            Box(left, top, left + width, top + topHeight * scale),
            Box(middle - half, top + height - bottomHeight * scale, middle + half, top + height)
        )
    }

    companion object {
        /** By the picture's shape, as players can arrange the screens in other ways too, and not every core knows the gap. */
        fun of(aspect: Float): Fold? = entries.firstOrNull { abs(aspect / it.aspect - 1) < 0.01f }
    }
}
