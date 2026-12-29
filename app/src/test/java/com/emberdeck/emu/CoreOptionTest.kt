package com.emberdeck.emu

import com.emberdeck.emu.model.ConsoleSystem
import com.emberdeck.emu.model.CoreOption
import com.emberdeck.emu.ui.EmulatorActivity
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Test

class CoreOptionTest {
    private fun line(vararg fields: String) = fields.joinToString("") { it + "\u001F" } + "\u001E"

    @Test
    fun readsWhatTheCoreSays() {
        val o = CoreOption.parse(line("mgba_x", "Video", "Blending", "Mixes frames.", "OFF", "mix", "OFF", "disabled", "mix", "Simple")).single()
        assertEquals("Video", o.category)
        assertEquals("Mixes frames.", o.info)
        assertEquals("Simple", o.label(o.now))
        assertEquals("Off", o.label(o.usual))
    }

    @Test
    fun findsTheCategoryInTheName() {
        val all = CoreOption.parse(
            line("a", "", "Graphics > Hacks > VI Skip", "", "0", "0", "0", "0", "1", "1") +
                line("b", "", "Video - GB Palette - Dark", "", "0", "0", "0", "0", "1", "1") +
                line("c", "", "Region", "", "0", "0", "0", "0", "1", "1")
        )
        assertEquals(listOf("Graphics, Hacks" to "VI Skip", "Video" to "GB Palette - Dark", "General" to "Region"), all.map { it.category to it.name })
    }

    @Test
    fun skipsRubbishAndWhatHasNoChoice() {
        assertEquals(0, CoreOption.parse("").size)
        assertEquals(0, CoreOption.parse("rubbish\u001E" + line("a", "", "Only one", "", "0", "0", "0", "0")).size)
    }

    @Test
    fun leavesOutWhatTheAppDoesItself() {
        fun option(key: String, name: String = key) = CoreOption(key, "", name, "", "0", "0", listOf("0" to "0", "1" to "1"))
        val gc = listOf("dolphin_efb_scale", "dolphin_renderer", "dolphin_log_level", "dolphin_max_anisotropy", "dolphin_ir_offset").map { option(it) } +
            option("dolphin_widescreen", "Widescreen (Wii)")
        assertEquals(listOf("dolphin_max_anisotropy", "dolphin_ir_offset", "dolphin_widescreen"), CoreOption.forPlayer(gc, ConsoleSystem.WII, true).map { it.key })
        assertEquals(listOf("dolphin_max_anisotropy", "dolphin_ir_offset"), CoreOption.forPlayer(gc, ConsoleSystem.WII, false).map { it.key })
        assertEquals(0, CoreOption.forPlayer(listOf(option("mgba_color_correction")), ConsoleSystem.GBA, true).size)
    }

    @Test
    fun knowsTheDiscsOfOneGame() {
        assertEquals(EmulatorActivity.discTitle("Baten Kaitos (USA) (Disc 1)"), EmulatorActivity.discTitle("Baten Kaitos - Disc 2 (USA)"))
        assertNotEquals(EmulatorActivity.discTitle("Resident Evil 2"), EmulatorActivity.discTitle("Resident Evil 3"))
    }
}
