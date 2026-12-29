package com.emberdeck.emu.core

import java.io.RandomAccessFile
import java.util.zip.CRC32

/**
 * Cores look for a console's own software under fixed names, but a player's file can be called
 * anything. So it is recognised by its content or size, and by its name only where that isn't enough.
 */
object BiosFiles {
    const val MAX_SIZE = 8L shl 20

    /** [names]: what to save the file as. [told]: for the player. */
    class Bios(val names: List<String>, val told: String)

    private const val DS_ARM7 = 0x1280F0D5L
    private const val GBA = 0x81977335L
    val FIRMWARE_SIZES = setOf(131072L, 262144L, 524288L)
    /** A backup of the DSi's storage, with or without 64 more bytes that belong to the console. */
    val NAND_SIZES = setOf(251658240L, 251658304L, 257425408L, 257425472L)
    private const val NAND_MARK = "DSi eMMC CID/CPU"
    private const val NAND_MARK_AT = 0xFF800L

    /** The byte that says which console it is from. */
    private fun console(firmware: ByteArray) = firmware[0x1D].toInt() and 0xFF
    fun isDsiFirmware(content: ByteArray) = console(content) == 0x57
    /** The smallest size is only found in the DSi, and can't start a DS. */
    fun isDsFirmware(content: ByteArray, size: Long) = size != 131072L && console(content) in setOf(0xFF, 0x20, 0x43, 0x63)

    /** The DS core can only read a DSi's storage together with two numbers from the same console. */
    fun hasConsoleNumbers(nand: RandomAccessFile) = listOf(nand.length() - 64, NAND_MARK_AT).any { at ->
        val mark = ByteArray(NAND_MARK.length)
        nand.seek(at)
        nand.readFully(mark)
        mark.decodeToString() == NAND_MARK
    }

    /**
     * Most copies of the DSi's boot ROMs lack the second half, which the console hides while it starts.
     * The DS core tells them by the same numbers.
     */
    fun isPartOfDsiBios(content: ByteArray): Boolean {
        if (content.size != 65536) return false
        val full = when (sum(content, 32768)) {
            0x11E7C1EAL -> 0xBAE84F6CL // ARM9
            0x5434691DL -> 0x4316CC42L // ARM7
            else -> return false
        }
        return sum(content, content.size) != full
    }

    private fun sum(content: ByteArray, length: Int) = CRC32().apply { update(content, 0, length) }.value

    /** What the cores we have ask for by name. */
    private val known = setOf(
        "gb_bios.bin", "gbc_bios.bin", "gba_bios.bin", "sgb_bios.bin", "sgb2_bios.bin", "dmg_boot.bin", "cgb_boot.bin",
        "sgb_boot.bin", "sgb2_boot.bin", "disksys.rom", "bios7.bin", "bios9.bin", "dsi_bios7.bin", "dsi_bios9.bin", "dsi_nand.bin"
    )

    fun recognise(name: String, content: ByteArray): Bios {
        val plain = name.lowercase()
        fun bios(what: String, vararg names: String) = Bios(names.toList(), "Added: $what")
        val arm7 = bios("DS BIOS, ARM7 part", "bios7.bin")
        val gba = bios("GBA BIOS", "gba_bios.bin")
        return when (content.size) {
            0 -> error("This file is empty.")
            16 -> bios("DSi boot2 key", "dsi_boot2.key")
            256 -> if ("sgb" in plain) byName(name) else bios("Game Boy boot ROM", "gb_bios.bin", "dmg_boot.bin")
            2304 -> bios("Game Boy Color boot ROM", "gbc_bios.bin", "cgb_boot.bin")
            4096 -> bios("DS BIOS, ARM9 part", "bios9.bin")
            // Both consoles' are this big
            16384 -> when (CRC32().apply { update(content) }.value) {
                DS_ARM7 -> arm7
                GBA -> gba
                else -> if ("gba" in plain) gba else if ("7" in plain) arm7 else byName(name)
            }
            // Nothing in them says which is which
            65536 -> {
                val parts = plain.filter { it == '7' || it == '9' }.toSet()
                val part = parts.singleOrNull() ?: error("Is this the DSi's ARM7 or ARM9 BIOS? Put a 7 or a 9 in the file's name, then import it again.")
                bios("DSi BIOS, ARM$part part", "dsi_bios$part.bin")
            }
            131072, 262144, 524288 ->
                if (isDsiFirmware(content)) bios("DSi firmware", "dsi_firmware.bin")
                else if (isDsFirmware(content, content.size.toLong())) bios("DS firmware", "firmware.bin")
                else Bios(listOf(name), "Added: DS firmware")
            else -> byName(name)
        }
    }

    /** Some games' extra chips have files too, and only the core knows their names. */
    private fun byName(name: String) =
        if (name.lowercase() in known) Bios(listOf(name.lowercase()), "Added: ${name.lowercase()}")
        else Bios(listOf(name), "Added as $name. Emberdeck doesn't know this file, so it only helps if a core looks for exactly that name.")
}
