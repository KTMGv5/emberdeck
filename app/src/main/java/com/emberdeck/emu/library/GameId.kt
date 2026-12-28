package com.emberdeck.emu.library

import com.emberdeck.emu.model.ConsoleSystem
import java.io.IOException
import java.nio.ByteBuffer
import java.nio.channels.FileChannel
import java.text.Normalizer
import java.util.zip.CRC32

/** Finds out what a game file is by its content, whatever it is called. */
object GameId {
    /** [known] has a line "<key><tab><name>" for every game of the console, see cores/games.py. */
    fun identify(system: ConsoleSystem, fileName: String, file: FileChannel, known: Sequence<String>): String? {
        val sums = when (system) {
            ConsoleSystem.NES, ConsoleSystem.SNES, ConsoleSystem.GBC, ConsoleSystem.GBA, ConsoleSystem.NDS,
            ConsoleSystem.N64, ConsoleSystem.VB, ConsoleSystem.MINI -> sums(system, file)
            else -> emptyList() // gigabytes, and often repacked
        }
        val inside = codeOf(system, fileName, file)
        var bySum: String? = null
        val byCode = mutableListOf<String>()
        for (line in known) {
            val key = line.substringBefore('\t')
            if (key in sums) bySum = line.substringAfter('\t')
            else if (key == inside?.code) byCode += line.substringAfter('\t')
        }
        if (bySum != null) return bySum
        if (inside == null) return null
        val name = byCode.sortedWith(
            compareByDescending<String> { inside.fits(it) }.thenBy { GameNames.match(ownName(fileName), byCode).indexOf(it).let { n -> if (n < 0) 99 else n } }
                .thenByDescending { "(USA" in it }
        ).firstOrNull() ?: return null
        return name.takeIf { agrees(fileName, inside.code, it) }
    }

    private class Inside(val code: String, val revision: Int? = null, val disc: Int? = null) {
        fun fits(name: String): Int {
            val rev = Regex("\\(Rev (\\d+)\\)").find(name)?.groupValues?.get(1)?.toInt() ?: 0
            val number = Regex("\\(Disc (\\d+)\\)").find(name)?.groupValues?.get(1)?.toInt() ?: 1
            return (if (disc == null || disc + 1 == number) 2 else 0) + (if (revision == null || revision == rev) 1 else 0)
        }
    }

    /** Some files are named after their checksum, which says nothing. */
    private fun ownName(fileName: String) =
        fileName.substringBeforeLast('.').takeUnless { it.matches(Regex("[0-9a-fA-F]{8,}")) }.orEmpty()

    /**
     * Fan-made games keep the code of the one they are made from. So a file with a name of its own,
     * like "Pokemon Unbound", isn't believed to be what its code says.
     */
    fun agrees(fileName: String, code: String, name: String): Boolean {
        val text = plain(ownName(fileName).replace(Regex("[(\\[].*?[)\\]]"), " "))
        val words = Regex("[a-z]{3,}").findAll(text).map { it.value }.filter { it !in fillers && it != code.lowercase() }.toList()
        val title = plain(name.substringBefore(" ("))
        val titleWords = Regex("[a-z]{2,}").findAll(title).map { it.value }.toSet()
        fun squeezed(s: String) = s.filter { it.isLetterOrDigit() }
        return words.all { it in titleWords } || words.joinToString("").let { it.length >= 6 && it in squeezed(title) }
    }

    private val fillers = setOf(
        "rom", "game", "the", "decrypted", "encrypted", "trimmed", "usa", "eur", "jpn", "nds", "gba", "wii", "cci", "piratelegit", "standard", "backup", "copy",
        "disc", "disk", "iso", "file", "image", "dump", "untitled", "download", "wiigame", "dsgame", "gbagame", "test", "new", "gamecube", "nintendo"
    )

    private fun plain(s: String) = Normalizer.normalize(s, Normalizer.Form.NFD).filter { it.code < 128 }.lowercase()

    /* ---- Checksums ---- */

    private fun sums(system: ConsoleSystem, file: FileChannel): List<String> {
        val start = when {
            system == ConsoleSystem.NES && file.text(0, 3) == "NES" -> if (file.byte(6) and 4 != 0) 16L + 512 else 16L
            system == ConsoleSystem.NES && file.text(0, 3) == "FDS" -> 16L
            system == ConsoleSystem.SNES && file.size() % 1024 == 512L -> 512L // from an old copying device
            else -> 0L
        }
        val crc = CRC32()
        val order = if (system == ConsoleSystem.N64) n64Order(file) else null
        val buffer = ByteBuffer.allocateDirect(1 shl 20)
        var at = start
        while (true) {
            buffer.clear()
            while (buffer.hasRemaining() && file.read(buffer, at + buffer.position()) > 0) Unit
            if (buffer.position() == 0) break
            at += buffer.position()
            buffer.flip()
            if (order != null) reorder(buffer, order)
            crc.update(buffer)
        }
        val found = mutableListOf(hex(crc))
        // Trimmed files lack the empty end of the cartridge
        val full = java.lang.Long.highestOneBit(maxOf(1, at - 1)) shl 1
        if ((system == ConsoleSystem.NDS || system == ConsoleSystem.GBA) && full != at && full <= 1L shl 29) {
            val blank = ByteArray(1 shl 16) { 0xFF.toByte() }
            var left = full - at
            while (left > 0) {
                val n = minOf(left, blank.size.toLong()).toInt()
                crc.update(blank, 0, n)
                left -= n
            }
            found += hex(crc)
        }
        return found
    }

    /** N64 games were copied with three devices, which each put the bytes in another order. */
    private fun n64Order(file: FileChannel): Int? = when (file.int(0)) {
        0x12408037L -> 1 // .v64: every two swapped
        0x80371240L -> 3 // .n64: every four turned round
        else -> null
    }

