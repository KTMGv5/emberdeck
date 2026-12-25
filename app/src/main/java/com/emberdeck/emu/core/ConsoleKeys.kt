package com.emberdeck.emu.core

import java.io.File

/**
 * Decryption keys the player has read out of their own consoles. The app comes with none. They stay
 * on the phone: neither our backups nor Android's take them along.
 */
class ConsoleKeys(savesDir: File) {
    /** Read by our build of Dolphin, see cores/keys/UserKeys.h. */
    private val wii = File(savesDir, "User/Wii/$FILE")
    private val threeDs = File(savesDir, "Azahar/sysdata/$FILE")

    val hasWii get() = wii.exists()
    val has3ds get() = threeDs.exists()

    /** Returns false if [data] holds no key. */
    fun addWii(data: ByteArray) = write(wii, parseWii(data))
    fun add3ds(data: ByteArray) = write(threeDs, parse3ds(data))
    fun removeWii() = wii.delete()
    fun remove3ds() = threeDs.delete()

    private fun write(file: File, text: String?): Boolean {
        if (text == null) return false
        file.parentFile!!.mkdirs()
        val next = File(file.path + ".tmp")
        next.writeText(text)
        return next.renameTo(file)
    }

    companion object {
        const val FILE = "keys.txt"

        /** No key file is anywhere near this long. */
        const val MAX_SIZE = 256 * 1024

        private const val DUMP_SIZE = 1024
        private val wiiNames = listOf("common", "korean", "sd")
        private val key = Regex("[0-9a-fA-F]{32}")

        /** From the keys.bin that BootMii saves next to a NAND backup, the bare key, or text. */
        fun parseWii(data: ByteArray): String? {
            val found = when (data.size) {
                DUMP_SIZE -> mapOf("common" to hex(data, 0x114), "korean" to hex(data, 0x274))
                16 -> mapOf("common" to hex(data, 0))
                else -> {
                    val lines = data.decodeToString().lines().map { it.trim() }
                    lines.singleOrNull { it.isNotEmpty() }?.takeIf(key::matches)?.let { mapOf("common" to it) }
                        ?: lines.filter { '=' in it }.associate { it.substringBefore('=').trim().lowercase() to it.substringAfter('=').trim() }
                }
            }.filter { (name, value) -> name in wiiNames && key.matches(value) && value.toSet().size > 1 } // not blank
            if ("common" !in found) return null
            return found.entries.joinToString("") { "${it.key}=${it.value}\n" }
        }

        /** The text file used by 3DS emulators. Older ones have AES keys only, without saying so. */
        fun parse3ds(data: ByteArray): String? {
            val lines = data.decodeToString().lines().map { it.trim() }
            if (lines.none { Regex("\\w+=[0-9a-fA-F]{32,}").matches(it) }) return null
            return (if (lines.any { it.startsWith(":") }) lines else listOf(":AES") + lines).joinToString("\n")
        }

        private fun hex(data: ByteArray, at: Int) = (at until at + 16).joinToString("") { "%02x".format(data[it]) }
    }
}
