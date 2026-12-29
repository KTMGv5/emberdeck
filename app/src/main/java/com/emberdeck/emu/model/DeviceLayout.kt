package com.emberdeck.emu.model

/**
 * Where the game's picture goes on a screen that is drawn as one whole console. The picture sits
 * behind a pane of glass with the body all around it, and the controls are below it when upright and
 * on both sides of it when sideways.
 */
class DeviceLayout(
    val width: Int,
    val height: Int,
    aspect: Float,
    /** Kept free above the glass when upright, for the camera and the quick buttons. */
    top: Int,
    /** Between the glass and the controls when upright. */
    gap: Int,
    twoScreens: Boolean,
    /** What the controls need below two stacked screens. The rest of a tall phone goes to the picture. */
    controls: Int = Int.MAX_VALUE,
    /** Sideways, whether the body goes around the picture. Without it the picture is as big as it can be. */
    wrap: Boolean = true
) {
    val portrait = height > width

    /** How far the glass reaches past the picture, and how much further below it, for a name. */
    val rim: Int
    val strip: Int

    /** Where the part with the controls starts when upright, or the full height. */
    val shellTop: Int
    val pictureLeft: Int
    val pictureTop: Int
    val pictureWidth: Int
    val pictureHeight: Int

    init {
        if (portrait) {
            // Two stacked screens need all the room there is
            rim = (width * (if (twoScreens) 0.012f else 0.022f)).toInt()
            strip = if (twoScreens) 0 else (width * 0.05f).toInt()
            val body = (width * (if (twoScreens) 0.012f else 0.022f)).toInt()
            val lowest = if (twoScreens) (height - controls).coerceIn((height * 0.62f).toInt(), (height * 0.70f).toInt()) else (height * 0.56f).toInt()
            val around = top + 2 * rim + strip + gap
            val fullWidth = width - 2 * (rim + body)
            val room = (lowest - around).coerceAtLeast(1)
            pictureHeight = minOf(fullWidth / aspect, room.toFloat()).toInt().coerceAtLeast(1)
            pictureWidth = minOf(fullWidth, (pictureHeight * aspect).toInt())
            val ideal = around + pictureHeight
            shellTop = maxOf(ideal, (height * HIGHEST).toInt())
            pictureTop = top + rim + (shellTop - ideal) / 2
        } else {
            rim = if (wrap) (height * 0.018f).toInt() else 0
            strip = 0
            val margin = if (wrap) rim + (height * 0.022f).toInt() else 0
            val room = height - 2 * margin
            val fits = room * aspect <= width
            pictureHeight = if (fits) room else (width / aspect).toInt()
            pictureWidth = if (fits) (room * aspect).toInt() else width
            shellTop = height
            pictureTop = (height - pictureHeight) / 2
        }
        pictureLeft = (width - pictureWidth) / 2
    }

    /** What the picture may not use of the top and bottom of the screen. */
    val topInset get() = pictureTop
    val bottomInset get() = height - pictureTop - pictureHeight

    /** Free on each side of the glass when sideways. */
    val side get() = if (portrait) 0 else (pictureLeft - rim).coerceAtLeast(0)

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
