package com.emberdeck.emu.patch

import java.io.ByteArrayInputStream
import java.io.EOFException
import java.io.File
import java.io.RandomAccessFile
import java.nio.ByteBuffer
import java.nio.channels.FileChannel
import java.util.zip.Adler32
import java.util.zip.CRC32
import java.util.zip.ZipInputStream

/** Why a patch can't be used, in words for the player. */
class PatchProblem(message: String) : Exception(message)

/** Applies the patches that fan translations and other changed games come as: IPS, UPS, BPS and xdelta. */
object Patcher {
    enum class Kind(val label: String) { IPS("IPS"), UPS("UPS"), BPS("BPS"), XDELTA("xdelta") }

    /** What [apply] can say about its result. IPS has nothing to compare it with. */
    enum class Outcome { CHECKED, UNCHECKED }

    fun kindOf(patch: ByteArray): Kind? = when {
        patch.startsWith("PATCH") -> Kind.IPS
        patch.startsWith("UPS1") -> Kind.UPS
        patch.startsWith("BPS1") -> Kind.BPS
        patch.size > 4 && patch[0] == 0xD6.toByte() && patch[1] == 0xC3.toByte() && patch[2] == 0xC4.toByte() -> Kind.XDELTA
        else -> null
    }

    private fun ByteArray.startsWith(text: String) = size > text.length && text.indices.all { this[it] == text[it].code.toByte() }

    /** The patch in [file], which may also be a zip with one inside, and its name. */
    fun unpack(name: String, file: ByteArray): Pair<String, ByteArray> {
        if (kindOf(file) != null) return name to file
        if (file.startsWith("PK")) {
            val found = mutableListOf<Pair<String, ByteArray>>()
            ZipInputStream(ByteArrayInputStream(file)).use { zip ->
                var total = 0L
                while (true) {
                    val entry = zip.nextEntry ?: break
                    if (entry.isDirectory) continue
                    val content = zip.readAtMost(MAX_PATCH - total)
                    total += content.size
                    if (kindOf(content) != null) found += entry.name.substringAfterLast('/') to content
                }
            }
            if (found.size == 1) return found[0]
            throw PatchProblem(
                if (found.isEmpty()) "There is no patch in this zip file."
                else "This zip file has ${found.size} patches: ${found.joinToString { it.first }}. Unpack it and choose the one for your version of the game."
            )
        }
        throw PatchProblem("This isn't a patch Emberdeck knows. It can use IPS, UPS, BPS and xdelta files.")
    }

    private fun ZipInputStream.readAtMost(limit: Long): ByteArray {
        val out = java.io.ByteArrayOutputStream()
        val buffer = ByteArray(1 shl 16)
        while (true) {
            val n = read(buffer)
            if (n < 0) return out.toByteArray()
            if (out.size() + n > limit) throw PatchProblem("This patch is too big.")
            out.write(buffer, 0, n)
        }
    }

    /**
     * Writes the changed game to [out]. [mayHaveHeader]: SNES files can begin with 512 bytes from an
     * old copying device, which most patches weren't made for.
     */
    fun apply(patch: ByteArray, game: FileChannel, out: File, mayHaveHeader: Boolean = false): Outcome {
        val whole = game.map(FileChannel.MapMode.READ_ONLY, 0, game.size())
        fun attempt(source: ByteBuffer): Outcome = try {
            RandomAccessFile(out, "rw").use { file ->
                file.setLength(0)
                when (kindOf(patch)) {
                    Kind.IPS -> ips(patch, source, file)
                    Kind.UPS -> ups(patch, source, file)
                    Kind.BPS -> bps(patch, source, file)
                    Kind.XDELTA -> Vcdiff(patch, source, file).apply()
                    null -> throw PatchProblem("This isn't a patch Emberdeck knows. It can use IPS, UPS, BPS and xdelta files.")
                }
            }
        } catch (e: PatchProblem) {
            throw e
        } catch (_: java.nio.BufferUnderflowException) {
            throw damaged()
        } catch (_: IndexOutOfBoundsException) {
            throw damaged()
        } catch (_: IllegalArgumentException) { // a position outside of a buffer
            throw damaged()
        } catch (_: EOFException) {
            throw damaged()
        }
        return try {
            attempt(whole.duplicate())
        } catch (problem: PatchProblem) {
            if (!mayHaveHeader || game.size() % 1024 != 512L) throw problem
            whole.position(512)
            try { attempt(whole.slice()) } catch (_: PatchProblem) { throw problem }
        }
    }

