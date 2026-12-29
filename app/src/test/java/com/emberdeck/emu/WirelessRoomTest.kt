package com.emberdeck.emu

import com.emberdeck.emu.model.WirelessRoom
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class WirelessRoomTest {
    @Test
    fun readsAddresses() {
        assertEquals(WirelessRoom("192.168.1.42", 24872), WirelessRoom.of(" 192.168.1.42 "))
        assertEquals(WirelessRoom("room.example.org", 5000), WirelessRoom.of("room.example.org:5000"))
        for (bad in listOf("", ":5000", "a b", "host:", "host:0", "host:70000", "host:12x", "1:2:3", "-host", "http://host"))
            assertNull(bad, WirelessRoom.of(bad))
        for (text in listOf("room.example.org", "room.example.org:5000")) assertEquals(text, WirelessRoom.of(text).toString())
    }

    @Test
    fun namesAreWhatServersTake() {
        for (good in listOf("Anna", "Player 123", "a.b-c_d")) assertTrue(good, WirelessRoom.isName(good))
        for (bad in listOf("", "Bob", "Jürgen", "x".repeat(21))) assertFalse(bad, WirelessRoom.isName(bad))
    }

    @Test
    fun saysWhatWentWrong() {
        assertEquals("That isn't the room's password.", WirelessRoom.problem(17))
        assertEquals("The room couldn't be joined.", WirelessRoom.problem(12))
    }
}
