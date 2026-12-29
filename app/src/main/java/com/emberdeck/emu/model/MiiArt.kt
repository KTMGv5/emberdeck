package com.emberdeck.emu.model

import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.max
import kotlin.math.sin
import com.emberdeck.emu.model.MiiPart.*

/** A filled outline, or a line of the given [width]. Points are x, y, x, y… */
class MiiShape(val points: FloatArray, val color: Int, val width: Float = 0f)

/**
 * Draws Miis from shapes of our own, as the console's are Nintendo's. So hairstyle 20 here isn't the
 * console's hairstyle 20. The colors, sizes and places mean what they do there.
 */
object MiiArt {
    /** The picture is this large. The head takes the upper [HEAD]. */
    const val WIDTH = 100f
    const val HEIGHT = 150f
    const val HEAD = 92f

    val SKINS = colors(0xFFD3AD, 0xFFB66B, 0xDE7942, 0xFFAA8C, 0xAD5129, 0x632C18)
    val HAIRS = colors(0x1E1A18, 0x402010, 0x5C180A, 0x7C3A14, 0x787880, 0x4E3E10, 0x885818, 0xD0A04A)
    val EYES = colors(0x1A1A1A, 0x6C7070, 0x663C2C, 0x606030, 0x4654A8, 0x387058)
    val MOUTHS = colors(0xD85224, 0xB82014, 0xE05060, 0xE88A50, 0x2A2020)
    val GLASSES_COLORS = colors(0x181818, 0x603810, 0xA81410, 0x203068, 0xA86000, 0x787068)
    val SHIRTS = colors(0xD21E14, 0xFF6E19, 0xFFD820, 0x78D220, 0x007830, 0x0A48B4, 0x3CAADE, 0xF55A7D, 0x7328AD, 0x483818, 0xE0E0E0, 0x181814)
    private const val WHITE = 0xFFFFFFFF.toInt()
    private const val CX = 50f
    private const val EAR_Y = 49f

    private fun colors(vararg rgb: Int) = rgb.map { it or (0xFF shl 24) }

    /** From back to front. */
    fun draw(mii: Mii, body: Boolean = true): List<MiiShape> = Drawing(mii).run {
        backHair()
        if (body) body()
        head()
        beard()
        makeup()
        wrinkles()
        mouth()
        nose()
        mustache()
        eyes()
        mole()
        frontHair()
        brows()
        glasses()
        out
    }

    /** Half the width at the cheeks and the jaw, that of the chin, and where the chin is. */
    private val FACES = listOf(
        listOf(30f, 26f, 12f, 80f), listOf(30f, 22f, 8f, 82f), listOf(32f, 29f, 16f, 79f), listOf(29f, 24f, 11f, 85f),
        listOf(31f, 20f, 5f, 83f), listOf(33f, 31f, 14f, 77f), listOf(28f, 27f, 18f, 83f), listOf(30f, 24f, 15f, 81f),
        listOf(34f, 28f, 10f, 80f), listOf(29f, 28f, 20f, 81f), listOf(32f, 23f, 9f, 79f), listOf(31f, 31f, 21f, 83f)
    )

    private class Drawing(private val mii: Mii) {
        val out = mutableListOf<MiiShape>()
        private val face = FACES[mii.of(FACE)]
        private val cheek = face[0]
        private val chin = face[3]
        private val skin = SKINS[mii.of(SKIN)]
        private val hair = HAIRS[mii.of(HAIR_COLOR)]
        private val fringe = mii.of(HAIR) % 12
        private val back = mii.of(HAIR) / 12
        private val flip = if (mii[HAIR_FLIP] == 1) -1f else 1f

        /** Broken Miis from a file are still drawn, with the nearest part there is. */
        private fun Mii.of(part: MiiPart) = this[part].coerceIn(part.min, part.max)

        private fun fill(color: Int, points: FloatArray) { out += MiiShape(points, color) }
        private fun line(color: Int, width: Float, points: FloatArray) { out += MiiShape(points, color, width) }