    internal fun damaged() = PatchProblem("The patch file is damaged or incomplete.")
    internal fun wrongGame() = PatchProblem("This patch is for another version of the game. Look on its page for the version it needs.")

    private const val MAX_PATCH = 256L shl 20
    private const val MAX_GAME = 1L shl 30

    private fun RandomAccessFile.room(size: Long): ByteBuffer {
        if (size < 0 || size > MAX_GAME) throw damaged()
        setLength(size)
        return if (size == 0L) ByteBuffer.allocate(0) else channel.map(FileChannel.MapMode.READ_WRITE, 0, size)
    }

    private fun crc(data: ByteBuffer): Long {
        val all = data.duplicate()
        all.rewind()
        return CRC32().apply { update(all) }.value
    }

    /* ---- IPS: places and what to write there ---- */

    private fun ips(patch: ByteArray, source: ByteBuffer, file: RandomAccessFile): Outcome {
        fun number(at: Int, bytes: Int) = (0 until bytes).fold(0) { v, i -> (v shl 8) or (patch[at + i].toInt() and 0xFF) }
        class Piece(val at: Int, val from: Int, val size: Int, val fill: Boolean)
        val pieces = mutableListOf<Piece>()
        var p = 5
        // "EOF" is a possible place too, so it only ends the patch where that can be
        while (!(number(p, 3) == EOF_MARK && patch.size - p in setOf(3, 6))) {
            val at = number(p, 3)
            val size = number(p + 3, 2)
            p += 5
            if (size > 0) {
                if (p + size > patch.size) throw damaged()
                pieces += Piece(at, p, size, false)
                p += size
            } else {
                pieces += Piece(at, p + 2, number(p, 2), true)
                p += 3
            }
        }
        val cut = if (patch.size - p == 6) number(p + 3, 3).toLong() else null
        val full = maxOf(source.capacity().toLong(), pieces.maxOfOrNull { it.at + it.size.toLong() } ?: 0L)
        val target = file.room(full)
        target.put(source)
        for (piece in pieces) {
            target.position(piece.at)
            if (piece.fill) repeat(piece.size) { target.put(patch[piece.from]) } else target.put(patch, piece.from, piece.size)
        }
        if (cut != null && cut < full) file.setLength(cut)
        return Outcome.UNCHECKED
    }

    private const val EOF_MARK = 0x454F46

    /** Numbers as UPS and BPS write them. */
    private fun ByteBuffer.number(): Long {
        var value = 0L
        var shift = 1L
        while (true) {
            val b = get().toInt()
            value += (b and 0x7F) * shift
            if (b and 0x80 != 0) return value
            shift = shift shl 7
            if (shift > 1L shl 49) throw damaged()
            value += shift
        }
    }

    private class Sums(patch: ByteArray) {
        private val end = ByteBuffer.wrap(patch, patch.size - 12, 12).order(java.nio.ByteOrder.LITTLE_ENDIAN)
        val source = end.int.toLong() and 0xFFFFFFFFL
        val target = end.int.toLong() and 0xFFFFFFFFL

        init {
            val own = end.int.toLong() and 0xFFFFFFFFL
            if (CRC32().apply { update(patch, 0, patch.size - 4) }.value != own) throw damaged()
        }
    }

    /* ---- UPS: the difference of both files ---- */

    private fun ups(patch: ByteArray, source: ByteBuffer, file: RandomAccessFile): Outcome {
        if (patch.size < 18) throw damaged()
        val sums = Sums(patch)
        val p = ByteBuffer.wrap(patch, 4, patch.size - 16)
        val from = p.number()
        val to = p.number()
        if (source.capacity().toLong() != from || crc(source) != sums.source) {
            if (source.capacity().toLong() == to && crc(source) == sums.target) throw PatchProblem("This game has been patched with this file already.")
            throw wrongGame()
        }
        val target = file.room(to)
        val same = source.duplicate()
        same.limit(minOf(from, to).toInt())
        target.put(same)
        var at = 0L
        while (p.hasRemaining()) {
            at += p.number()
            while (true) {
                val x = p.get().toInt()
                if (at < to) target.put(at.toInt(), ((if (at < from) source.get(at.toInt()).toInt() else 0) xor x).toByte())
                at++
                if (x == 0) break
            }
        }
        if (crc(target) != sums.target) throw damaged()
        return Outcome.CHECKED
    }

    /* ---- BPS: copies from the game and from what is there already ---- */

