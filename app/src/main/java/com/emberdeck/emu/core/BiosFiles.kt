package com.emberdeck.emu.core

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
    private val firmwareSizes = setOf(131072, 262144, 524288)

    /** What the cores we have ask for by name. */
    private val known = setOf(
        "gb_bios.bin", "gbc_bios.bin", "gba_bios.bin", "sgb_bios.bin", "sgb2_bios.bin", "dmg_boot.bin", "cgb_boot.bin",
        "sgb_boot.bin", "sgb2_boot.bin", "disksys.rom", "bios7.bin", "bios9.bin"
    )

    fun recognise(name: String, content: ByteArray): Bios {
        val plain = name.lowercase()
        fun bios(what: String, vararg names: String) = Bios(names.toList(), "Added: $what")
        val arm7 = bios("DS BIOS, ARM7 part", "bios7.bin")
        val gba = bios("GBA BIOS", "gba_bios.bin")
        return when (content.size) {
            0 -> error("This file is empty.")
            256 -> if ("sgb" in plain) byName(name) else bios("Game Boy boot ROM", "gb_bios.bin", "dmg_boot.bin")
            2304 -> bios("Game Boy Color boot ROM", "gbc_bios.bin", "cgb_boot.bin")
            4096 -> bios("DS BIOS, ARM9 part", "bios9.bin")
            // Both consoles' are this big
            16384 -> when (CRC32().apply { update(content) }.value) {
                DS_ARM7 -> arm7
                GBA -> gba
                else -> if ("gba" in plain) gba else if ("7" in plain) arm7 else byName(name)
            }
            // The DS core finds it by its content
            in firmwareSizes -> Bios(listOf(name), "Added: DS firmware")
            else -> byName(name)
        }
    }

    /** Some games' extra chips have files too, and only the core knows their names. */
    private fun byName(name: String) =
        if (name.lowercase() in known) Bios(listOf(name.lowercase()), "Added: ${name.lowercase()}")
        else Bios(listOf(name), "Added as $name. Emberdeck doesn't know this file, so it only helps if a core looks for exactly that name.")
}