        fun body() {
            val wide = 0.72f + 0.56f * mii.of(MiiPart.WIDTH) / 127f
            val tall = 0.74f + 0.4f * mii.of(MiiPart.HEIGHT) / 127f
            val shirt = SHIRTS[mii.of(COLOR)]
            val top = 80f
            val hip = top + 38f * tall
            val foot = hip + 22f * tall
            val pants = 0xFF45454F.toInt()
            for (side in SIDES) {
                fill(pants, smooth(CX + side * 1f, hip - 6, CX + side * 13f * wide, hip - 6, CX + side * 12f * wide, foot, CX + side * 3f, foot))
                // Arm and hand
                line(dark(shirt, 0.88f), 8.5f * wide, smooth(CX + side * 13f * wide, top + 9, CX + side * 20f * wide, top + 18f * tall, CX + side * 22f * wide, top + 28f * tall, open = true))
                fill(skin, ellipse(CX + side * 22.5f * wide, top + 31f * tall, 4.6f * wide, 4.6f * wide))
            }
            fill(shirt, smooth(CX - 9 * wide, top, CX + 9 * wide, top, CX + 15 * wide, top + 8, CX + 15.5f * wide, hip - 4, CX + 13 * wide, hip, CX - 13 * wide, hip, CX - 15.5f * wide, hip - 4, CX - 15 * wide, top + 8))
        }

        fun head() {
            for (side in SIDES) {
                fill(skin, ellipse(CX + side * (cheek + 1.5f), EAR_Y + 2, 5f, 7f))
                line(dark(skin, 0.8f), 0.9f, smooth(CX + side * (cheek + 3), EAR_Y - 1, CX + side * (cheek + 4.4f), EAR_Y + 2, CX + side * (cheek + 2.5f), EAR_Y + 5, open = true))
            }
            fill(skin, outline())
        }

        private fun outline(): FloatArray {
            val (cheek, jaw, chinWidth, chin) = face
            return smooth(
                CX, 13f, CX + cheek * 0.66f, 19f, CX + cheek * 0.97f, 34f, CX + cheek, 50f, CX + jaw, chin - 15, CX + chinWidth, chin - 2.5f, CX, chin,
                CX - chinWidth, chin - 2.5f, CX - jaw, chin - 15, CX - cheek, 50f, CX - cheek * 0.97f, 34f, CX - cheek * 0.66f, 19f
            )
        }

        fun backHair() {
            val w = cheek
            val shade = dark(hair, 0.82f)
            when (back) {
                2 -> fill(shade, round(w + 5, 11f, 66f))
                3 -> fill(shade, round(w + 9, 9f, 76f))
                4 -> fill(shade, round(w + 9, 9f, 104f))
                5 -> {
                    fill(shade, round(w + 8, 9f, 92f))
                    for (side in SIDES) for (i in 0..5) fill(shade, ellipse(CX + side * (w + 6), 48f + i * 10, 8f, 7f))
                }
                6 -> fill(shade, mirrored(CX + 10, 10f, CX + 38, 8f, CX + 50, 30f, CX + 42, 66f, CX + 40, 40f, CX + 24, 22f))
                7 -> for (side in SIDES) {
                    fill(shade, smooth(CX + side * (w - 2), 38f, CX + side * (w + 13), 38f, CX + side * (w + 17), 58f, CX + side * (w + 11), 84f, CX + side * (w + 6), 60f))
                }
                8 -> fill(shade, ellipse(CX, 7f, 13f, 9f))
                9 -> for (i in 0..16) {
                    val turn = PI * (0.9 + 1.2 * i / 16 + 0.05)
                    fill(shade, ellipse(CX + (w + 6) * cos(turn).toFloat(), 38f + 29 * sin(turn).toFloat(), 10f, 10f))
                }
                10 -> fill(shade, burst(w + 14))
            }
        }

