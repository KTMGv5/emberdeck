package com.emberdeck.emu

import com.emberdeck.emu.model.ScreenRate
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class ScreenRateTest {
    private val pixel = listOf(60.000004f, 90f)
    private val galaxy = listOf(10f, 24.000002f, 30.000002f, 48.000004f, 60.000004f, 80f, 120.00001f)

    @Test
    fun `a 90 Hz screen goes down to 60 for a game`() {
        for (fps in listOf(59.7275f, 59.8261f, 60f, 60.0988f)) assertEquals(60.000004f, ScreenRate.pick(pixel, fps))
    }

    @Test
    fun `120 Hz shows each frame twice and stays`() {
        for (fps in listOf(59.7275f, 59.8261f, 60f, 30f)) assertEquals(120.00001f, ScreenRate.pick(galaxy, fps))
    }

    @Test
    fun `nothing is asked for without a frame rate or if no screen rate fits`() {
        assertNull(ScreenRate.pick(pixel, 50.0070f))
        assertNull(ScreenRate.pick(pixel, 0f))
        assertNull(ScreenRate.pick(emptyList(), 60f))
    }
}
