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
        assertEquals(ConsoleSystem.N64, GameSorter.systemOfFolder("Nintendo 64"))
        assertEquals(ConsoleSystem.GW, GameSorter.systemOfFolder("Game and Watch"))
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

    private fun game(id: String, title: String, path: String, played: Long = 0, saveName: String? = null) = RomEntry(
        id, title, GameSorter.safeName(path.substringAfterLast('/')), path, ConsoleSystem.GBA, 5, 1,
        lastPlayedAt = played, address = "content://$id", saveName = saveName
    )

    @Test
    fun noTwoGamesShareASave() {
        // The same name in two folders, two names that become equal, and two types of file
        val all = GameSorter.nameSaves(merge(emptyList(), "GBA/a.gba", "GBA/Hacks/a.gba", "GBA/b&.gba", "GBA/b+.gba", "NES/c.nes", "NES/c.fds", "GBA/c.gba"))
        assertEquals(7, all.size)
        assertEquals(7, all.map { it.system to it.saves }.toSet().size)
        assertEquals("a", all.first { it.path.endsWith("GBA/a.gba") }.saves)
        assertEquals("c", all.first { it.fileName == "c.gba" }.saves) // another console's c is no clash
    }

    @Test
    fun aSaveStaysWithTheGamePlayedLast() {
        val before = listOf(game("1", "a", "/emberdeck-games/GBA/a.gba", played = 10), game("2", "a", "/emberdeck-games/GBA/Hacks/a.gba", played = 20))
        val named = GameSorter.nameSaves(before)
        assertEquals("a", named[1].saves)
        assertTrue(named[0].saves.matches(Regex("a-[0-9a-f]{8}")))
        assertEquals(named, GameSorter.nameSaves(named))
        // Whatever happens to the files later, and whoever is played
        val moved = merge(named, "GBA/Hacks/a.gba", "GBA/Old/a.gba")
        assertEquals(named.associate { it.id to it.saves }, moved.associate { it.id to it.saves })
    }

    @Test
    fun aNewGameDoesNotTakeOverOneOfAnotherName() {
        val first = GameSorter.nameSaves(merge(emptyList(), "GBA/a+.gba"))
        // It comes first and would get the other one's place
        val both = GameSorter.nameSaves(merge(first, "GBA/a&.gba", "GBA/a+.gba"))
        assertEquals(first[0].id, both.first { it.title == "a+" }.id)
        assertEquals("a_", both.first { it.title == "a+" }.saves)
        assertTrue(both.first { it.title == "a&" }.saves.startsWith("a_-"))
        // Nor when the old one is gone
        assertEquals(2, merge(first, "GBA/a&.gba").size)
    }

    @Test
    fun aPatchedGameDoesNotHideTheOriginal() {
        val patched = RomEntry("p", "a", "a.gba", "/data/roms/gba/a.gba", ConsoleSystem.GBA, 7, 1)
        assertEquals(2, merge(listOf(patched), "GBA/a.gba").size)
    }

    @Test
    fun aBackupKnowsWhichSaveIsWhose() {
        val old = GameSorter.nameSaves(listOf(game("1", "a", "/emberdeck-games/GBA/a.gba", 10), game("2", "a", "/emberdeck-games/GBA/Hacks/a.gba", 20)))
        // Installed again, where the first one found gets the plain name
        val fresh = GameSorter.nameSaves(merge(emptyList(), "GBA/a.gba", "GBA/Hacks/a.gba", "GBA/New/a.gba"))
        val (games, ids) = GameSorter.restore(fresh, old)
        assertEquals(3, games.size)
        assertEquals(old[0].saves, games.first { it.id == ids["1"] }.saves)
        assertEquals("/emberdeck-games/GBA/a.gba", games.first { it.id == ids["1"] }.path)
        assertEquals("a", games.first { it.id == ids["2"] }.saves)
        assertEquals(3, games.map { it.saves }.toSet().size)
    }

    @Test
    fun numbersGoBeforeTheType() {
        assertEquals(listOf("a.b.gba", "a.b (2).gba", "a.b (3).gba"), GameSorter.numbered("a.b.gba").take(3).toList())
    }
}