        /** The fringes, from the right ear to the left: how far out, and how low. */
        fun frontHair() {
            if (back == 0 && fringe == 0) return
            if (back == 0 && fringe == 9) return // only its shadow, under the brows
            val edge: List<Pair<Float, Float>> = when (fringe) {
                0 -> listOf(.93f to 30f, .7f to 32f, .35f to 32f, 0f to 32f, -.35f to 32f, -.7f to 32f, -.93f to 30f)
                1 -> listOf(.93f to 38f, .75f to 27f, .3f to 22f, -.2f to 27f, -.6f to 34f, -.93f to 40f)
                2 -> listOf(.93f to 38f, .82f to 27f, .5f to 22f, 0f to 20f, -.5f to 22f, -.82f to 27f, -.93f to 38f)
                3 -> listOf(.95f to 42f, .7f to 32f, .3f to 24f, 0f to 17f, -.3f to 24f, -.7f to 32f, -.95f to 42f)
                4 -> listOf(.95f to 40f, .8f to 23f, .4f to 18f, 0f to 22f, -.4f to 18f, -.8f to 23f, -.95f to 40f)
                5 -> listOf(.95f to 40f, .75f to 25f, .6f to 35f, .4f to 24f, .2f to 36f, 0f to 24f, -.2f to 36f, -.4f to 24f, -.6f to 35f, -.75f to 25f, -.95f to 40f)
                6 -> listOf(.95f to 40f, .75f to 30f, .5f to 33f, .25f to 28f, 0f to 33f, -.25f to 28f, -.5f to 33f, -.75f to 30f, -.95f to 40f)
                7 -> listOf(.95f to 38f, .7f to 22f, .2f to 25f, -.4f to 33f, -.8f to 44f, -.98f to 50f)
                8 -> listOf(.95f to 36f, .6f to 20f, .1f to 30f, -.4f to 42f, -.85f to 58f, -1.04f to 64f)
                9 -> listOf(.95f to 36f, .8f to 24f, .4f to 21f, 0f to 20.5f, -.4f to 21f, -.8f to 24f, -.95f to 36f)
                10 -> listOf(.95f to 38f, .6f to 28f, 0f to 26f, -.6f to 28f, -.95f to 38f)
                else -> listOf(.95f to 44f, .7f to 29f, .45f to 37f, .2f to 27f, -.05f to 37f, -.3f to 27f, -.55f to 38f, -.75f to 30f, -.95f to 44f)
            }
            val lift = if (back == 1 || back == 0) 0f else 2f
            val w = cheek + 2
            val low = if (back in 2..5) 58f else 46f
            val outer = listOf(-w to low, -w - .6f to 34f, -w * .72f to 14f - lift, 0f to 7.5f - lift, w * .72f to 14f - lift, w + .6f to 34f, w to low)
            val sharp = fringe == 5 || fringe == 11
            val top = smooth(*outer.flatMap { listOf(CX + flip * it.first, it.second) }.toFloatArray(), open = true)
            val hem = edge.flatMap { listOf(CX + flip * it.first * cheek, it.second) }.toFloatArray()
            val curls = fringe == 10
            fill(hair, top + if (sharp) hem else smooth(*hem, open = true))
            if (curls) for (i in 0..6) fill(hair, ellipse(CX + (i - 3) * cheek * .3f, 25f + abs(i - 3) * 1.5f, 6.2f, 6.2f))
            if (back == 10) fill(hair, mirrored(CX - 14, 14f, CX - 12, -2f, CX - 4, 6f, CX, -6f, CX + 5, 5f, CX + 13, -1f, CX + 14, 14f, sharp = true))
            if (back == 6) fill(dark(hair, .7f), ellipse(CX + flip * 24, 13f, 4f, 4f))
            if (back == 7) for (side in SIDES) fill(dark(hair, .7f), ellipse(CX + side * (w + 1), 40f, 3.4f, 4f))
            // A soft shine, so that it doesn't look like a hat
            line(light(hair, .22f), 1.8f, smooth(CX - flip * w * .62f, 20f, CX - flip * w * .36f, 14.5f, CX - flip * w * .08f, 12.5f, open = true))
        }

