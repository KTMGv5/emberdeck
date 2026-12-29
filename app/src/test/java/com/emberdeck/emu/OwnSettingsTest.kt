package com.emberdeck.emu

import com.emberdeck.emu.core.EmuSettings
import com.emberdeck.emu.model.OwnSettings
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class OwnSettingsTest {
    @Test
    fun comesBackAsItWasSaved() {
        val own = OwnSettings()
        own["detail_3ds"] = 2
        own["motion_wii"] = false
        own["nds_layout_true"] = "big_top"
        val again = OwnSettings.load(own.save())!!
        assertEquals("2", again["detail_3ds"])
        assertEquals("false", again["motion_wii"])
        assertEquals("big_top", again["nds_layout_true"])
        assertNull(again["shader_nds"])
        again["detail_3ds"] = null
        assertNull(again["detail_3ds"])
    }

    @Test
    fun noneIsNotTheSameAsNothingChangedYet() {
        assertNull(OwnSettings.load(null))
        assertNotNull(OwnSettings.load(OwnSettings().save()))
        assertTrue(OwnSettings.load("")!!.isEmpty)
        assertTrue(OwnSettings.load("rubbish;;")!!.isEmpty)
    }

    @Test
    fun followsItsGameOutOfABackup() {
        val ids = mapOf("old" to "new")
        assertEquals("game_new", EmuSettings.keyNow("game_old", ids))
        assertEquals("core_new", EmuSettings.keyNow("core_old", ids))
        assertNull(EmuSettings.keyNow("game_gone", ids))
        assertEquals("detail_3ds", EmuSettings.keyNow("detail_3ds", ids))
    }
}
