package com.emberdeck.emu

import com.emberdeck.emu.model.TurnWatch
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.sin

class TurnWatchTest {
    private val upright = floatArrayOf(0f, 1f, 0f)
    private val side = floatArrayOf(0.97f, 0.1f, 0.2f)

    /** Whether it wants to turn at any time during [ms] of [feels]. */
    private fun TurnWatch.any(from: Long, ms: Long, feels: (Long) -> FloatArray) = (from until from + ms step 5).any { wantsTurn(feels(it), it) }

    @Test
    fun turnsOnceItIsHeldStillOnItsSide() {
        val watch = TurnWatch()
        assertFalse(watch.any(0, 5000) { upright })
        assertFalse(watch.any(5000, 600) { side })
        assertTrue(watch.any(5600, 400) { side })
        // The picture has turned, so now it is upright again
        assertFalse(watch.any(6000, 3000) { upright })
    }

    @Test
    fun aHandIsNeverQuiteStill() {
        assertTrue(TurnWatch().any(0, 1000) { floatArrayOf(-0.97f + 0.04f * sin(it / 30f), 0.1f, 0.2f) })
    }

    @Test
    fun leavesSwingsAndSteeringAlone() {
        val watch = TurnWatch()
        assertFalse(watch.any(0, 5000) { floatArrayOf(2 * sin(it / 80f), sin(it / 50f), 0.5f) })
        assertFalse(watch.any(5000, 500) { side })
        assertFalse(watch.any(5500, 5000) { floatArrayOf(0.7f, 0.7f, 0f) })
    }

    @Test
    fun leavesAHangingArmAndATableAlone() {
        val watch = TurnWatch()
        assertFalse(watch.any(0, 5000) { floatArrayOf(0f, -1f, 0f) })
        assertFalse(watch.any(5000, 5000) { floatArrayOf(0f, 0f, 1f) })
    }
}