        fun eyes() {
            val kind = mii.of(EYE)
            val size = (1 + .4f * mii.of(EYE_SIZE)) / 2.6f
            val high = size * (.64f + .12f * mii.of(EYE_STRETCH))
            val color = EYES[mii.of(EYE_COLOR)]
            val ink = 0xFF1C1618.toInt()
            for (side in SIDES) {
                val place = Place(CX + side * (7.5f + 2.3f * mii.of(EYE_X)), 28 + 1.5f * mii.of(EYE_Y), side * size, high, (mii.of(EYE_TURN) - 4) * -STEP * side)
                val shape = kind % 10
                val extra = kind / 10
                val (rx, ry) = EYE_SIZES[shape]
                when (shape) {
                    5, 6 -> { // smiling, asleep
                        val bend = if (shape == 5) -4f else 4f
                        line(ink, 1.8f * size, place.at(smooth(-rx, -bend / 2, 0f, bend / 2, rx, -bend / 2, open = true)))
                    }
                    9 -> line(ink, 1.8f * size, place.at(floatArrayOf(-rx, 0f, rx, 0f)))
                    4 -> fill(color, place.at(ellipse(0f, 0f, rx, ry)))
                    else -> {
                        val lid = when (shape) { 3 -> -.25f; 7 -> -.7f; else -> -1f } * ry
                        val slant = when (shape) { 7 -> 1.6f; 8 -> -.6f; else -> 0f }
                        val white = smooth(-rx, slant, -rx * .6f, lid * .86f, 0f, lid, rx * .6f, lid * .86f - slant * .5f, rx, -slant, rx * .6f, ry * .86f, 0f, ry, -rx * .6f, ry * .86f)
                        fill(WHITE, place.at(white))
                        val iris = minOf(ry - .3f, rx * .72f)
                        val middle = max(lid + iris * .9f, 0f)
                        fill(color, place.at(clipTop(ellipse(-.4f, middle, iris * .92f, iris), lid * .93f)))
                        fill(ink, place.at(clipTop(ellipse(-.4f, middle, iris * .5f, iris * .55f), lid * .93f)))
                        fill(WHITE, place.at(ellipse(iris * .2f, max(middle - iris * .4f, lid + iris * .35f), iris * .24f, iris * .24f)))
                        line(ink, 1.4f * size, place.at(smooth(-rx, slant, -rx * .6f, lid * .86f, 0f, lid, rx * .6f, lid * .86f - slant * .5f, rx, -slant, open = true)))
                    }
                }
                val top = if (shape == 9 || shape == 6) 0f else -ry * (if (shape == 3) .3f else .8f)
                when (extra) {
                    1 -> line(ink, 2.6f * size, place.at(smooth(-rx, top * .4f, 0f, top * 1.2f, rx, top * .4f, open = true)))
                    2 -> line(ink, 1.3f * size, place.at(floatArrayOf(rx * .8f, top * .6f, rx * 1.45f, top * 1.1f)))
                    3 -> for ((x, y) in listOf(.5f to 1f, .8f to .8f, 1f to .4f)) {
                        line(ink, 1f * size, place.at(floatArrayOf(rx * x, top * y, rx * (x + .4f), top * y - 1.8f)))
                    }
                    4 -> line(dark(skin, .72f), .9f * size, place.at(smooth(-rx * .7f, ry + 1.4f, 0f, ry + 2.4f, rx * .7f, ry + 1.4f, open = true)))
                    5 -> line(dark(skin, .72f), .9f * size, place.at(smooth(-rx * .8f, top - 2.2f, 0f, top - 3.4f, rx * .8f, top - 2.2f, open = true)))
                }
            }
        }

        fun brows() {
            val kind = mii.of(BROW)
            val size = (1 + .4f * mii.of(BROW_SIZE)) / 2.6f
            val high = size * (.64f + .12f * mii.of(BROW_STRETCH))
            val thick = listOf(2.2f, 1.3f, 3.2f, 4.4f)[kind / 6]
            val color = HAIRS[mii.of(BROW_COLOR)]
            for (side in SIDES) {
                val place = Place(CX + side * (7.5f + 2.3f * mii.of(BROW_X)), 22 + 1.5f * mii.of(BROW_Y), side * size, high, (mii.of(BROW_TURN) - 6) * -STEP * side)
                val points = when (kind % 6) {
                    0 -> smooth(-6f, 1f, 0f, -.8f, 6f, .6f, open = true)
                    1 -> smooth(-6f, .2f, 1f, -2.2f, 6f, 2f, open = true)
                    2 -> floatArrayOf(-6f, .6f, 2.5f, -2f, 6f, 1.6f)
                    3 -> floatArrayOf(-6f, 0f, 6f, 0f)
                    4 -> smooth(-6f, 1.6f, -2f, -.6f, 2f, .4f, 6f, -2f, open = true)
                    else -> smooth(-3.4f, .4f, 0f, -.6f, 3.4f, .4f, open = true)
                }
                line(color, thick * high, place.at(points))
            }
        }

