package com.emberdeck.emu

import android.view.KeyEvent
import com.emberdeck.emu.core.NativeEmulator
import com.emberdeck.emu.model.PadMapping
import com.emberdeck.emu.ui.PadInput
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class PadMappingTest {
    private val log = mutableListOf<Pair<Int, Boolean>>()
    private val pad = PadInput { target, pressed -> log += target to pressed }

    @Test
    fun takingAButtonInUseTradesPlaces() {
        val m = PadMapping.DEFAULT.assign(NativeEmulator.BTN_A, KeyEvent.KEYCODE_BUTTON_A)
        assertEquals(NativeEmulator.BTN_A, m[KeyEvent.KEYCODE_BUTTON_A])
        assertEquals(NativeEmulator.BTN_B, m[KeyEvent.KEYCODE_BUTTON_B])
        // The keyboard is left alone
        assertEquals(NativeEmulator.BTN_A, m[KeyEvent.KEYCODE_X])
        assertEquals(PadMapping.DEFAULT, m.assign(NativeEmulator.BTN_B, KeyEvent.KEYCODE_BUTTON_A))
    }

    @Test
    fun shortcutsTakeAndGiveBack() {
        val m = PadMapping.DEFAULT.assign(PadMapping.REWIND, KeyEvent.KEYCODE_BUTTON_L2)
        assertEquals(PadMapping.REWIND, m[KeyEvent.KEYCODE_BUTTON_L2])
        assertTrue(m.keysFor(NativeEmulator.BTN_L2).isEmpty())
        assertTrue(m.clear(PadMapping.REWIND).keysFor(PadMapping.REWIND).isEmpty())
    }

    @Test
    fun survivesSavingAndNonsense() {
        val m = PadMapping.DEFAULT.assign(PadMapping.MENU, KeyEvent.KEYCODE_BUTTON_R2)
        assertEquals(m, PadMapping.load(m.save()))
        assertEquals(PadMapping.DEFAULT, PadMapping.load(null))
        assertEquals(1, PadMapping.load("96=0,x=2,5,,7=").keysFor(0).size)
    }

    @Test
    fun aButtonReportedTwiceIsLetGoOnce() {
        val l2 = KeyEvent.KEYCODE_BUTTON_L2
        assertTrue(pad.key(l2, true))
        pad.axes(setOf(l2), emptySet())
        pad.key(l2, false)
        assertEquals(listOf(NativeEmulator.BTN_L2 to true), log)
        pad.axes(emptySet(), emptySet())
        assertEquals(NativeEmulator.BTN_L2 to false, log.last())
        assertEquals(2, log.size)
    }

    @Test
    fun stickMovesDoNotLetGoOfKeys() {
        pad.key(KeyEvent.KEYCODE_DPAD_UP, true)
        pad.axes(emptySet(), PadInput.directions(0.9f, 0f))
        assertEquals(listOf(NativeEmulator.BTN_UP to true, NativeEmulator.BTN_RIGHT to true), log)
        log.clear()
        pad.releaseAll()
        assertEquals(setOf(NativeEmulator.BTN_UP to false, NativeEmulator.BTN_RIGHT to false), log.toSet())
        assertFalse(pad.key(KeyEvent.KEYCODE_VOLUME_UP, true))
    }

    @Test
    fun sticksIgnoreDriftButReachTheEnd() {
        assertEquals(0f to 0f, PadInput.withoutDrift(0.08f, -0.05f))
        assertEquals(1f, PadInput.withoutDrift(1f, 0f).first, 0.001f)
        assertEquals(-1f, PadInput.withoutDrift(0f, -1f).second, 0.001f)
    }
}
