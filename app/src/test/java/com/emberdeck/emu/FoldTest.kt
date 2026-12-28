package com.emberdeck.emu

import com.emberdeck.emu.model.ConsoleSystem
import com.emberdeck.emu.model.Fold
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class FoldTest {
    @Test
    fun screensKeepTheirShapeWithRoomForTheHinge() {
        for ((fold, shapes) in mapOf(Fold.DS to listOf(256f / 192, 256f / 192), Fold.N3DS to listOf(400f / 240, 320f / 240))) {
            val (top, bottom) = fold.screens(50f, 200f, 1000f, 1000f / fold.aspect)
            for ((box, shape) in listOf(top, bottom).zip(shapes)) assertEquals(shape, (box.right - box.left) / (box.bottom - box.top), 0.001f)
            assertEquals(200f, top.top, 0.01f)
            assertEquals(200f + 1000f / fold.aspect, bottom.bottom, 0.01f)
            assertEquals("centered", top.left + top.right, bottom.left + bottom.right, 0.01f)
            assertEquals(fold.gap * (top.bottom - top.top) / (if (fold == Fold.DS) 192 else 240), bottom.top - top.bottom, 0.01f)
            assertEquals((top.bottom - top.top) * fold.aspect / 1000f, fold.topShare, 0.001f)
        }
    }

    @Test
    fun foldsOnlyWhenTheScreensAreStackedWithAGap() {
        assertEquals(Fold.DS, Fold.of(256f / 424))
        assertEquals(Fold.N3DS, Fold.of(400f / 526))
        // Stacked without a gap, side by side, one large screen, and the consoles with one screen
        for (aspect in listOf(256f / 384, 400f / 480, 512f / 192, 720f / 240, 480f / 240, 256f / 192)) assertNull("$aspect", Fold.of(aspect))
        for (system in ConsoleSystem.entries) assertEquals(system.fold, Fold.of(system.pictureAspect))
    }
}