    private fun bps(patch: ByteArray, source: ByteBuffer, file: RandomAccessFile): Outcome {
        if (patch.size < 19) throw damaged()
        val sums = Sums(patch)
        val p = ByteBuffer.wrap(patch, 4, patch.size - 16)
        val from = p.number()
        val to = p.number()
        if (source.capacity().toLong() != from || crc(source) != sums.source) {
            if (source.capacity().toLong() == to && crc(source) == sums.target) throw PatchProblem("This game has been patched with this file already.")
            throw wrongGame()
        }
        val description = p.number()
        if (description > p.remaining()) throw damaged()
        p.position(p.position() + description.toInt())
        val target = file.room(to)
        var sourceAt = 0L
        var targetAt = 0L
        fun step() = p.number().let { if (it and 1L != 0L) -(it shr 1) else it shr 1 }
        while (p.hasRemaining()) {
            val action = p.number()
            val length = (action shr 2) + 1
            if (length > target.remaining()) throw damaged()
            fun copy(all: ByteBuffer, at: Long) {
                if (at < 0 || at + length > all.capacity()) throw damaged()
                val part = all.duplicate()
                part.limit((at + length).toInt())
                part.position(at.toInt())
                target.put(part)
            }
            when ((action and 3).toInt()) {
                0 -> copy(source, target.position().toLong())
                1 -> {
                    target.put(patch, p.position(), length.toInt())
                    p.position(p.position() + length.toInt())
                }
                2 -> {
                    sourceAt += step()
                    copy(source, sourceAt)
                    sourceAt += length
                }
                else -> {
                    targetAt += step()
                    if (targetAt < 0 || targetAt >= target.position()) throw damaged()
                    // One by one, as it may repeat what it has just written
                    repeat(length.toInt()) { target.put(target.get((targetAt++).toInt())) }
                }
            }
        }
        if (target.hasRemaining() || crc(target) != sums.target) throw damaged()
        return Outcome.CHECKED
    }
}

/** VCDIFF (RFC 3284) with the additions of xdelta3: checksums, and sections packed with LZMA. */
private class Vcdiff(patch: ByteArray, private val source: ByteBuffer, private val file: RandomAccessFile) {
    private val p = ByteBuffer.wrap(patch)
    private var unpackers: List<SectionUnpacker>? = null
    private var checked = true

    private fun ByteBuffer.byte() = get().toInt() and 0xFF

    private fun ByteBuffer.number(): Int {
        var value = 0L
        while (true) {
            val b = byte()
            value = (value shl 7) or (b and 0x7F).toLong()
            if (value > Int.MAX_VALUE) throw Patcher.damaged()
            if (b and 0x80 == 0) return value.toInt()
        }
    }

    private fun ByteBuffer.part(size: Int): ByteBuffer {
        if (size > remaining()) throw Patcher.damaged()
        val part = slice()
        part.limit(size)
        position(position() + size)
        return part
    }

    fun apply(): Patcher.Outcome {
        p.position(4)
        val header = p.byte()
        if (header and 1 != 0) when (p.byte()) {
            2 -> unpackers = List(3) { SectionUnpacker() }
            else -> throw PatchProblem("This xdelta patch is packed in a rare way Emberdeck can't read. Ask its maker for a BPS file, or one made with \"xdelta3 -S none\".")
        }
        if (header and 2 != 0) throw PatchProblem("This xdelta patch uses a rare extra Emberdeck can't read.")
        if (header and 4 != 0) p.part(p.number())
        while (p.hasRemaining()) window()
        return if (checked) Patcher.Outcome.CHECKED else Patcher.Outcome.UNCHECKED
    }

    private fun window() {
        val flags = p.byte()
        var segment = ByteBuffer.allocate(0)
        if (flags and 3 != 0) {
            val size = p.number()
            val at = p.number()
            if (flags and 1 != 0) {
                if (at.toLong() + size > source.capacity()) throw Patcher.wrongGame()
                segment = source.duplicate().apply { limit(at + size); position(at) }.slice()
            } else {
                if (at.toLong() + size > file.length()) throw Patcher.damaged()
                val old = ByteArray(size)
                file.seek(at.toLong())
                file.readFully(old)
                segment = ByteBuffer.wrap(old)
            }
        }
        p.number() // how long the rest is
        val targetSize = p.number()
        if (targetSize > MAX_WINDOW) throw Patcher.damaged()
        val packed = p.byte()
        val sizes = IntArray(3) { p.number() }
        val adler = if (flags and 4 != 0) p.int.toLong() and 0xFFFFFFFFL else null
        val (data, codes, addresses) = List(3) { i ->
            val part = p.part(sizes[i])
            if (packed and (1 shl i) == 0) part
            else {
                val size = part.number()
                if (size > MAX_WINDOW * 2) throw Patcher.damaged()
                ByteBuffer.wrap((unpackers ?: throw Patcher.damaged())[i].unpack(part, size))
            }
        }
        val target = ByteArray(targetSize)
        run(segment, data, codes, addresses, target)
        if (adler == null) checked = false
        else if (Adler32().apply { update(target) }.value != adler) throw Patcher.wrongGame()
        file.seek(file.length())
        file.write(target)
    }

