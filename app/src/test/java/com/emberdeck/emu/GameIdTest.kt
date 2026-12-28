package com.emberdeck.emu

import com.emberdeck.emu.library.GameId
import com.emberdeck.emu.library.GameNames
import com.emberdeck.emu.library.GameSorter
import com.emberdeck.emu.model.ConsoleSystem
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import java.io.FileInputStream
import java.util.zip.CRC32

class GameIdTest {
    @get:Rule
    val tmp = TemporaryFolder()

    private fun crc(data: ByteArray) = "%08X".format(CRC32().apply { update(data) }.value)
    private fun file(data: ByteArray): File = tmp.newFile().apply { writeBytes(data) }
    private fun identify(system: ConsoleSystem, name: String, data: ByteArray, vararg known: String) =
        FileInputStream(file(data)).use { GameId.identify(system, name, it.channel, known.asSequence()) }

    private fun data(size: Int, vararg parts: Pair<Int, ByteArray>) = ByteArray(size) { (it * 7 + it / 251).toByte() }.also { all ->
        for ((at, part) in parts) part.copyInto(all, at)
    }

    private fun ints(vararg v: Int) = ByteArray(v.size * 4) { (v[it / 4] shr (it % 4 * 8)).toByte() }

    @Test
    fun anyFileNameWillDo() {
        val game = data(32768)
        assertEquals("Tetris (World) (Rev 1)", identify(ConsoleSystem.GBC, "0042.gb", game, "00000000\tOther", "${crc(game)}\tTetris (World) (Rev 1)"))
        assertNull(identify(ConsoleSystem.GBC, "Tetris.gb", game, "00000000\tOther"))
    }

    @Test
    fun headersOfCopiersDoNotMatter() {
        val game = data(65536)
        val known = "${crc(game)}\tThe Game (USA)"
        assertEquals("The Game (USA)", identify(ConsoleSystem.NES, "x.nes", "NES\u001A".toByteArray() + ByteArray(12) + game, known))
        assertEquals("The Game (USA)", identify(ConsoleSystem.SNES, "x.smc", ByteArray(512) + game, known))
        assertEquals("The Game (USA)", identify(ConsoleSystem.SNES, "x.sfc", game, known))
    }

    @Test
    fun n64GamesAreKnownInEveryByteOrder() {
        val game = data(65536, 0 to byteArrayOf(0x80.toByte(), 0x37, 0x12, 0x40))
        fun turned(by: Int) = ByteArray(game.size) { game[it xor by] }
        for ((type, copy) in listOf("z64" to game, "v64" to turned(1), "n64" to turned(3))) {
            assertEquals(type, "The Game (USA)", identify(ConsoleSystem.N64, "x.$type", copy, "${crc(game)}\tThe Game (USA)"))
            assertEquals(ConsoleSystem.N64 to type, FileInputStream(file(copy)).use { GameId.systemOf(it.channel) })
        }
    }

    @Test
    fun trimmedGamesAreStillKnown() {
        val full = data(131072).also { it.fill(-1, 100_000) }
        assertEquals("DS Game (USA)", identify(ConsoleSystem.NDS, "x.nds", full.copyOf(100_000), "${crc(full)}\tDS Game (USA)"))
    }

    @Test
    fun hacksKeepTheirOwnName() {
        val game = data(65536, 0xAC to "BPRE".toByteArray(), 0xBC to byteArrayOf(1))
        val known = arrayOf("BPRE\tPokemon - FireRed Version (USA, Europe)", "BPRE\tPokemon - FireRed Version (USA, Europe) (Rev 1)")
        for (own in listOf("Pokemon Unbound.gba", "Pokemon Radical Red (v4).gba")) assertNull(identify(ConsoleSystem.GBA, own, game, *known))
        for (same in listOf("1636 - Pokemon Fire Red (U)(Squirrels).gba", "pokemon_firered_usa.gba", "BPRE.gba", "rom.gba", "new game (2).gba", "disc1.gba", "Pokémon FireRed.gba")) {
            assertEquals(same, "Pokemon - FireRed Version (USA, Europe) (Rev 1)", identify(ConsoleSystem.GBA, same, game, *known))
        }
        assertFalse(GameId.agrees("Newer Super Mario Bros. Wii.wbfs", "SMNE", "New Super Mario Bros. Wii (USA)"))
    }

    @Test
    fun namesThatAreChecksumsSayNothing() {
        val game = data(65536, 0x0C to "CPUE".toByteArray(), 0x1E to byteArrayOf(1))
        val known = arrayOf("CPUE\tPlatinum (Europe)", "CPUE\tPlatinum (USA)", "CPUE\tPlatinum (USA) (Rev 1)")
        assertEquals("Platinum (USA) (Rev 1)", identify(ConsoleSystem.NDS, "a68b3bedf5c1e53556e41e59cdf396c20b331896.nds", game, *known))
        game[0x1E] = 10 // a changed game
        assertEquals("Platinum (USA)", identify(ConsoleSystem.NDS, "8d15cd443d4e83e20493c79d3f9dc408c4f51ae0.nds", game, *known))
    }

