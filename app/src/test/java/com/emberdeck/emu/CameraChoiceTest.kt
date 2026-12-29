package com.emberdeck.emu

import com.emberdeck.emu.model.CameraChoice
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class CameraChoiceTest {
    @Test
    fun picturesAreUprightHoweverThePhoneIsHeld() {
        assertEquals(listOf(90, 0, 270, 180), (0..3).map { CameraChoice.turn(90, it, front = false) })
        assertEquals(listOf(270, 0, 90, 180), (0..3).map { CameraChoice.turn(270, it, front = true) })
    }

    @Test
    fun picksTheSmallestSizeThatStaysSharp() {
        assertEquals(1280 to 960, CameraChoice.size(listOf(4000 to 3000, 1920 to 1080, 1280 to 960, 640 to 480)))
        assertEquals(640 to 480, CameraChoice.size(listOf(320 to 240, 640 to 480, 1920 to 1080)))
        assertEquals(1280 to 720, CameraChoice.size(listOf(1920 to 1080, 1280 to 720)))
        assertNull(CameraChoice.size(emptyList()))
    }
}