        fun nose() {
            val kind = mii.of(NOSE)
            val size = (1 + .4f * mii.of(NOSE_SIZE)) / 2.6f * listOf(1f, .75f, 1.3f)[kind / 6]
            val place = Place(CX, 42 + 1.5f * mii.of(NOSE_Y), size, size, 0f)
            val shade = dark(skin, .76f)
            when (kind % 6) {
                0 -> line(shade, 1.2f, place.at(smooth(-3f, 0f, 0f, 2f, 3f, 0f, open = true)))
                1 -> {
                    fill(dark(skin, .9f), place.at(ellipse(0f, 0f, 3.6f, 3f)))
                    fill(light(skin, .25f), place.at(ellipse(-.9f, -1f, 1.3f, 1f)))
                }
                2 -> line(shade, 1.2f, place.at(smooth(-1f, -7f, 2.6f, 0f, 0f, 2f, -2f, 1.4f, open = true)))
                3 -> for (side in SIDES) fill(shade, place.at(ellipse(side * 1.7f, 0f, .9f, .8f)))
                4 -> fill(dark(skin, .88f), place.at(smooth(0f, -7f, 3.8f, 1.6f, 0f, 2.6f, -3.8f, 1.6f)))
                5 -> {
                    fill(dark(skin, .9f), place.at(ellipse(0f, 0f, 3f, 2.8f)))
                    for (side in SIDES) line(shade, 1f, place.at(smooth(side * 3f, -1.8f, side * 4.6f, .4f, side * 2.6f, 1.8f, open = true)))
                }
            }
        }

        fun mouth() {
            val kind = mii.of(MOUTH)
            val size = (1 + .4f * mii.of(MOUTH_SIZE)) / 2.6f
            val place = Place(CX, 46 + 1.6f * mii.of(MOUTH_Y), size * listOf(.7f, 1f, 1.35f, 1.7f)[kind / 9], size * (.64f + .12f * mii.of(MOUTH_STRETCH)), 0f)
            val lips = MOUTHS[mii.of(MOUTH_COLOR)]
            val inside = 0xFF6A1C1C.toInt()
            val width = 1.4f * size
            when (kind % 9) {
                0 -> line(lips, width, place.at(smooth(-6f, -1.4f, 0f, 1.6f, 6f, -1.4f, open = true)))
                1 -> line(lips, width, place.at(floatArrayOf(-5f, 0f, 5f, 0f)))
                2 -> line(lips, width, place.at(smooth(-5.4f, 1.4f, 0f, -1.4f, 5.4f, 1.4f, open = true)))
                3 -> { // laughing
                    val open = smooth(-6f, -2f, 0f, -1.4f, 6f, -2f, 3.6f, 3.4f, 0f, 4.6f, -3.6f, 3.4f)
                    fill(inside, place.at(open))
                    fill(WHITE, place.at(smooth(-5f, -1.8f, 0f, -1.3f, 5f, -1.8f, 4f, .3f, 0f, .7f, -4f, .3f)))
                    line(lips, width * .8f, place.at(open + open.copyOf(2)))
                }
                4 -> { // full lips
                    fill(lips, place.at(smooth(-5.4f, 0f, -1.8f, -2f, 0f, -1.4f, 1.8f, -2f, 5.4f, 0f, 2.4f, 2.4f, -2.4f, 2.4f)))
                    line(dark(lips, .65f), .8f * size, place.at(smooth(-5f, 0f, 0f, .7f, 5f, 0f, open = true)))
                }
                5 -> { // a smile with corners
                    line(lips, width, place.at(smooth(-5f, -1f, 0f, 1.4f, 5f, -1f, open = true)))
                    for (side in SIDES) line(lips, width * .7f, place.at(floatArrayOf(side * 5.6f, -2f, side * 4.6f, -.3f)))
                }
                6 -> { // surprised
                    fill(inside, place.at(ellipse(0f, 0f, 2.6f, 3f)))
                    line(lips, width * .8f, place.at(ellipse(0f, 0f, 2.6f, 3f)))
                }
                7 -> { // teeth
                    val open = smooth(-6f, -1.8f, 0f, -1.2f, 6f, -1.8f, 4.6f, 1.6f, 0f, 2.4f, -4.6f, 1.6f)
                    fill(WHITE, place.at(open))
                    line(lips, width * .8f, place.at(open + open.copyOf(2)))
                }
                8 -> line(lips, width, place.at(smooth(-5f, 1f, 0f, .8f, 5f, -1.6f, open = true)))
            }
        }

