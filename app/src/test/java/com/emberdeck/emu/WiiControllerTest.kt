package com.emberdeck.emu

import com.emberdeck.emu.model.WiiController
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class WiiControllerTest {
    @get:Rule
    val tmp = TemporaryFolder()

    private val wii = 0x18 to byteArrayOf(0x5D, 0x1C, 0x9E.toByte(), 0xA3.toByte())
    private val gameCube = 0x1C to byteArrayOf(0xC2.toByte(), 0x33, 0x9F.toByte(), 0x3D)

    private fun disc(name: String, offset: Int, id: String, magic: Pair<Int, ByteArray>) = tmp.newFile(name).apply {
        val data = ByteArray(offset + 0x40)
        id.toByteArray().copyInto(data, offset)
        magic.second.copyInto(data, offset + magic.first)
        writeBytes(data)
    }

    @Test
    fun sidewaysGamesAreRecognisedInEveryContainer() {
        assertEquals(WiiController.SIDEWAYS, WiiController.detect(disc("a.rvz", 0x58, "SMNE01", wii)))
        assertEquals(WiiController.SIDEWAYS, WiiController.detect(disc("a.wbfs", 0x200, "SMNP01", wii)))
        assertEquals(WiiController.SIDEWAYS, WiiController.detect(disc("a.iso", 0, "SUKE01", wii)))
    }

    @Test
    fun otherWiiGamesGetTheNunchuk() {
        assertEquals(WiiController.NUNCHUK, WiiController.detect(disc("g.rvz", 0x58, "RMGE01", wii)))
    }

    @Test
    fun gameCubeDiscsGetTheGameCubePad() {
        assertEquals(WiiController.GAMECUBE, WiiController.detect(disc("m.iso", 0, "GMSE01", gameCube)))
    }

    @Test
    fun unreadableOrShortFilesFallBack() {
        assertEquals(WiiController.NUNCHUK, WiiController.detect(tmp.newFile("short.dol")))
        assertEquals(WiiController.NUNCHUK, WiiController.detect(tmp.root.resolve("missing.iso")))
    }
}
