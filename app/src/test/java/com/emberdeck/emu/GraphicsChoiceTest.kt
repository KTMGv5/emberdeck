package com.emberdeck.emu

import android.app.ApplicationExitInfo
import com.emberdeck.emu.core.GraphicsChoice
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class GraphicsChoiceTest {
    @Test
    fun onlyCrashesCountAgainstVulkan() {
        assertTrue(GraphicsChoice.wasCrash(ApplicationExitInfo.REASON_CRASH_NATIVE))
        assertTrue(GraphicsChoice.wasCrash(ApplicationExitInfo.REASON_ANR))
        assertTrue(GraphicsChoice.wasCrash(null))
        // Swiped away, updated, or killed for its memory
        assertFalse(GraphicsChoice.wasCrash(ApplicationExitInfo.REASON_USER_REQUESTED))
        assertFalse(GraphicsChoice.wasCrash(ApplicationExitInfo.REASON_PACKAGE_UPDATED))
        assertFalse(GraphicsChoice.wasCrash(ApplicationExitInfo.REASON_LOW_MEMORY))
    }
}
