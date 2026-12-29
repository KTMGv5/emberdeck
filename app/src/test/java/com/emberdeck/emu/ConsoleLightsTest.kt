package com.emberdeck.emu

import com.emberdeck.emu.model.ConsoleLights
import com.emberdeck.emu.model.ConsoleSystem.N3DS
import com.emberdeck.emu.model.ConsoleSystem.NDS
import org.junit.Assert.assertEquals
import org.junit.Test

class ConsoleLightsTest {
    /** How often a light changes in ten seconds. */
    private fun changes(lights: ConsoleLights, light: Int, core: (Long) -> IntArray) =
        (0L until 10_000L step 20).map { lights.colors(core(it), it, true)[light] }.zipWithNext().count { it.first != it.second }

    @Test
    fun theDsBlinksWhenTheGameSaysSo() {
        assertEquals(0, changes(ConsoleLights(NDS), 0) { intArrayOf(0, 0, 0) })
        assertEquals(0, changes(ConsoleLights(NDS), 0) { intArrayOf(2, 0, 0) })
        assertEquals(9, changes(ConsoleLights(NDS), 0) { intArrayOf(1, 0, 0) })
        assertEquals(39, changes(ConsoleLights(NDS), 0) { intArrayOf(3, 0, 0) })
        assertEquals(0, changes(ConsoleLights(NDS), 1) { intArrayOf(3, 5, 9) })
    }

    @Test
    fun the3dsFlickersWithTraffic() {
        val lights = ConsoleLights(N3DS)
        assertEquals(0, changes(lights, 1) { intArrayOf(0, 0, 0) })
        assert(changes(lights, 1) { intArrayOf(0, (it / 100).toInt(), 0) } > 40)
        // It stops soon after the last packet
        lights.colors(intArrayOf(0, 7, 0), 20_000, false)
        for (now in 20_700L..22_000L step 20) assertEquals(0, lights.colors(intArrayOf(0, 7, 0), now, false)[1])
        assertEquals(0, changes(ConsoleLights(N3DS), 0) { intArrayOf(3, it.toInt(), 0) })
    }

    @Test
    fun lightsAreDarkWhileUnused() {
        assertEquals(listOf(ConsoleLights.GREEN, 0), ConsoleLights.steady(NDS))
        assertEquals(listOf(ConsoleLights.BLUE, 0, 0), ConsoleLights.steady(N3DS))
        assertEquals(ConsoleLights.ORANGE, ConsoleLights(NDS).colors(intArrayOf(0, 0, 0), 0, true)[1])
    }

    @Test
    fun theNotificationLightHasTheGamesColor() {
        fun light(rgb: Int) = ConsoleLights(N3DS).colors(intArrayOf(0, 0, rgb), 0, false)[2]
        assertEquals(0, light(0))
        assertEquals(0xFFFF0000.toInt(), light(0xFF0000))
        assertEquals(0x5A00FF00, light(0x001000))
        assertEquals(0x80FF00FF.toInt(), light(0x800080))
    }
}
