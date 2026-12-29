package com.emberdeck.emu

import com.emberdeck.emu.model.PublicRooms
import com.emberdeck.emu.model.WirelessRoom
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class PublicRoomsTest {
    private val list = PublicRooms.read(
        """{"rooms":[
        {"address":"192.0.2.1","port":24872,"name":"Quiet","netVersion":4,"maxPlayers":4,"hasPassword":true,"preferredGameName":"Mario Kart 7","players":[]},
        {"address":"192.0.2.2","port":5000,"name":"A | B\n ${'\u202e'}hunters","netVersion":4,"maxPlayers":2,"hasPassword":false,"preferredGameName":"MH4U",
         "players":[{"nickname":"a","gameName":"Monster Hunter 4 Ultimate","gameId":1},{"nickname":"b"}]},
        {"address":"192.0.2.3","port":24872,"name":"Old","netVersion":3},
        {"address":"http://bad/","port":1,"name":"Bad"}, {"address":"192.0.2.4","port":0,"name":"No port"}, 7, {},
        {"address":"192.0.2.5","port":24872}]}"""
    )

    @Test
    fun keepsWhatCanBeJoined() {
        assertEquals(listOf("192.0.2.2:5000", "192.0.2.5", "192.0.2.1"), list.map { it.room.toString() })
        val (hunters, bare, quiet) = list
        assertEquals("A | B hunters", hunters.name)
        assertTrue(hunters.full && !hunters.locked)
        assertEquals("now Monster Hunter 4 Ultimate", hunters.playing)
        assertEquals("", quiet.playing)
        assertEquals("192.0.2.5", bare.name) // most fields are missing
        assertFalse(bare.full)
        assertTrue(quiet.locked)
        assertEquals(WirelessRoom("192.0.2.1", WirelessRoom.PORT), quiet.room)
    }

    @Test
    fun findsRoomsForAGame() {
        val (hunters, bare, quiet) = list
        assertTrue(quiet.fits("Mario Kart 7 (Europe)"))
        assertTrue(hunters.fits("Monster Hunter 4 Ultimate")) // by what is played there
        assertFalse(quiet.fits("Monster Hunter 4 Ultimate"))
        assertFalse(bare.fits("Mario Kart 7"))
        assertFalse(quiet.fits("Pokémon X"))
    }

    @Test
    fun accentsDontMatter() {
        val rooms = PublicRooms.read("""{"rooms":[{"address":"192.0.2.1","port":24872,"name":"All Purpose Pokemon Room"}]}""")
        assertTrue(rooms.single().fits("Pokémon Omega Ruby"))
    }
}