    @Test
    fun threeDsGamesAreKnownByTheirCode() {
        val part = data(0x1000, 0x100 to "NCCH".toByteArray(), 0x150 to "CTR-P-A2BA".toByteArray().copyOf(16))
        val cart = data(0x4000, 0x100 to "NCSD".toByteArray(), 0x120 to ints(0x4000 / 0x200)) + part
        val cia = data(0x2020 + 0x20, 0 to ints(0x2020, 0, 0xA00, 0x350, 0xB34)) + ByteArray(0xA00 + 0x380 + 0xB40) + part
        val known = arrayOf("A2BA\tPokemon Ultra Moon (Europe)", "A2BA\tPokemon Ultra Moon (USA)")
        for ((name, game) in listOf("a.3ds" to cart, "a.cxi" to part, "a.cia" to cia)) {
            assertEquals(name, "Pokemon Ultra Moon (USA)", identify(ConsoleSystem.N3DS, name, game, *known))
        }
        assertEquals("Pokemon Ultra Moon (Europe)", identify(ConsoleSystem.N3DS, "Pokemon Ultra Moon (Europe).3ds", cart, *known))
    }

    @Test
    fun discsAreToldApartByRevisionAndNumber() {
        val known = arrayOf("G4BE\tResident Evil 4 (USA) (Disc 1)", "G4BE\tResident Evil 4 (USA) (Disc 2)")
        val second = data(4096, 0x58 to "G4BE08".toByteArray() + byteArrayOf(1, 0))
        assertEquals("Resident Evil 4 (USA) (Disc 2)", identify(ConsoleSystem.WII, "re4.rvz", second, *known))
        val mario = data(4096, 0x200 to "SMNE01".toByteArray() + byteArrayOf(0, 1))
        assertEquals("Mario (USA) (Rev 1)", identify(ConsoleSystem.WII, "game.wbfs", mario, "SMNE\tMario (USA) (Rev 2)", "SMNE\tMario (USA) (Rev 1)"))
    }

    @Test
    fun theConsoleIsFoundWithoutAFileType() {
        fun type(data: ByteArray) = FileInputStream(file(data)).use { GameId.systemOf(it.channel) }?.second
        val logo = ints(0x51AEFF24)
        assertEquals("nes", type(data(20000, 0 to "NES\u001A".toByteArray())))
        assertEquals("gb", type(data(32768, 0x104 to ints(0x6666EDCE), 0x143 to byteArrayOf(0))))
        assertEquals("gbc", type(data(32768, 0x104 to ints(0x6666EDCE), 0x143 to byteArrayOf(0x80.toByte()))))
        assertEquals("gba", type(data(32768, 4 to logo, 0xB2 to byteArrayOf(0x96.toByte()))))
        assertEquals("gba", type(data(16384, 0 to byteArrayOf(0x2E, 0, 0, 0xEA.toByte()), 0xB2 to byteArrayOf(0x96.toByte(), 0))))
        assertEquals("nds", type(data(32768, 0xC0 to logo, 0x12 to byteArrayOf(0))))
        assertEquals("sfc", type(data(65536, 0x7FC0 to "A GAME               ".toByteArray(), 0x7FDC to ints(0x1234 or (0xEDCB shl 16)), 0x7FFD to byteArrayOf(0x80.toByte()))))
        assertEquals("min", type(data(65536, 0x2100 to "MN".toByteArray(), 0x21A4 to "NINTENDO".toByteArray())))
        assertEquals("rvz", type(data(4096, 0 to "RVZ\u0001".toByteArray())))
        assertNull(type(data(65536)))
        assertNull(type(ByteArray(65536)))
        assertNull(type(ByteArray(10)))
    }

    @Test
    fun onlyFilesWithoutARealTypeAreLookedAt() {
        for (name in listOf("game.bin", "game", "game.ROM", "Mr. Do! (USA)")) assertTrue(name, GameSorter.saysNothing(name))
        for (name in listOf("game.sav", "cover.png", "a.gba", "notes.txt", "a.zip")) assertFalse(name, GameSorter.saysNothing(name))
        assertEquals("game.gba", GameSorter.typed("game.bin", "gba"))
        assertEquals("Mr. Do! (USA).nes", GameSorter.typed("Mr. Do! (USA)", "nes"))
        assertEquals("game.nes", GameSorter.typed("game", "nes"))
    }

    @Test
    fun namesReadNaturally() {
        assertEquals("The Legend of Zelda - A Link to the Past", GameNames.spoken("Legend of Zelda, The - A Link to the Past (USA)"))
        assertEquals("Pokemon - HeartGold Version", GameNames.spoken("Pokemon - HeartGold Version (USA)"))
        assertEquals("Tetris", GameNames.spoken("Tetris (World) (Rev 1)"))
    }
}
