package com.emberdeck.emu

import com.emberdeck.emu.ui.DpadTracker
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** The pad is at 0,0 and reaches 100 far. */
class DpadTrackerTest {
    private val pad = DpadTracker()

    private fun press(x: Float, y: Float) = pad.press(x, y, 0f, 0f, 100f)
    private fun now() = pad.x to pad.y

    /** Slides in small steps. Returns every combination on the way. */
    private fun slide(fromX: Float, fromY: Float, toX: Float, toY: Float) = (1..50).map {
        pad.move(fromX + (toX - fromX) * it / 50, fromY + (toY - fromY) * it / 50)
        now()
    }.distinct()

    @Test
    fun tapsHitTheArmsAndTheirCorners() {
        for ((x, y) in listOf(1 to 0, -1 to 0, 0 to 1, 0 to -1, 1 to 1, -1 to 1, 1 to -1, -1 to -1)) {
            press(x * 60f, y * 60f)
            assertEquals(x to y, now())
        }
    }

    @Test
    fun rollingSidewaysTurnsWithoutLettingGo() {
        press(0f, -80f)
        assertEquals(listOf(0 to -1, 1 to -1, 1 to 0), slide(0f, -80f, 60f, -80f))
    }

    @Test
    fun fourTurnsInARowWithoutLifting() {
        press(0f, -70f)
        assertEquals(-1 to 0, slide(0f, -70f, -65f, -70f).last())
        assertEquals(0 to 1, slide(-65f, -70f, -65f, -5f).last())
        assertEquals(1 to 0, slide(-65f, -5f, 0f, -5f).last())
        assertEquals(0 to -1, slide(0f, -5f, 0f, -70f).last())
    }

    @Test
    fun reversingNeverReleasesInBetween() {
        press(-80f, 0f)
        val seen = slide(-80f, 0f, 80f, 0f)
        assertEquals(1 to 0, seen.last())
        assertTrue(seen.none { it == 0 to 0 })
    }

    @Test
    fun leavingThePadKeepsTheDirection() {
        press(80f, 0f)
        assertEquals(listOf(1 to 0), slide(80f, 0f, 400f, 30f))
    }

    @Test
    fun aRestingThumbMayTremble() {
        press(0f, -80f)
        for ((x, y) in listOf(8f to -80f, -8f to -74f, 5f to -68f, 0f to -86f)) {
            pad.move(x, y)
            assertEquals(0 to -1, now())
        }
    }

    @Test
    fun nothingIsPressedInTheMiddleOrAfterwards() {
        press(3f, 3f)
        assertEquals(0 to 0, now())
        press(80f, 0f)
        pad.release()
        assertEquals(0 to 0, now())
    }
}
