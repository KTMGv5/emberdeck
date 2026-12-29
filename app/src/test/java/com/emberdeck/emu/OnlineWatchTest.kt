package com.emberdeck.emu

import com.emberdeck.emu.model.OnlineWatch
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class OnlineWatchTest {
    @Test
    fun saysOnceThatTheGameGoesOnline() {
        val watch = OnlineWatch()
        assertNull(watch.update(0, 0, "WiiLink WFC"))
        assertNull(watch.update(1, 100, "WiiLink WFC"))
        assertEquals("Connecting to WiiLink WFC…", watch.update(2, 200, "WiiLink WFC"))
        assertTrue(watch.isOnline)
        assertNull(watch.update(2, 300, "WiiLink WFC"))
        assertNull(watch.update(1, 400, "WiiLink WFC"))
        assertEquals("Disconnected from WiiLink WFC", watch.update(0, 60_000, "WiiLink WFC"))
        assertFalse(watch.isOnline)
        assertNull(watch.update(0, 60_100, "WiiLink WFC"))
    }

    @Test
    fun helpsWhenItEndsRightAway() {
        val watch = OnlineWatch()
        watch.update(2, 1000, "Wiimmfi")
        assertTrue("Online server" in watch.update(0, 9000, "Wiimmfi")!!)
        assertEquals("Connecting to Wiimmfi…", watch.update(2, 10_000, "Wiimmfi"))
    }
}
