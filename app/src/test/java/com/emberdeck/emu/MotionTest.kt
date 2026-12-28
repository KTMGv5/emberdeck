package com.emberdeck.emu

import com.emberdeck.emu.model.ConsoleSystem.GBA
import com.emberdeck.emu.model.ConsoleSystem.N3DS
import com.emberdeck.emu.model.ConsoleSystem.WII
import com.emberdeck.emu.model.Motion
import com.emberdeck.emu.model.WiiController
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Test

class MotionTest {
    // What an Android phone measures when it lies still in that way
    private val flat = floatArrayOf(0f, 0f, 1f)
    private val standing = floatArrayOf(0f, 1f, 0f)
    private val onItsLeftEdge = floatArrayOf(1f, 0f, 0f)

    private fun check(x: Float, y: Float, z: Float, got: FloatArray) = assertArrayEquals(floatArrayOf(x, y, z), got, 0.0001f)

    @Test
    fun theScreenTurnsWithThePhone() {
        // Upright in the hand, whichever edge is up, the top of the screen points up
        check(0f, 1f, 0f, Motion.onScreen(standing, 0))
        check(0f, 1f, 0f, Motion.onScreen(onItsLeftEdge, 1))
        check(0f, 1f, 0f, Motion.onScreen(floatArrayOf(0f, -1f, 0f), 2))
        check(0f, 1f, 0f, Motion.onScreen(floatArrayOf(-1f, 0f, 0f), 3))
    }

    /** A remote at rest feels +1 g towards its upper side: x is its left, y its back, z its face. */
    @Test
    fun theWiiRemote() {
        check(0f, 0f, 1f, Motion.acceleration(WII, false, flat))
        check(0f, 0f, 1f, Motion.acceleration(WII, true, flat))
        // Pointing at the ceiling, its front is up
        check(0f, -1f, 0f, Motion.acceleration(WII, false, standing))
        // On its side with the front to the left, the top of the screen is the remote's right
        check(-1f, 0f, 0f, Motion.acceleration(WII, true, standing))
        // The left edge of the screen is up, and so is the front of a remote on its side
        check(0f, -1f, 0f, Motion.acceleration(WII, true, floatArrayOf(-1f, 0f, 0f)))
        // Lifting the front turns it about the axis to its right, and seen from above left turns stay left turns
        check(-2f, 0f, 3f, Motion.turning(WII, false, floatArrayOf(2f, 0f, 3f)))
    }

    /** From the core's own Android version: x to the left, y out of the screen, z to the top, as the pull and not the push. */
    @Test
    fun the3ds() {
        check(0f, -1f, 0f, Motion.acceleration(N3DS, false, flat))
        check(0f, 0f, -1f, Motion.acceleration(N3DS, false, standing))
        check(-1f, 3f, 2f, Motion.turning(N3DS, false, floatArrayOf(1f, 2f, 3f)))
    }

    @Test
    fun theGbaFeelsWhichWayThingsRoll() {
        // The right edge is lower, so the left one is held up
        val x = Motion.acceleration(GBA, false, floatArrayOf(-0.5f, 0f, 0.8f))[0]
        assertEquals(0.5f, x, 0.0001f)
    }

    @Test
    fun motionPlusIsTheSameController() {
        // Ids from the Dolphin core
        assertEquals(0x701, WiiController.UPRIGHT.deviceWithMotionPlus)
        assertEquals(0x801, WiiController.SIDEWAYS.deviceWithMotionPlus)
        assertEquals(0x901, WiiController.NUNCHUK.deviceWithMotionPlus)
        assertEquals(1, WiiController.GAMECUBE.deviceWithMotionPlus)
    }
}