    private fun run(segment: ByteBuffer, data: ByteBuffer, codes: ByteBuffer, addresses: ByteBuffer, target: ByteArray) {
        val near = IntArray(4)
        val same = IntArray(3 * 256)
        var nextNear = 0
        var at = 0
        val from = segment.capacity()

        fun address(mode: Int): Int {
            val here = from + at
            val address = when (mode) {
                0 -> addresses.number()
                1 -> here - addresses.number()
                in 2..5 -> near[mode - 2] + addresses.number()
                else -> same[(mode - 6) * 256 + addresses.byte()]
            }
            if (address !in 0 until here) throw Patcher.damaged()
            near[nextNear] = address
            nextNear = (nextNear + 1) % 4
            same[address % (3 * 256)] = address
            return address
        }

        fun act(type: Int, fixed: Int, mode: Int) {
            if (type == NOOP) return
            val size = if (fixed == 0) codes.number() else fixed
            if (size > target.size - at) throw Patcher.damaged()
            when (type) {
                ADD -> data.get(target, at, size)
                RUN -> target.fill(data.get(), at, at + size)
                else -> {
                    val start = address(mode)
                    val old = minOf(size, maxOf(0, from - start))
                    if (old > 0) segment.duplicate().apply { position(start) }.get(target, at, old)
                    // One by one, as it may repeat what it has just written
                    for (i in old until size) target[at + i] = target[start + i - from]
                }
            }
            at += size
        }

        while (codes.hasRemaining()) {
            val code = codes.byte() * 6
            act(TABLE[code], TABLE[code + 1], TABLE[code + 2])
            act(TABLE[code + 3], TABLE[code + 4], TABLE[code + 5])
        }
        if (at != target.size) throw Patcher.damaged()
    }

    private companion object {
        const val MAX_WINDOW = 1 shl 27
        const val NOOP = 0
        const val ADD = 1
        const val RUN = 2
        const val COPY = 3

        /** The usual meaning of each code (RFC 3284, 5.6): two times type, size and mode. */
        val TABLE = IntArray(256 * 6).also { table ->
            var at = 0
            fun code(vararg values: Int) {
                values.copyInto(table, at)
                at += 6
            }
            code(RUN, 0, 0)
            for (size in 0..17) code(ADD, size, 0)
            for (mode in 0..8) {
                code(COPY, 0, mode)
                for (size in 4..18) code(COPY, size, mode)
            }
            for (mode in 0..5) for (add in 1..4) for (copy in 4..6) code(ADD, add, 0, COPY, copy, mode)
            for (mode in 6..8) for (add in 1..4) code(ADD, add, 0, COPY, 4, mode)
            for (mode in 0..8) code(COPY, 4, mode, ADD, 1, 0)
        }
    }
}

/** One of three streams that go on from window to window, a piece in each. */
private class SectionUnpacker {
    private var piece = ByteBuffer.allocate(0)
    private val feed = object : java.io.InputStream() {
        override fun read() = if (piece.hasRemaining()) piece.get().toInt() and 0xFF else -1
        override fun read(b: ByteArray, off: Int, len: Int): Int {
            if (len == 0) return 0
            if (!piece.hasRemaining()) return -1
            val n = minOf(len, piece.remaining())
            piece.get(b, off, n)
            return n
        }
    }
    private var stream: org.tukaani.xz.SingleXZInputStream? = null

    fun unpack(part: ByteBuffer, size: Int): ByteArray {
        piece = part
        val out = ByteArray(size)
        try {
            val xz = stream ?: org.tukaani.xz.SingleXZInputStream(feed, MAX_MEMORY_KB).also { stream = it }
            var at = 0
            while (at < size) {
                val n = xz.read(out, at, size - at)
                if (n <= 0) throw Patcher.damaged()
                at += n
            }
        } catch (_: org.tukaani.xz.MemoryLimitException) {
            throw PatchProblem("This patch needs more memory than Emberdeck can give it.")
        } catch (_: java.io.IOException) {
            throw Patcher.damaged()
        }
        return out
    }

    private companion object {
        const val MAX_MEMORY_KB = 128 * 1024
    }
}
