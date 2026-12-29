package com.emberdeck.emu.model

import java.io.File
import java.io.IOException
import kotlin.random.Random

/**
 * The Miis of the emulated 3DS, in the file where the console's own Mii Maker keeps them, as some
 * games look there by themselves. See https://www.3dbrew.org/wiki/Mii#Mii_Database.
 */
class MiiList(savesDir: File) {
    private val file = File(savesDir, PATH)

    /** The place and looks of each. Games name them by their place, so nobody ever moves. */
    fun all(): Map<Int, Mii> {
        val data = read() ?: return emptyMap()
        return (0 until PLACES).associateWith { Mii(data.copyOfRange(at(it), at(it) + Mii.SIZE)) }.filterValues { it.id != 0 }
    }

    /** Puts a Mii at [slot], or at the first free place. Returns where it is, or null if all are taken. */
    fun put(mii: Mii, slot: Int? = null): Int? {
        val there = all()
        val place = slot ?: (0 until PLACES).firstOrNull { it !in there } ?: return null
        val new = mii.copy()
        if (slot == null) {
            new.maker = there.values.firstOrNull()?.maker ?: newMaker()
            new.id = freeId(there.values.map { it.id }.toSet())
        }
        new.placeAt(place)
        write { new.bytes.copyInto(it, at(place)) }
        return place
    }

    fun remove(slot: Int) = write { it.fill(0, at(slot), at(slot) + Mii.SIZE) }

    private fun read(): ByteArray? = file.takeIf { it.length() == SIZE.toLong() }?.readBytes()?.takeIf { it.startsWith("CFOG", 0) }

    private fun write(change: (ByteArray) -> Unit) {
        val data = read() ?: empty()
        change(data)
        stamp(data, 0, MIIS_END)
        val folder = file.parentFile!!
        File(folder.parentFile, "boss").mkdirs() // the console makes both together
        folder.mkdirs()
        // Never lose what can't be read, it may come from a real console
        if (file.exists() && read() == null) file.renameTo(File(folder, "CFL_DB.old.dat"))
        val new = File(folder, "CFL_DB.dat.tmp")
        new.writeBytes(data)
        if (!new.renameTo(file)) {
            new.delete()
            throw IOException("Couldn't save the Mii")
        }
    }

    companion object {
        const val PLACES = 100
        const val PATH = "Azahar/nand/data/00000000000000000000000000000000/extdata/00048000/F000000B/user/CFL_DB.dat"
        const val SIZE = 0x4BD20
        private const val MIIS_END = 0xC81E
        private const val GUESTS = 0xC820
        private const val GUESTS_END = 0xE4BE

        private fun at(slot: Int) = 8 + slot * Mii.SIZE

        private fun ByteArray.startsWith(text: String, at: Int) = text.indices.all { this[at + it].toInt() == text[it].code }

        private fun empty() = ByteArray(SIZE).also { data ->
            "CFOG".encodeToByteArray().copyInto(data, 0)
            data[5] = 1
            "CFHE".encodeToByteArray().copyInto(data, 0x23F8)
            data.fill(-1, 0x23FC, 0x2400) // a list with nothing in it
            "CFRA".encodeToByteArray().copyInto(data, GUESTS)
            stamp(data, GUESTS, GUESTS_END)
        }

        private fun stamp(data: ByteArray, from: Int, to: Int) {
            val sum = checksum(data, from, to)
            data[to] = (sum shr 8).toByte()
            data[to + 1] = sum.toByte()
        }

        /** CRC-16/XMODEM. */
        fun checksum(data: ByteArray, from: Int, to: Int): Int {
            var sum = 0
            for (i in from until to) {
                sum = sum xor ((data[i].toInt() and 0xFF) shl 8)
                repeat(8) { sum = if (sum and 0x8000 != 0) (sum shl 1 xor 0x1021) and 0xFFFF else sum shl 1 }
            }
            return sum
        }

        /** Made up, so that a Mii sent to others tells nothing about the phone. The network address is marked as such. */
        private fun newMaker() = Random.nextBytes(14).also { it[8] = (it[8].toInt() and 0xFC or 2).toByte() }

        /** When it was made, in steps of two seconds since 2010, with the marks of an ordinary Mii. */
        private fun freeId(taken: Set<Int>): Int {
            var time = ((System.currentTimeMillis() / 1000 - 1262304000) / 2).toInt()
            while (true) {
                val id = (time++ and 0x0FFFFFFF) or (0x9 shl 28)
                if (id !in taken) return id
            }
        }
    }
}