    private fun reorder(buffer: ByteBuffer, order: Int) {
        val bytes = ByteArray(buffer.remaining()).also { buffer.duplicate().get(it) }
        for (i in bytes.indices) (i xor order).let { if (it < bytes.size) buffer.put(i, bytes[it]) }
    }

    private fun hex(crc: CRC32) = "%08X".format(crc.value)

    /* ---- Codes inside the games ---- */

    private fun codeOf(system: ConsoleSystem, fileName: String, file: FileChannel): Inside? = when (system) {
        ConsoleSystem.GBA -> Inside(file.text(0xAC, 4), file.byte(0xBC))
        ConsoleSystem.NDS -> Inside(file.text(0x0C, 4), file.byte(0x1E))
        ConsoleSystem.N3DS -> threeDsCode(file)?.let { Inside(it) }
        ConsoleSystem.WII -> discStart(fileName)?.let { Inside(file.text(it, 4), file.byte(it + 7), file.byte(it + 6)) }
        else -> null
    }?.takeIf { it.code.matches(Regex("[A-Z0-9]{4}")) }

    /** Plain discs begin with their header, WBFS has it after its own sector, RVZ/WIA inside theirs. */
    private fun discStart(fileName: String): Long? = when (fileName.substringAfterLast('.').lowercase()) {
        "rvz", "wia" -> 0x58
        "wbfs" -> 0x200
        "iso" -> 0
        else -> null
    }

    /** From a name like CTR-P-A2BA in the header of the game's first part. */
    private fun threeDsCode(file: FileChannel): String? {
        val part = when {
            file.text(0x100, 4) == "NCSD" -> file.int(0x120) * 0x200L
            file.text(0x100, 4) == "NCCH" -> 0L
            file.int(0) == 0x2020L -> { // CIA: certificates, ticket and list of contents come first
                fun padded(size: Long) = (size + 63) / 64 * 64
                padded(0x2020) + padded(file.int(8)) + padded(file.int(12)) + padded(file.int(16))
            }
            else -> return null
        }
        if (file.text(part + 0x100, 4) != "NCCH") return null
        return file.text(part + 0x150, 16).trimEnd('\u0000').substringAfterLast('-')
    }

    /* ---- Which console a file is for ---- */

    /** The console and the usual file type, for files whose type says nothing. */
    fun systemOf(file: FileChannel): Pair<ConsoleSystem, String>? = try {
        when {
            file.text(0, 4) == "NES\u001A" -> ConsoleSystem.NES to "nes"
            file.text(0, 4) == "FDS\u001A" || file.text(1, 14) == "*NINTENDO-HVC*" -> ConsoleSystem.NES to "fds"
            file.int(0x104) == 0x6666EDCEL -> ConsoleSystem.GBC to (if (file.byte(0x143) and 0x80 != 0) "gbc" else "gb")
            file.int(0xC0) == 0x51AEFF24L && file.byte(0x12) <= 3 -> ConsoleSystem.NDS to "nds"
            // Begins with a jump; fan-made games may lack the logo
            file.byte(0xB2) == 0x96 && (file.int(0x04) == 0x51AEFF24L || file.byte(3) == 0xEA && file.byte(0xB3) == 0) -> ConsoleSystem.GBA to "gba"
            file.text(0x100, 4) == "NCSD" -> ConsoleSystem.N3DS to "3ds"
            file.text(0x100, 4) == "NCCH" -> ConsoleSystem.N3DS to "cxi"
            file.text(0, 3) == "RVZ" -> ConsoleSystem.WII to "rvz"
            file.text(0, 4) == "WBFS" -> ConsoleSystem.WII to "wbfs"
            file.int(0x18) == 0xA39E1C5DL || file.int(0x1C) == 0x3D9F33C2L -> ConsoleSystem.WII to "iso"
            file.int(0) == 0x40123780L -> ConsoleSystem.N64 to "z64"
            file.int(0) == 0x12408037L -> ConsoleSystem.N64 to "v64"
            file.int(0) == 0x80371240L -> ConsoleSystem.N64 to "n64"
            file.text(0x2100, 2) == "MN" && file.text(0x21A4, 8) == "NINTENDO" -> ConsoleSystem.MINI to "min"
            isSnes(file) -> ConsoleSystem.SNES to "sfc"
            else -> null
        }
    } catch (_: IOException) {
        null
    }

    /** The checksum in the header and its opposite always add up to the same. */
    private fun isSnes(file: FileChannel): Boolean {
        val header = if (file.size() % 1024 == 512L) 512L else 0L
        return listOf(0x7FC0L, 0xFFC0L, 0x40FFC0L).any { at ->
            if (file.size() < header + at + 0x40) return@any false
            val sums = file.int(header + at + 0x1C)
            (sums and 0xFFFF) + (sums shr 16) == 0xFFFFL && file.byte(header + at + 0x3D) >= 0x80 &&
                file.bytes(header + at, 21).all { it in 0x20..0x7E || it < 0 }
        }
    }

    private fun FileChannel.bytes(at: Long, count: Int): ByteArray {
        val buffer = ByteBuffer.allocate(count)
        while (buffer.hasRemaining() && read(buffer, at + buffer.position()) > 0) Unit
        return buffer.array() // zeros after the end
    }

    private fun FileChannel.text(at: Long, count: Int) = String(bytes(at, count), Charsets.ISO_8859_1)
    private fun FileChannel.byte(at: Long) = bytes(at, 1)[0].toInt() and 0xFF

    /** Four bytes, lowest first. */
    private fun FileChannel.int(at: Long) = bytes(at, 4).foldRight(0L) { b, sum -> (sum shl 8) or (b.toLong() and 0xFF) }
}
