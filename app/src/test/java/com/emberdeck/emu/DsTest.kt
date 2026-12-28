package com.emberdeck.emu

import com.emberdeck.emu.core.BiosFiles
import com.emberdeck.emu.library.GameNames
import com.emberdeck.emu.model.ConsoleSystem
import com.emberdeck.emu.model.PictureCurve
import com.emberdeck.emu.model.ScreenFinger
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class DsTest {
    @Test
    fun oneFingerAtATimeTouchesTheScreen() {
        val finger = ScreenFinger()
        assertEquals(4, finger.follow(listOf(4), 0))
        assertEquals(4, finger.follow(listOf(4, 7), 10))
        assertEquals(4, finger.follow(listOf(7, 4), 20))
        // The first is lifted: the game sees that before the other one takes over
        assertNull(finger.follow(listOf(7), 30))
        assertNull(finger.follow(listOf(7), 60))
        assertEquals(7, finger.follow(listOf(7), 81))
        assertNull(finger.follow(emptyList(), 90))
        // A quick second tap isn't held back
        assertEquals(7, finger.follow(listOf(7), 95))
    }

    @Test
    fun crtTouchesLandWhereThePictureIs() {
        assertEquals(0.5f to 0.5f, PictureCurve.crt(0.5f, 0.5f))
        val (x, y) = PictureCurve.crt(1f, 1f)
        assertEquals(1.011f, x, 0.0001f)
        assertEquals(1.017f, y, 0.0001f)
        assertEquals(1f, PictureCurve.crt(1f, 0.5f).first, 0.0001f)
    }

    @Test
    fun dsGamesResumeAndBigStatesDoNot() {
        assertEquals(setOf(ConsoleSystem.N3DS, ConsoleSystem.WII, ConsoleSystem.GW), ConsoleSystem.entries.filter { !it.resumes }.toSet())
    }

    @Test
    fun biosFilesAreKnownByWhatTheyAre() {
        assertEquals(listOf("bios9.bin"), BiosFiles.recognise("biosnds9.rom", ByteArray(4096)).names)
        assertEquals(listOf("bios7.bin"), BiosFiles.recognise("biosnds7.rom", ByteArray(16384)).names)
        assertEquals(listOf("gba_bios.bin"), BiosFiles.recognise("GBA.BIN", ByteArray(16384)).names)
        assertEquals(listOf("gb_bios.bin", "dmg_boot.bin"), BiosFiles.recognise("x", ByteArray(256)).names)
        assertEquals(listOf("sgb_bios.bin"), BiosFiles.recognise("SGB_bios.bin", ByteArray(256)).names)
        assertEquals(listOf("my firmware.bin"), BiosFiles.recognise("my firmware.bin", ByteArray(262144)).names)
        assertEquals(listOf("disksys.rom"), BiosFiles.recognise("Disksys.ROM", ByteArray(8192)).names)
        val other = BiosFiles.recognise("dsp1.data.rom", ByteArray(77))
        assertEquals(listOf("dsp1.data.rom"), other.names)
        assertTrue("doesn't know" in other.told)
        assertTrue(runCatching { BiosFiles.recognise("a", ByteArray(0)) }.isFailure)
    }

    @Test
    fun andIsWrittenInManyWays() {
        val names = listOf("Mario _ Luigi - Bowser's Inside Story (USA)", "Mario Luigi - Bowser's Inside Story (USA)", "Mario and Luigi - Bowser's Inside Story (USA)")
        for (name in names) assertTrue(name, GameNames.isSame("Mario & Luigi - Bowser's Inside Story (USA)", name))
        assertTrue(GameNames.isSame("Command_and_Destroy", "Command & Destroy"))
        assertFalse(GameNames.isSame("Sandland", "Sl"))
        assertFalse(GameNames.isSame("Grand Theft", "Gr Theft"))
        assertTrue(GameNames.isSame("Legend of Zelda, The - Phantom Hourglass", "The Legend of Zelda_ Phantom Hourglass"))
    }
}
