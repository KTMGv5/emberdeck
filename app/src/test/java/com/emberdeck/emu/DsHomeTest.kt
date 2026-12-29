package com.emberdeck.emu

import com.emberdeck.emu.core.BiosFiles
import com.emberdeck.emu.core.DsHome
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import java.io.RandomAccessFile

class DsHomeTest {
    @get:Rule val folder = TemporaryFolder()

    private fun firmware(size: Int, console: Int) = ByteArray(size).also { it[0x1D] = console.toByte() }
    private fun add(name: String, content: ByteArray) = BiosFiles.recognise(name, content).names.forEach { File(folder.root, it).writeBytes(content) }

    @Test
    fun appearsOnceAllFilesAreThere() {
        assertEquals(3, DsHome.DS.missing(folder.root).size)
        add("biosnds7.rom", ByteArray(16384))
        add("biosnds9.rom", ByteArray(4096))
        // A DSi's firmware can't start a DS
        add("firmware.bin", firmware(131072, 0x57))
        assertEquals(listOf("DS firmware"), DsHome.DS.missing(folder.root))
        add("firmware.bin", firmware(262144, 0x20))
        assertTrue(DsHome.DS.isReady(folder.root))
        assertEquals("firmware.bin", DsHome.DS.options(folder.root, "00:09:BF:01:02:03")["melonds_firmware_nds_path"])
        assertEquals("dsi_firmware.bin", DsHome.DSI.options(folder.root, "00:09:BF:01:02:03")["melonds_firmware_dsi_path"])

        add("biosdsi7.rom", ByteArray(65536))
        add("biosdsi9.rom", ByteArray(65536))
        assertEquals(listOf("DSi NAND backup"), DsHome.DSI.missing(folder.root))
        RandomAccessFile(File(folder.root, "dsi_nand.bin"), "rw").use { it.setLength(251658304) }
        assertTrue(DsHome.DSI.isReady(folder.root))
    }

    @Test
    fun aFirmwareImportedLongAgoIsFoundUnderItsOwnName() {
        File(folder.root, "my old one.bin").writeBytes(firmware(262144, 0xFF))
        assertEquals("my old one.bin", DsHome.usual(folder.root)["melonds_firmware_nds_path"])
    }

    @Test
    fun gamesKeepTheirOwnMode() {
        assertEquals("auto", DsHome.usual(folder.root)["melonds_console_mode"])
        assertEquals(DsHome.DS.options(folder.root, "00:09:BF:01:02:03").keys, DsHome.usual(folder.root).keys)
        assertNull(DsHome.of("/games/Home.nds"))
        assertEquals(DsHome.DS, DsHome.of("/x/" + DsHome.DS.fileName))
        assertEquals(DsHome.DSI, DsHome.of("/x/" + DsHome.DSI.fileName))
    }

    @Test
    fun eachPhoneHasAnAddressOfItsOwnThatStays() {
        val file = File(folder.root, "address")
        val own = DsHome.address(file)
        assertTrue(own, Regex("00:09:BF(:[0-9A-F]{2}){3}").matches(own))
        assertEquals(own, DsHome.address(file))
        assertEquals("firmware", DsHome.usual(folder.root)["melonds_mac_address_mode"])
        file.writeText("half")
        assertTrue(DsHome.address(file).length == 17)
    }

    @Test
    fun theTwoHalvesOfTheDsiBiosAreToldApart() {
        assertEquals(listOf("dsi_bios7.bin"), BiosFiles.recognise("BIOSDSI7.ROM", ByteArray(65536)).names)
        assertEquals(listOf("dsi_bios9.bin"), BiosFiles.recognise("dsi_bios9 (1).bin", ByteArray(65536)).names)
        assertTrue(runCatching { BiosFiles.recognise("bios.bin", ByteArray(65536)) }.isFailure)
        assertEquals(listOf("dsi_boot2.key"), BiosFiles.recognise("key.bin", ByteArray(16)).names)
    }
}
