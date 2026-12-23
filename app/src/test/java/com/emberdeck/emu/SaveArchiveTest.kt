package com.emberdeck.emu

import com.emberdeck.emu.backup.SaveArchive
import com.emberdeck.emu.library.GameSorter
import com.emberdeck.emu.library.RomEntry
import com.emberdeck.emu.model.ConsoleSystem
import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class SaveArchiveTest {
    @get:Rule
    val tmp = TemporaryFolder()

    private val app by lazy { tmp.newFolder("app") }
    private val zip by lazy { File(tmp.root, "backup.zip") }
    private val title = "sdmc/Nintendo 3DS/0/0/title/00040000/001b5100"

    private fun put(path: String, text: String, time: Long = 1_700_000_000_000) = File(app, path).apply {
        parentFile!!.mkdirs()
        writeText(text)
        setLastModified(time)
    }

    private fun text(path: String) = File(app, path).takeIf { it.exists() }?.readText()

    private fun backUp() = SaveArchive.write(app, SaveArchive.collect(app), mapOf("library.json" to "[]"), zip.outputStream())

    private fun restore() = File(tmp.root, "unpacked").let { SaveArchive.install(it, SaveArchive.unpack(zip, it), app) }

    @Test
    fun onlyProgressIsBackedUp() {
        val wanted = listOf(
            "saves/gba_Fire.srm", "saves/gbc_Yellow.srm.SameBoy.rtc", "saves/User/Wii/title/00010000/534d4e45/data/wiimj2d.sav",
            "saves/User/GC/USA/Card A/game.gci", "saves/Azahar/$title/data/00000001/main",
            "saves/Azahar/sdmc/Nintendo 3DS/0/0/extdata/00000000/00001554/user/x", "states/gba_Fire.mgba.slot1.state"
        )
        val junk = listOf(
            "saves/User/Load/WiiSD.raw", "saves/User/Cache/a.cache", "saves/User/Wii/title/00010000/534d4e45/content/0.app",
            "saves/Azahar/$title/content/0.app", "saves/Azahar/shaders/x", "saves/3ds-replaced/Azahar/$title/data/main",
            "saves/melonDS DS/dldi_sd_card.bin", "saves/half.srm.tmp"
        )
        (wanted + junk).forEach { put(it, "x") }
        assertEquals(wanted.sorted(), SaveArchive.collect(app))
        assertFalse(SaveArchive.isProgress("saves/../library.json"))
    }

    @Test
    fun savesComeBackWithTheirTimes() {
        put("saves/gba_Fire.srm", "then", 1_600_000_001_000)
        backUp()
        put("saves/gba_Fire.srm", "now")
        put("saves/gba_Other.srm", "kept")
        restore()
        assertEquals("then", text("saves/gba_Fire.srm"))
        assertEquals(1_600_000_001_000, File(app, "saves/gba_Fire.srm").lastModified())
        assertEquals("kept", text("saves/gba_Other.srm"))
    }

    @Test
    fun newerStatesDoNotOverruleARestoredSave() {
        put("saves/gba_Fire.srm", "then")
        put("states/gba_Fire.libmgba.auto.state", "then")
        backUp()
        put("states/gba_Fire.libgpsp.auto.state", "now")
        put("states/gba_Fire.slot1.state", "picked by hand")
        put("states/gba_Fire Two.libmgba.auto.state", "another game")
        put("states/gba_Fire.2.libmgba.auto.state", "another game")
        restore()
        assertEquals(null, text("states/gba_Fire.libgpsp.auto.state"))
        assertEquals("picked by hand", text("states/gba_Fire.slot1.state"))
        assertEquals("another game", text("states/gba_Fire Two.libmgba.auto.state"))
        assertEquals("another game", text("states/gba_Fire.2.libmgba.auto.state"))
    }

    @Test
    fun a3dsSaveIsReplacedAsAWhole() {
        put("saves/Azahar/$title/data/00000001/main", "then")
        backUp()
        put("saves/Azahar/$title/data/00000001/main", "now")
        put("saves/Azahar/$title/data/00000001/extra", "now")
        put("saves/Azahar/$title/content/0.app", "the installed update")
        put("saves/Citra/$title/data/00000001/main", "now")
        put("saves/Citra/${title}1/data/00000001/main", "another game")
        restore()
        assertEquals("then", text("saves/Azahar/$title/data/00000001/main"))
        assertEquals(null, text("saves/Azahar/$title/data/00000001/extra"))
        assertEquals("the installed update", text("saves/Azahar/$title/content/0.app"))
        assertEquals(null, text("saves/Citra/$title/data/00000001/main"))
        assertEquals("another game", text("saves/Citra/${title}1/data/00000001/main"))
    }

    @Test
    fun aDamagedBackupChangesNothing() {
        put("saves/gba_Fire.srm", "then".repeat(5000))
        backUp()
        zip.writeBytes(zip.readBytes().also { for (i in 200..230) it[i] = 1 })
        put("saves/gba_Fire.srm", "now")
        assertTrue(runCatching { restore() }.isFailure)
        assertEquals("now", text("saves/gba_Fire.srm"))
    }

    @Test
    fun olderBackupsAreThinnedOut() {
        val names = (20 downTo 11).flatMap { day -> (9 downTo 6).map { "2026-12-$day 0$it" } }
        val keep = SaveArchive.toKeep(names) { it.take(10) }
        assertEquals(names.take(5) + (18 downTo 14).map { "2026-12-$it 09" }, names.filter { it in keep })
    }

    @Test
    fun playtimeReturnsForGamesHereAndThoseStillToCome() {
        fun game(id: String, name: String, seconds: Long) = RomEntry(
            id = id, title = name, fileName = "$name.gba", path = "/old/$name.gba", system = ConsoleSystem.GBA,
            sizeBytes = 1, addedAt = 1, playSeconds = seconds
        )
        val (games, ids) = GameSorter.restore(
            listOf(game("new", "Fire", 5)), listOf(game("old", "Fire", 60).copy(favorite = true), game("gone", "Leaf", 70))
        )
        assertEquals(mapOf("old" to "new", "gone" to "gone"), ids)
        assertEquals(listOf(60L, 70L), games.map { it.playSeconds })
        assertTrue(games[0].favorite)
        val file = com.emberdeck.emu.library.FoundFile(listOf("GBA"), "Leaf.gba", 1, "content://leaf")
        val back = GameSorter.merge(games, listOf(file), 9) { "fresh" }.single { it.fileName == "Leaf.gba" }
        assertEquals("gone", back.id)
        assertFalse(back.missing)
        assertEquals(70L, back.playSeconds)
    }
}
