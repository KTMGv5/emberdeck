package com.emberdeck.emu

import com.emberdeck.emu.core.Homebrew
import com.emberdeck.emu.core.HomebrewGame
import com.emberdeck.emu.model.ConsoleSystem
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.ByteArrayOutputStream
import java.security.MessageDigest

class HomebrewTest {
    @Test
    fun listIsSound() {
        for (game in Homebrew.GAMES) {
            assertTrue(game.title, Regex("[0-9a-f]{64}").matches(game.sha256))
            assertTrue(game.address, game.address.startsWith("https://github.com/"))
            assertEquals(game.title, game.system, ConsoleSystem.detectFromFileName(game.fileName))
            assertTrue(game.license.isNotBlank() && game.maker.isNotBlank() && game.size > 0)
        }
        assertEquals(Homebrew.GAMES.size, Homebrew.GAMES.map { it.sha256 }.toSet().size)
    }

    @Test
    fun takesOnlyTheRightFile() {
        val data = ByteArray(200_000) { it.toByte() }
        val sum = MessageDigest.getInstance("SHA-256").digest(data).joinToString("") { "%02x".format(it) }
        val game = HomebrewGame("A", "B", ConsoleSystem.NDS, "", "MIT", "b/a", "1/a.nds", data.size, sum)
        val out = ByteArrayOutputStream()
        var last = 0
        Homebrew.copyChecked(data.inputStream(), out, game) { last = it }
        assertArrayEquals(data, out.toByteArray())
        assertEquals(100, last)
        for (wrong in listOf(data.copyOf(100), data + 1, data.clone().also { it[5] = 9 }))
            assertThrows(Homebrew.WrongFile::class.java) { Homebrew.copyChecked(wrong.inputStream(), ByteArrayOutputStream(), game) {} }
    }
}
