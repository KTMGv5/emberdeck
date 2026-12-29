package com.emberdeck.emu

import com.emberdeck.emu.core.Updates
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class UpdatesTest {
    @Test
    fun knowsWhichVersionIsNewer() {
        assertTrue(Updates.isNewer("v1.0.0-beta.10", "1.0.0-beta.9"))
        assertTrue(Updates.isNewer("1.0.0", "1.0.0-beta.99"))
        assertTrue(Updates.isNewer("1.0.1-beta.1", "1.0.0"))
        assertTrue(Updates.isNewer("1.10.0", "1.9.5"))
        for (old in listOf("1.0.0-beta.9", "v1.0.0-beta.8", "0.9.9", "nonsense", "", "1.0", "1.0.0-beta.9-test")) assertFalse(old, Updates.isNewer(old, "1.0.0-beta.9"))
        assertFalse(Updates.isNewer("1.0.0-beta.9", "1.0.0"))
    }

    @Test
    fun tellsWhatIsNew() {
        val notes = "Intro\r\n\r\n## What's new\r\n\r\n- **Bigger** screens\r\n- More\r\n\r\n### Earlier\r\n\r\n- Old\r\n\r\n## Install\r\n\r\nDo it"
        assertEquals("• Bigger screens\n• More", Updates.news(notes))
        assertEquals("", Updates.news("No such part"))
        assertTrue(Updates.news("## What's new\n" + "word ".repeat(500)).length <= 901)
        assertEquals("beta 9", Updates.name("1.0.0-beta.9"))
        assertEquals("1.0.0", Updates.name("1.0.0"))
    }
}
