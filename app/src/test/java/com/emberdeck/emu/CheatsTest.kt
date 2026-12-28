package com.emberdeck.emu

import com.emberdeck.emu.cheats.CheatCodes
import com.emberdeck.emu.library.GameNames
import com.emberdeck.emu.model.ConsoleSystem.GBA
import com.emberdeck.emu.model.ConsoleSystem.GBC
import com.emberdeck.emu.model.ConsoleSystem.N64
import com.emberdeck.emu.model.ConsoleSystem.NDS
import com.emberdeck.emu.model.ConsoleSystem.NES
import com.emberdeck.emu.model.ConsoleSystem.SNES
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class CheatsTest {
    @Test
    fun codesAreHandedOverTheWayCoresWantThem() {
        assertEquals(listOf("SXIOPO", "075A:09"), CheatCodes.parse(NES, "sxiopo + 075a:09"))
        assertEquals(listOf("8000?12:34"), CheatCodes.parse(NES, "8000?12:34"))
        assertEquals(listOf("7E0DBE63", "DD62-6DAF"), CheatCodes.parse(SNES, "7E0DBE:63\ndd62-6daf"))
        assertEquals(listOf("010238CD", "00A-17B-C49"), CheatCodes.parse(GBC, "010238CD 00a-17b-c49"))
        assertEquals(listOf("82025840+0044+72023D74+9A84"), CheatCodes.parse(GBA, "82025840 0044\n72023D749A84"))
        assertEquals(listOf("94000130+FCFF0000"), CheatCodes.parse(NDS, "94000130 fcff0000"))
        assertEquals(listOf("D00556A8+0000+8033B21E+0064"), CheatCodes.parse(N64, "D00556A8 0000\n8033B21E0064"))
    }

    @Test
    fun otherTextIsTurnedDown() {
        for ((system, text) in listOf(NES to "hello", SNES to "7E0DBE", GBC to "01??DCC4", GBA to "82025840", NDS to "94000130 0044", N64 to "8033B21E 00000064", NES to " ")) {
            assertEquals("$system $text", null, CheatCodes.parse(system, text))
        }
    }

    @Test
    fun gamesAreFoundDespiteOtherSpelling() {
        val names = listOf(
            "New Super Mario Bros. Wii (Europe)", "New Super Mario Bros. Wii (USA) (En,Fr,Es) (Rev 1)", "New Super Mario Bros. Wii (USA)",
            "Legend of Zelda, The - The Minish Cap (USA)", "Mortal Kombat II (USA) (Beta) [b]", "Mortal Kombat II (USA)",
            "Mortal Kombat II (USA) (Rev 1)", "Mortal Kombat II - Kyuukyoku Shinken (Japan) (En)", "Pokemon - FireRed Version (USA, Europe) (Rev 1)"
        )
        fun best(title: String) = GameNames.match(title, names).firstOrNull()
        assertEquals("New Super Mario Bros. Wii (USA) (En,Fr,Es) (Rev 1)", best("New Super Mario Bros. Wii (USA) (En_Fr_Es) (Rev 1)"))
        assertEquals("New Super Mario Bros. Wii (USA)", best("New Super Mario Bros. Wii (USA) (En_Fr_Es)"))
        assertEquals("New Super Mario Bros. Wii (USA)", best("New Super Mario Bros Wii"))
        assertEquals("Legend of Zelda, The - The Minish Cap (USA)", best("The Legend of Zelda - The Minish Cap"))
        assertEquals("Mortal Kombat II (USA) (Rev 1)", best("Mortal Kombat II (USA) (Rev 1)"))
        assertEquals("Mortal Kombat II (USA)", best("Mortal Kombat II (USA)"))
        assertEquals(null, best("Mortal Kombat"))
        assertTrue(GameNames.isOtherVersion("Pokemon - FireRed Version (USA)", names.last()))
        assertFalse(GameNames.isOtherVersion("Mortal Kombat II (USA)", "Mortal Kombat II (USA, Europe) (Game Genie)"))
    }

    @Test
    fun listsOfAllCheatDevicesAreUsed() {
        val names = listOf("Yellow (USA, Europe) (GBC,SGB Enhanced)", "Yellow (USA, Europe) (Game Genie)", "Yellow (USA, Europe) (GameShark)", "Yellow (Japan) (GameShark)", "Yellow (Japan)")
        assertEquals(names.take(3).toSet(), GameNames.matchCheats("Yellow (USA_ Europe) (CGB_SGB Enhanced)", names).toSet())
    }

    @Test
    fun codesOfAnotherRevisionAreNotMixedIn() {
        val names = listOf("Yellow (USA)", "Yellow (USA) (Rev 1) (Game Genie)", "Yellow (USA) (Code Breaker)")
        assertEquals(setOf(names[0], names[2]), GameNames.matchCheats("Yellow (USA)", names).toSet())
        assertEquals(setOf(names[1], names[2]), GameNames.matchCheats("Yellow (USA) (Rev 1)", names).toSet())
    }
}
