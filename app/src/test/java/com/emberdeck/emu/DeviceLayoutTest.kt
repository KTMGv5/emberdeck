package com.emberdeck.emu

import com.emberdeck.emu.model.ConsoleSystem
import com.emberdeck.emu.model.DeviceLayout
import com.emberdeck.emu.model.Skin
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.abs

class DeviceLayoutTest {
    // Tall phones, an old 16:9 one, a fold and a tablet
    private val screens = listOf(1080 to 2340, 1440 to 3120, 1080 to 1920, 720 to 1600, 1812 to 2176, 1600 to 2560)
    private val shapes = ConsoleSystem.entries.map { it.pictureAspect } + listOf(16f / 9, 2.5f, 0.4f)

    private fun layout(w: Int, h: Int, aspect: Float, two: Boolean = false) = DeviceLayout(w, h, aspect, if (h > w) 200 else 0, 20, two)

    @Test
    fun theBodyNeverCoversThePicture() {
        for ((a, b) in screens) for (shape in shapes) for (two in listOf(false, true)) {
            val upright = layout(a, b, shape, two)
            assertTrue("$a x $b $shape", upright.pictureTop >= 200)
            assertTrue("$a x $b $shape", upright.pictureTop + upright.pictureHeight + 20 <= upright.shellTop)
            val sideways = layout(b, a, shape, two)
            assertTrue(sideways.pictureLeft >= 0 && sideways.pictureWidth + 2 * sideways.side <= b)
            for (l in listOf(upright, sideways)) assertEquals(shape, l.pictureWidth.toFloat() / l.pictureHeight, shape * 0.01f)
        }
    }

    @Test
    fun uprightTheBodyMeetsThePicture() {
        val gbc = layout(1080, 2340, 10f / 9)
        assertEquals(gbc.pictureTop + gbc.pictureHeight + 20, gbc.shellTop)
        assertEquals(200, gbc.pictureTop)
    }

    @Test
    fun sidewaysControlsFitBesideThePictureOrFloat() {
        for ((a, b) in screens) for (shape in shapes) {
            val l = layout(b, a, shape)
            val need = a * 0.37f
            val scale = l.gripScale(need)
            if (scale == 0f) continue
            val half = need * scale / 2
            for (cutout in listOf(0, 80, 140)) {
                val x = l.gripCenter(half, cutout)
                assertTrue("$b x $a $shape", x - half >= -0.5f && x + half <= l.side + 0.5f)
            }
        }
        assertTrue(layout(2340, 1080, 10f / 9).gripScale(400f) == 1f)
        assertTrue(layout(2340, 1080, 16f / 9).gripScale(400f) == 0f)
    }

    @Test
    fun ownColorsAlwaysKeepReadableLabels() {
        for (color in Skin.COLORS) {
            val one = Skin.luminance(color)
            val two = Skin.luminance(Skin.inkOn(color))
            assertTrue(Integer.toHexString(color), (maxOf(one, two) + 0.05f) / (minOf(one, two) + 0.05f) > 3.5f)
        }
        assertTrue(abs(Skin.luminance(-1) - 1) < 0.01f)
    }
}
