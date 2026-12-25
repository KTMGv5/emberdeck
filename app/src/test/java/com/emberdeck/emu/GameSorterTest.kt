package com.emberdeck.emu

import com.emberdeck.emu.library.FoundFile
import com.emberdeck.emu.library.GameSorter
import com.emberdeck.emu.library.RomEntry
import com.emberdeck.emu.library.ScanResult
import com.emberdeck.emu.model.ConsoleSystem
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class GameSorterTest {
    private var ids = 0
    private fun file(path: String) = path.split('/').let { FoundFile(it.dropLast(1), it.last(), 5, "content://$path") }
    private fun merge(library: List<RomEntry>, vararg paths: String) =
        GameSorter.merge(library, paths.map(::file), 100) { "id${ids++}" }

    @Test
    fun everyConsoleFolderWeMakeIsRecognised() {
        for (system in ConsoleSystem.available) assertEquals(system, GameSorter.systemOfFolder(system.shortName))
        assertEquals(ConsoleSystem.GBC, GameSorter.systemOfFolder(" Game Boy "))
        assertNull(GameSorter.systemOfFolder("Hacks"))
    }

    @Test
    fun aFolderForOneConsoleGetsNoOthersInside() {
        assertEquals(BuildConfig.HAS_3DS_AND_WII, GameSorter.isConsoleFolder("primary:Roms/3DS"))
        assertTrue(GameSorter.isConsoleFolder("1234-ABCD:gba"))
        assertFalse(GameSorter.isConsoleFolder("primary:Roms"))
    }

    @Test
    fun saysWhenGamesAreAlreadyThere() {
        assertEquals("No games in Roms yet.", GameSorter.describe(ScanResult(0, 0, 0), "Roms"))
        assertEquals("No new games. All 7 games in Roms are already in your library.", GameSorter.describe(ScanResult(0, 7, 0), "Roms"))
        assertEquals("Found 1 new game\n1 zipped file needs to be unpacked first.", GameSorter.describe(ScanResult(1, 7, 1), "Roms"))
    }

    @Test
    fun sortsByFolderThenByType() {
        assertEquals(ConsoleSystem.WII, GameSorter.systemOf(file("Wii/RPG/disc.iso")))
        assertEquals(ConsoleSystem.GBC, GameSorter.systemOf(file("NES/lost.gbc")))
        assertEquals(ConsoleSystem.GBA, GameSorter.systemOf(file("a.GBA")))
        assertNull(GameSorter.systemOf(file("GBA/readme.txt")))
        assertNull(GameSorter.systemOf(file("GBA/a.zip")))
    }

    @Test
    fun movedAndReturningGamesKeepTheirHistory() {
        val first = merge(emptyList(), "GBA/a.gba").map { it.copy(favorite = true, playSeconds = 9) }
        val moved = merge(first, "GBA/Best/a.gba").single()
        assertEquals("/emberdeck-games/GBA/Best/a.gba", moved.path)
        assertEquals("content://GBA/Best/a.gba", moved.address)
        assertTrue(moved.favorite && moved.id == first[0].id)

        val gone = merge(listOf(moved)).single()
        assertTrue(gone.missing)
        val back = merge(listOf(gone), "GBA/a.gba").single()
        assertFalse(back.missing)
        assertEquals(9, back.playSeconds)
    }

    @Test
    fun importedGamesAreListedOnceAndLeftAlone() {
        val imported = RomEntry("x", "A & B", "A _ B.gba", "/data/roms/gba/A _ B.gba", ConsoleSystem.GBA, 5, 1)
        assertEquals(listOf(imported), merge(listOf(imported), "GBA/A & B.gba"))
        assertEquals(2, merge(listOf(imported), "GBA/A & B.gba", "GBA/c.gba").size)
    }

    @Test
    fun namesThatBecomeEqualStayApart() {
        val both = merge(emptyList(), "GBA/a&.gba", "GBA/a+.gba")
        assertEquals(2, both.map { it.path }.toSet().size)
    }

    @Test
    fun sharedFoldersGetAFolderOfTheirOwn() {
        assertTrue(GameSorter.isSharedFolder("primary:"))
        assertTrue(GameSorter.isSharedFolder("primary:Documents"))
        assertFalse(GameSorter.isSharedFolder("primary:Emberdeck"))
    }
}
