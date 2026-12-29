package com.emberdeck.emu.core

import java.io.File
import kotlin.random.Random

/**
 * The consoles' own menus, with PictoChat and DS Download Play. They are in the library like games, as a small
 * file that only tells the emulator to start without one.
 */
enum class DsHome(val title: String, private val type: String) {
    DS("DS home screen", "dshome"),
    DSI("DSi home screen", "dsihome");

    val fileName get() = "$title.$type"

    /** The files it still needs, in words for the player. */
    fun missing(system: File): List<String> = needs.filterNot { (_, there) -> there(system) }.map { it.first }

    fun isReady(system: File) = missing(system).isEmpty()

    /**
     * The files that are there but lack a part, if it can't start because of that. The DS core also looks for
     * the start key inside the files, so this is no reason to refuse to try.
     */
    fun incomplete(system: File): List<String> =
        if (this == DS || File(system, "dsi_boot2.key").length() == 16L) emptyList()
        else listOf(7, 9).filter { part ->
            val bios = File(system, "dsi_bios$part.bin")
            bios.length() == 65536L && runCatching { BiosFiles.isPartOfDsiBios(bios.readBytes()) }.getOrDefault(false)
        }.map { "DSi BIOS, ARM$it part" }

    private val needs: List<Pair<String, (File) -> Boolean>>
        get() = listOf<Pair<String, (File) -> Boolean>>(
            "DS BIOS, ARM7 part" to { File(it, "bios7.bin").length() == 16384L },
            "DS BIOS, ARM9 part" to { File(it, "bios9.bin").length() == 4096L }
        ) + if (this == DS) listOf("DS firmware" to { firmware(it, dsi = false) != null })
        else listOf(
            "DSi BIOS, ARM7 part" to { File(it, "dsi_bios7.bin").length() == 65536L },
            "DSi BIOS, ARM9 part" to { File(it, "dsi_bios9.bin").length() == 65536L },
            "DSi firmware" to { firmware(it, dsi = true) != null },
            "DSi NAND backup" to { File(it, "dsi_nand.bin").length() in BiosFiles.NAND_SIZES }
        )

    /** What the DS core has to be told for it. [address] is this phone's own, see [address]. */
    fun options(system: File, address: String) = usual(system) + mapOf(
        "melonds_console_mode" to if (this == DS) "ds" else "dsi",
        "melonds_sysfile_mode" to "native",
        // The name that the console's owner has entered, which others see in PictoChat
        "melonds_firmware_username" to "existing_username",
        // PictoChat ignores a console with its own address, which another phone with the same firmware has
        "melonds_mac_address_mode" to address,
        // An empty card would only make the save backups big
        "melonds_dsi_sdcard" to "disabled"
    )

    companion object {
        fun of(path: String) = entries.firstOrNull { path.endsWith(".${it.type}") }

        /** For games, so that nothing stays from a home screen. */
        fun usual(system: File) = mapOf(
            "melonds_console_mode" to "auto",
            "melonds_sysfile_mode" to "native",
            "melonds_firmware_username" to "guess_username",
            "melonds_dsi_sdcard" to "enabled",
            // Some games lock their saves to the console's address, so it stays
            "melonds_mac_address_mode" to "firmware",
            "melonds_firmware_nds_path" to (firmware(system, dsi = false)?.name ?: NONE),
            "melonds_firmware_dsi_path" to (firmware(system, dsi = true)?.name ?: NONE)
        )

        /** A wireless address made up once and kept in [file], which must not get to another phone. */
        fun address(file: File): String {
            runCatching { file.readText() }.getOrNull()?.takeIf { ADDRESS.matches(it) }?.let { return it }
            val fresh = "00:09:BF:" + (1..3).joinToString(":") { "%02X".format(java.util.Locale.ROOT, Random.nextInt(256)) }
            runCatching { file.writeText(fresh) }
            return fresh
        }

        private val ADDRESS = Regex("([0-9A-F]{2}:){5}[0-9A-F]{2}")
        private const val NONE = "/notfound"

        /** The newest one. Files from before Emberdeck told them apart can have any name. */
        private fun firmware(system: File, dsi: Boolean): File? = system.listFiles().orEmpty()
            .filter { it.isFile && it.length() in BiosFiles.FIRMWARE_SIZES && !it.name.endsWith(".bak") }
            .filter { file ->
                val head = runCatching { file.inputStream().use { input -> ByteArray(64).also { input.read(it) } } }.getOrNull() ?: return@filter false
                if (dsi) BiosFiles.isDsiFirmware(head) else BiosFiles.isDsFirmware(head, file.length())
            }
            .maxByOrNull { it.lastModified() }
    }
}