        fun beard() {
            val color = HAIRS[mii.of(BEARD_COLOR)]
            val jaw = face[1]
            when (mii.of(BEARD)) {
                1 -> fill(color, smooth(CX - 5, chin - 7, CX, chin - 8.5f, CX + 5, chin - 7, CX + 4, chin + 2, CX, chin + 6, CX - 4, chin + 2))
                2 -> fill(color, smooth(CX - 9, chin - 8, CX, chin - 6, CX + 9, chin - 8, CX + 8, chin + 1, CX, chin + 3, CX - 8, chin + 1))
                3 -> fill(color, full(jaw, 9f, 16f))
                4 -> fill(color, full(jaw, 9f, 3f))
                5 -> fill(blend(skin, color, .35f), full(jaw, 11f, 0f))
            }
        }

        /** Along the jaw from ear to ear, [deep] at the chin and hanging down by [hang]. */
        private fun full(jaw: Float, deep: Float, hang: Float) = smooth(
            CX - cheek - .5f, 52f, CX - jaw - .8f, chin - 14, CX - face[2] - 1, chin - 2 + hang * .5f, CX, chin + .5f + hang, CX + face[2] + 1, chin - 2 + hang * .5f, CX + jaw + .8f, chin - 14, CX + cheek + .5f, 52f,
            CX + jaw - 5, chin - 17, CX + 8, chin - deep + 1, CX, chin - deep + 1.5f, CX - 8, chin - deep + 1, CX - jaw + 5, chin - 17
        )

        fun mustache() {
            val size = (1 + .4f * mii.of(MUSTACHE_SIZE)) / 2.6f
            val color = HAIRS[mii.of(BEARD_COLOR)]
            for (side in SIDES) {
                val place = Place(CX, 46 + 1.5f * mii.of(MUSTACHE_Y), side * size, size, 0f)
                when (mii.of(MUSTACHE)) {
                    1 -> fill(color, place.at(smooth(-.3f, -1.4f, 5f, -.6f, 9f, 2.6f, 4f, 2.2f, -.3f, 1.4f)))
                    2 -> fill(color, place.at(smooth(-.3f, -1f, 5f, .6f, 10f, -3f, 8f, 2.4f, 3f, 2.6f, -.3f, 1f)))
                    3 -> line(color, 1.1f * size, place.at(smooth(.8f, 0f, 4f, .3f, 7f, 1.4f, open = true)))
                    4 -> fill(color, place.at(smooth(-.3f, -2f, 3f, -1.8f, 3.2f, 1.8f, -.3f, 1.8f)))
                    5 -> fill(color, place.at(smooth(-.3f, -2.2f, 7f, -1.4f, 10f, 5f, 6f, 3.4f, -.3f, 2.6f)))
                }
            }
        }

        fun glasses() {
            val kind = mii.of(GLASSES)
            if (kind == 0) return
            val size = (1 + .4f * mii.of(GLASSES_SIZE)) / 2.6f
            val y = 31 + 1.5f * mii.of(GLASSES_Y)
            val color = GLASSES_COLORS[mii.of(GLASSES_COLOR)]
            val away = 12.5f * size
            for (side in SIDES) {
                val place = Place(CX + side * away, y, side * size, size, 0f)
                val lens = place.at(when (kind) {
                    1, 7 -> ellipse(0f, 0f, 9f, 9f)
                    2 -> smooth(-8f, -6f, 8f, -6.5f, 9f, 0f, 7f, 6f, -6f, 6f, -8.6f, 0f)
                    3 -> ellipse(0f, 0f, 10f, 6.6f)
                    4 -> floatArrayOf(-8.5f, -5f, 9f, -5f, 8f, 5f, -7.5f, 5f)
                    5 -> smooth(-9f, -3.5f, 0f, -4.4f, 9.6f, -6.4f, 8f, 3f, 0f, 5.6f, -7.6f, 3f)
                    6 -> smooth(-8f, 0f, 8f, 0f, 6.4f, 5f, 0f, 7f, -6.4f, 5f)
                    else -> smooth(-9f, -5.4f, 0f, -6f, 10f, -5.4f, 9f, 3f, 3f, 7f, -5f, 6f)
                })
                fill(if (kind >= 7) color and 0xFFFFFF or (0xE0 shl 24) else 0x30FFFFFF, lens)
                line(color, 1.5f * size, lens + lens.copyOf(2))
                line(color, 1.4f * size, floatArrayOf(CX + side * (away + 9 * size), y - 1, CX + side * max(cheek + 1, away + 9 * size), y - 2))
            }
            line(color, 1.5f * size, smooth(CX - away + 8.6f * size, y - .5f, CX, y - 2.4f * size, CX + away - 8.6f * size, y - .5f, open = true))
        }

