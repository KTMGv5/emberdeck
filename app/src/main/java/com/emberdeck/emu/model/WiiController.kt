package com.emberdeck.emu.model

import java.io.DataInputStream
import java.io.File
import java.io.FileInputStream
import java.io.IOException

/** Controllers for Wii and GameCube games. [device] is the Dolphin core's id for port 1. */
enum class WiiController(val id: String, val label: String, val device: Int) {
    SIDEWAYS("sideways", "Remote sideways", (2 shl 8) or 1),
    NUNCHUK("nunchuk", "Remote + Nunchuk", (3 shl 8) or 1),
    UPRIGHT("upright", "Remote upright", 1),
    GAMECUBE("gamecube", "GameCube pad", 1);

    companion object {
        val forWii = listOf(SIDEWAYS, NUNCHUK, UPRIGHT)

        fun fromId(id: String?): WiiController? = entries.firstOrNull { it.id == id }

        // Games played with the remote turned on its side (first three letters of the disc id)
        private val sidewaysGames = setOf(
            "SMN", // New Super Mario Bros. Wii
            "SUK", // Kirby's Return to Dream Land
            "RK5", // Kirby's Epic Yarn
            "SF8", // Donkey Kong Country Returns
            "RWL", // Wario Land: Shake It!
            "R8P", // Super Paper Mario
            "R3O"  // Metroid: Other M
        )

        private const val WII_MAGIC = 0x5D1C9EA3
        private const val GC_MAGIC = 0xC2339F3D.toInt()

        /** Reads the disc header to choose a starting controller. */
        fun detect(rom: File): WiiController = detect(rom.extension) { FileInputStream(rom) }

        fun detect(extension: String, open: () -> FileInputStream): WiiController {
            // Plain discs keep the header at 0, WBFS after its own sector, RVZ/WIA inside their header
            val offset = when (extension.lowercase()) {
                "rvz", "wia" -> 0x58L
                "wbfs" -> 0x200L
                else -> 0L
            }
            val header = ByteArray(0x20)
            try {
                open().use {
                    it.channel.position(offset)
                    DataInputStream(it).readFully(header)
                }
            } catch (_: IOException) {
                return NUNCHUK
            }
            fun int(at: Int) = (0..3).fold(0) { v, i -> (v shl 8) or (header[at + i].toInt() and 0xFF) }
            return when {
                int(0x1C) == GC_MAGIC -> GAMECUBE
                int(0x18) == WII_MAGIC && String(header, 0, 3, Charsets.US_ASCII) in sidewaysGames -> SIDEWAYS
                else -> NUNCHUK
            }
        }
    }
}
