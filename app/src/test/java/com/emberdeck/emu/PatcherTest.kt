package com.emberdeck.emu

import com.emberdeck.emu.patch.PatchProblem
import com.emberdeck.emu.patch.Patcher
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.ByteArrayOutputStream
import java.util.zip.CRC32
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

class PatcherTest {
    @get:Rule
    val folder = TemporaryFolder()

    private fun game(seed: Int, size: Int): ByteArray {
        var x = seed
        return ByteArray(size) { x = (x * 1103515245 + 12345) and 0x7FFFFFFF; (x shr 16).toByte() }
    }

    private var outcome: Patcher.Outcome? = null

    private fun patch(patch: ByteArray, game: ByteArray, header: Boolean = false): ByteArray {
        val source = folder.newFile().apply { writeBytes(game) }
        val out = folder.newFile()
        outcome = source.inputStream().use { Patcher.apply(patch, it.channel, out, header) }
        return out.readBytes()
    }

    private fun problem(patch: ByteArray, game: ByteArray) = assertThrows(PatchProblem::class.java) { patch(patch, game) }.message.orEmpty()

    private fun bytes(vararg all: Any) = ByteArrayOutputStream().apply {
        for (a in all) when (a) {
            is String -> write(a.toByteArray())
            is Int -> write(a)
            is ByteArray -> write(a)
        }
    }.toByteArray()

    private fun number(value: Long) = ByteArrayOutputStream().apply {
        var v = value
        while (true) {
            val x = (v and 0x7F).toInt()
            v = v shr 7
            if (v == 0L) { write(x or 0x80); break }
            write(x)
            v--
        }
    }.toByteArray()

    private fun sum(data: ByteArray) = CRC32().apply { update(data) }.value.let { v -> ByteArray(4) { (v shr (8 * it)).toByte() } }
    private fun sealed(body: ByteArray, from: ByteArray, to: ByteArray) = bytes(body, sum(from), sum(to)).let { bytes(it, sum(it)) }

    private fun ups(from: ByteArray, to: ByteArray): ByteArray {
        val out = ByteArrayOutputStream()
        out.write(bytes("UPS1", number(from.size.toLong()), number(to.size.toLong())))
        fun x(i: Int) = (from.getOrElse(i) { 0 }.toInt() xor to.getOrElse(i) { 0 }.toInt())
        var last = 0
        var i = 0
        val end = maxOf(from.size, to.size)
        while (i < end) {
            if (x(i) == 0) { i++; continue }
            out.write(number((i - last).toLong()))
            while (i < end && x(i) != 0) out.write(x(i++))
            out.write(0)
            last = ++i
        }
        return sealed(out.toByteArray(), from, to)
    }

    @Test
    fun ips() {
        val from = game(3, 1000)
        val patch = bytes("PATCH", 0, 0, 10, 0, 3, "abc", 0, 3, 0xE8, 0, 0, 0, 5, 7, "EOF")
        val to = from.copyOf(1005).also { "abc".toByteArray().copyInto(it, 10); it.fill(7, 1000, 1005) }
        assertArrayEquals(to, patch(patch, from))
        assertEquals(Patcher.Outcome.UNCHECKED, outcome)
        assertArrayEquals(to.copyOf(500), patch(bytes(patch, 0, 1, 0xF4), from)) // cut to 500 bytes
        assertTrue("damaged" in problem(patch.copyOf(patch.size - 4), from))
    }

    @Test
    fun upsBothLongerAndShorter() {
        val small = game(3, 5000)
        val big = game(3, 7000).also { it[17] = 1; it[18] = 2; it[4999] = 9 }
        for ((from, to) in listOf(small to big, big to small)) {
            assertArrayEquals(to, patch(ups(from, to), from))
            assertEquals(Patcher.Outcome.CHECKED, outcome)
            assertTrue("another version" in problem(ups(from, to), game(4, from.size)))
            assertTrue("already" in problem(ups(from, to), to))
        }
    }

    @Test
    fun bpsWithAllItsKindsOfCopies() {
        val from = game(5, 3000)
        val to = bytes(from.copyOfRange(0, 100), "new text", from.copyOfRange(2000, 2500), ByteArray(300) { 'x'.code.toByte() }, from.copyOfRange(1000, 1100))
        fun go(kind: Int, length: Int) = number(((length - 1L) shl 2) or kind.toLong())
        fun step(by: Int) = number((Math.abs(by).toLong() shl 1) or (if (by < 0) 1 else 0))
        val patch = sealed(bytes(
            "BPS1", number(3000), number(to.size.toLong()), number(4), "info",
            go(0, 100), go(1, 8), "new text", go(2, 500), step(2000), go(1, 1), "x", go(3, 299), step(608), go(2, 100), step(-1500)
        ), from, to)
        assertArrayEquals(to, patch(patch, from))
        assertTrue("another version" in problem(patch, game(6, 3000)))
        assertTrue("damaged" in problem(patch.also { it[30] = (it[30] + 1).toByte() }, from))
    }

    /** Made with xdelta3 from the same two files. */
    @Test
    fun xdelta() {
        val from = game(1, 120000)
        val text = (0 until 1200).joinToString("") { "Line ${it * 7919 % 1000} of a translated story. " }
        val to = bytes(from.copyOfRange(0, 30000), "HELLO", from.copyOfRange(30010, 60000), text, from.copyOfRange(50000, 120000), ByteArray(3000))
        fun file(name: String) = javaClass.getResourceAsStream("/patches/$name.xdelta")!!.readBytes()
        for (name in listOf("plain", "lzma")) {
            assertArrayEquals(name, to, patch(file(name), from))
            assertEquals(Patcher.Outcome.CHECKED, outcome)
            assertTrue(name, "another version" in problem(file(name), game(2, 120000)))
            for (cut in listOf(5, 20, 500, file(name).size - 3)) problem(file(name).copyOf(cut), from)
        }
        assertTrue("rare way" in problem(file("djw"), from))
    }

    @Test
    fun snesGamesWithAHeaderFindTheirPatch() {
        val from = game(8, 32768)
        val to = from.copyOf().also { it[5] = 1 }
        assertArrayEquals(to, patch(ups(from, to), bytes(ByteArray(512), from), header = true))
    }

    @Test
    fun zipsWithOnePatch() {
        fun zip(vararg names: String) = ByteArrayOutputStream().also { out ->
            ZipOutputStream(out).use { zip ->
                for (name in names) {
                    zip.putNextEntry(ZipEntry(name))
                    zip.write(if (name.endsWith("ips")) bytes("PATCH", "EOF") else bytes("Read me first"))
                }
            }
        }.toByteArray()
        assertEquals("b.ips", Patcher.unpack("a.zip", zip("readme.txt", "x/b.ips")).first)
        assertTrue("no patch" in assertThrows(PatchProblem::class.java) { Patcher.unpack("a.zip", zip("readme.txt")) }.message!!)
        assertTrue("2 patches" in assertThrows(PatchProblem::class.java) { Patcher.unpack("a.zip", zip("a.ips", "b.ips")) }.message!!)
        assertThrows(PatchProblem::class.java) { Patcher.unpack("a.gba", game(1, 100)) }
    }
}