        fun mole() {
            if (mii[MOLE] == 0) return
            val size = .5f + .25f * mii.of(MOLE_SIZE)
            fill(0xFF2A1814.toInt(), ellipse(CX - 28 + 3.5f * mii.of(MOLE_X), 20 + 2f * mii.of(MOLE_Y), size, size))
        }

        fun makeup() {
            val kind = mii.of(MAKEUP)
            val eyesX = 7.5f + 2.3f * mii.of(EYE_X)
            val eyesY = 28 + 1.5f * mii.of(EYE_Y)
            for (side in SIDES) {
                val x = CX + side * cheek * .62f
                if (kind in listOf(1, 6, 9)) fill(0x60F0605A, ellipse(x, 61f, 6f, 4f))
                if (kind == 2) fill(0x80F0605A.toInt(), ellipse(x, 61f, 5f, 5f))
                val shadow = when (kind) { 3, 6 -> 0x903C6CD0.toInt(); 4 -> 0x90A050B0.toInt(); 5, 9 -> 0x90D08030.toInt(); else -> 0 }
                if (shadow != 0) fill(shadow, ellipse(CX + side * eyesX, eyesY - 3, 8f, 5.5f))
                if (kind == 7 || kind == 8) for ((dx, dy) in listOf(-3f to 0f, 0f to 1.6f, 3f to -.2f, -1.4f to -2f, 1.8f to -2.4f)) fill(dark(skin, .72f), ellipse(x + dx, 59 + dy, .7f, .7f))
                if (kind == 8) fill(0x60F0605A, ellipse(x, 61f, 6f, 4f))
                if (kind == 10) for (i in 0..1) line(0xFFC02828.toInt(), 1.8f, floatArrayOf(x - 5, 58f + i * 4, x + 5, 58f + i * 4))
                if (kind == 11) fill(0x50404048, ellipse(CX + side * eyesX, eyesY + 1, 8.5f, 7f))
            }
        }

        fun wrinkles() {
            val kind = mii.of(WRINKLES)
            val shade = dark(skin, .74f)
            val eyesX = 7.5f + 2.3f * mii.of(EYE_X)
            val eyesY = 28 + 1.5f * mii.of(EYE_Y)
            if (kind in listOf(4, 5, 9)) for (i in 0..1) line(shade, .9f, smooth(CX - 11, 29f + i * 3.4f, CX, 28f + i * 3.4f, CX + 11, 29f + i * 3.4f, open = true))
            if (kind in listOf(6, 9)) line(shade, 1f, smooth(CX - 1.6f, chin - 5, CX, chin - 3, CX + 1.6f, chin - 5, open = true))
            for (side in SIDES) {
                if (kind in listOf(1, 5, 9)) line(shade, 1f, smooth(CX + side * 9, 60f, CX + side * 12.5f, 65f, CX + side * 12, 70f, open = true))
                if (kind == 2 || kind == 10) line(shade, 1f, smooth(CX + side * (eyesX - 5), eyesY + 7, CX + side * eyesX, eyesY + 9, CX + side * (eyesX + 5), eyesY + 7, open = true))
                if (kind == 3 || kind == 10) for (i in -1..1) line(shade, .9f, floatArrayOf(CX + side * (eyesX + 8), eyesY + i * 1.4f, CX + side * (eyesX + 11), eyesY + i * 3f))
                if (kind == 7) line(shade, 1.1f, smooth(CX + side * cheek * .8f, 60f, CX + side * cheek * .55f, 66f, CX + side * cheek * .5f, 71f, open = true))
                if (kind == 8) line(shade, 1f, floatArrayOf(CX + side * 1.8f, 40f, CX + side * 1.4f, 44f))
                if (kind == 11) line(shade, 1f, smooth(CX + side * cheek * .62f, 62f, CX + side * cheek * .7f, 65f, CX + side * cheek * .62f, 68f, open = true))
            }
        }

