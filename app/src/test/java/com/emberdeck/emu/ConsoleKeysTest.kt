package com.emberdeck.emu

import com.emberdeck.emu.backup.SaveArchive
import com.emberdeck.emu.core.ConsoleKeys
import com.emberdeck.emu.model.WiiController
import org.junit.Assert.*
import org.junit.Test
import java.io.File
import java.io.FileInputStream

/** All keys here are made up. */
class ConsoleKeysTest {
    private val hex = "000102030405060708090a0b0c0d0e0f"
    private val raw = ByteArray(16) { it.toByte() }

    @Test
    fun findsTheWiiKeyInEveryKindOfFile() {
        assertEquals("common=$hex\n", ConsoleKeys.parseWii(raw))
        assertEquals("common=$hex\n", ConsoleKeys.parseWii("$hex\r\n".toByteArray()))
        assertEquals("common=$hex\nsd=$hex\n", ConsoleKeys.parseWii("# mine\nCommon = $hex\nother=1\nsd=$hex".toByteArray()))
        val dump = ByteArray(1024).also { raw.copyInto(it, 0x114) }
        assertEquals("common=$hex\n", ConsoleKeys.parseWii(dump)) // no Korean key in it
    }

    @Test
    fun refusesOtherFiles() {
        for (data in listOf(ByteArray(0), ByteArray(16), ByteArray(1024), "hello".toByteArray(), "sd=$hex".toByteArray(), ByteArray(5000) { it.toByte() })) {
            assertNull(ConsoleKeys.parseWii(data))
            assertNull(ConsoleKeys.parse3ds("hello".toByteArray()))
        }
    }

    @Test
    fun threeDsKeysGetTheirHeading() {
        assertEquals(":AES\nslot0x25KeyX=$hex", ConsoleKeys.parse3ds("slot0x25KeyX=$hex".toByteArray()))
        assertEquals(":RSA\na=$hex", ConsoleKeys.parse3ds(":RSA\na=$hex".toByteArray()))
    }

    @Test
    fun keysAreStoredAndLeftOutOfBackups() {
        val dir = File.createTempFile("keys", "").apply { delete(); mkdirs() }
        try {
            val keys = ConsoleKeys(File(dir, "saves"))
            assertFalse(keys.hasWii)
            assertFalse(keys.addWii("nothing".toByteArray()))
            assertTrue(keys.addWii(raw) && keys.hasWii)
            assertTrue(keys.add3ds("a=$hex".toByteArray()) && keys.has3ds)
            File(dir, "saves/User/Wii/title/1/2/data").mkdirs()
            File(dir, "saves/User/Wii/title/1/2/data/save.bin").writeText("x")
            assertEquals(listOf("saves/User/Wii/title/1/2/data/save.bin"), SaveArchive.collect(dir))
        } finally {
            dir.deleteRecursively()
        }
    }

    @Test
    fun knowsWhichGamesNeedTheKey() {
        fun disc(wii: Boolean, encrypted: Boolean, at: Int) = File.createTempFile("disc", "").apply {
            deleteOnExit()
            val data = ByteArray(at + 0x100)
            val magic = if (wii) 0x5D1C9EA3L else 0xC2339F3DL
            for (i in 0..3) data[at + (if (wii) 0x18 else 0x1C) + i] = (magic shr (24 - 8 * i)).toByte()
            if (!encrypted) data[at + 0x61] = 1
            writeBytes(data)
        }
        fun needs(type: String, file: File) = WiiController.needsKey(type) { FileInputStream(file) }
        assertTrue(needs("iso", disc(wii = true, encrypted = true, at = 0)))
        assertTrue(needs("wbfs", disc(wii = true, encrypted = true, at = 0x200)))
        assertFalse(needs("iso", disc(wii = true, encrypted = false, at = 0)))
        assertFalse(needs("iso", disc(wii = false, encrypted = true, at = 0)))
        assertFalse(needs("rvz", disc(wii = true, encrypted = true, at = 0x58)))
        assertEquals(true, WiiController.isWiiDisc("rvz") { FileInputStream(disc(wii = true, encrypted = true, at = 0x58)) })
        assertEquals(false, WiiController.isWiiDisc("iso") { FileInputStream(disc(wii = false, encrypted = true, at = 0)) })
    }
}
