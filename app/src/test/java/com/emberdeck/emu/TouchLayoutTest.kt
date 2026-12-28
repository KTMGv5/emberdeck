package com.emberdeck.emu

import com.emberdeck.emu.model.TouchLayout
import com.emberdeck.emu.model.TouchLayout.Change
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class TouchLayoutTest {
    @Test
    fun survivesSaving() {
        val layout = TouchLayout().with("dpad", Change(0.1f, -0.25f, 1.5f)).with("button3", Change(scale = 0.75f))
        assertEquals(layout, TouchLayout.load(layout.save()))
        assertEquals(Change(), layout["faces"])
    }

    @Test
    fun puttingEverythingBackIsTheDefault() {
        assertTrue(TouchLayout().with("dpad", Change(0.1f)).with("dpad", Change()).isDefault)
        assertTrue(TouchLayout.load(null).isDefault)
        assertTrue(TouchLayout.load("").isDefault)
    }

    @Test
    fun skipsNonsenseAndKeepsSizesUsable() {
        assertTrue(TouchLayout.load("dpad:1,2;faces:NaN,0,1;x").isDefault)
        assertEquals(TouchLayout.LARGEST, TouchLayout.load("dpad:0,0,99")["dpad"].scale)
        assertEquals(TouchLayout.SMALLEST, TouchLayout.load("dpad:0,0,-1")["dpad"].scale)
    }
}