        /** A block of hair behind the head, [half] as wide to each side. */
        private fun round(half: Float, top: Float, bottom: Float) = smooth(
            CX, top, CX + half * .7f, top + 5, CX + half, 34f, CX + half + 1, bottom - 8, CX + half * .8f, bottom, CX, bottom - 3,
            CX - half * .8f, bottom, CX - half - 1, bottom - 8, CX - half, 34f, CX - half * .7f, top + 5
        )

        private fun burst(far: Float): FloatArray = FloatArray(2 * 19) { i ->
            val step = i / 2
            val turn = PI * (.92 + 1.16 * step / 18)
            val reach = if (step % 2 == 0) .74f else 1f
            if (i % 2 == 0) CX + far * reach * cos(turn).toFloat() else 40 + (far - 4) * reach * sin(turn).toFloat()
        }

        private fun mirrored(vararg points: Float, sharp: Boolean = false): FloatArray {
            val turned = FloatArray(points.size) { if (it % 2 == 0) CX + flip * (points[it] - CX) else points[it] }
            return if (sharp) turned else smooth(*turned)
        }
    }

    private val SIDES = floatArrayOf(-1f, 1f)
    private const val STEP = 11.25f
    private val EYE_SIZES = listOf(5f to 5f, 4.2f to 6.4f, 6f to 4.4f, 5.6f to 5f, 2.6f to 3.4f, 5.4f to 3f, 5.4f to 3f, 6f to 4.6f, 6f to 7f, 5f to 1f)

    /** Moves a part drawn around 0, 0 to its place on the face. */
    private class Place(val x: Float, val y: Float, val wide: Float, val high: Float, degrees: Float) {
        private val c = cos(degrees * PI / 180).toFloat()
        private val s = sin(degrees * PI / 180).toFloat()

        fun at(points: FloatArray) = FloatArray(points.size) {
            val px = points[it and 1.inv()] * wide
            val py = points[it or 1] * high
            if (it % 2 == 0) x + px * c - py * s else y + px * s + py * c
        }
    }

    private fun ellipse(x: Float, y: Float, rx: Float, ry: Float) = FloatArray(56) {
        val turn = 2 * PI * (it / 2) / 28
        if (it % 2 == 0) x + rx * cos(turn).toFloat() else y + ry * sin(turn).toFloat()
    }

    private fun clipTop(points: FloatArray, top: Float) = FloatArray(points.size) { if (it % 2 == 1) max(points[it], top) else points[it] }

    /** A soft curve through all the points, closed unless [open]. */
    private fun smooth(vararg points: Float, open: Boolean = false): FloatArray {
        val n = points.size / 2
        fun at(i: Int, axis: Int) = points[2 * (if (open) i.coerceIn(0, n - 1) else Math.floorMod(i, n)) + axis]
        val parts = if (open) n - 1 else n
        val out = FloatArray(2 * (parts * SMOOTH + if (open) 1 else 0))
        for (i in 0 until out.size / 2) {
            val from = i / SMOOTH
            val t = (i % SMOOTH) / SMOOTH.toFloat()
            for (axis in 0..1) {
                val (a, b, c, d) = List(4) { at(from - 1 + it, axis) }
                out[2 * i + axis] = .5f * (2 * b + (c - a) * t + (2 * a - 5 * b + 4 * c - d) * t * t + (3 * b - a - 3 * c + d) * t * t * t)
            }
        }
        return out
    }

    private const val SMOOTH = 7

    private fun mix(color: Int, change: (Int) -> Float) =
        listOf(16, 8, 0).fold(color and (0xFF shl 24)) { all, shift -> all or (change(color shr shift and 0xFF).toInt().coerceIn(0, 255) shl shift) }

    private fun dark(color: Int, by: Float) = mix(color) { it * by }
    private fun light(color: Int, by: Float) = mix(color) { it + (255 - it) * by }
    private fun blend(from: Int, to: Int, by: Float) =
        listOf(16, 8, 0).fold(0xFF shl 24) { all, s -> all or (((from shr s and 0xFF) * (1 - by) + (to shr s and 0xFF) * by).toInt() shl s) }
}
