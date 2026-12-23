package com.emberdeck.emu.model

/**
 * Where the game's picture and the console body around it go, so that the two always touch.
 * Upright the body rises to just under the picture. Sideways it fills the space on both sides of it.
 */
class DeviceLayout(
    val width: Int,
    val height: Int,
    aspect: Float,
    /** Kept free above the picture when upright, for the camera and the quick buttons. */
    top: Int,
    /** Between the picture and the body when upright. */
    private val gap: Int,
    twoScreens: Boolean
) {
    val portrait = height > width

    /** Where the body starts when upright, or the full height. */
    val shellTop: Int
    val pictureLeft: Int
    val pictureTop: Int
    val pictureWidth: Int
    val pictureHeight: Int

    init {
        if (portrait) {
            // Two stacked screens need the extra room, and thumbs need the rest
            val lowest = height * (if (twoScreens) 0.62f else 0.56f)
            val ideal = top + width / aspect + gap
            shellTop = ideal.coerceIn(height * HIGHEST, lowest).toInt()
        } else {
            shellTop = height
        }
        val areaTop = if (portrait) top else 0
        val areaHeight = (if (portrait) shellTop - gap - top else height).coerceAtLeast(1)
        val full = areaHeight * aspect
        pictureWidth = if (full <= width) full.toInt() else width
        pictureHeight = if (full <= width) areaHeight else (width / aspect).toInt()
        pictureLeft = (width - pictureWidth) / 2
        pictureTop = areaTop + (areaHeight - pictureHeight) / 2
    }

    /** How much of the bottom the picture may not use when upright. */
    val bottomInset get() = height - shellTop + gap

    /** Free on each side of the picture when sideways. */
    val side get() = if (portrait) 0 else pictureLeft

    /**
     * How much the controls must shrink to fit beside the picture if they need [need] pixels,
     * or 0 if there is no room for them, and they have to float over the picture.
     */
    fun gripScale(need: Float): Float {
        val scale = (side / need).coerceAtMost(1f)
        return if (scale >= SMALLEST) scale else 0f
    }

    /**
     * The middle of controls [half] wide to each side, in the left grip. For the right one, mirror
     * the result. They stay near the edge, where thumbs are, and clear of a camera [cutout] if they can.
     */
    fun gripCenter(half: Float, cutout: Int): Float {
        val middle = (cutout + side) / 2f
        val reach = maxOf(width * 0.115f, cutout + half)
        return minOf(middle, reach).coerceIn(half, maxOf(half, side - half))
    }

    companion object {
        private const val HIGHEST = 0.46f
        private const val SMALLEST = 0.78f
    }
}
