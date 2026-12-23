package com.emberdeck.emu

import com.emberdeck.emu.model.ConsoleSystem
import com.emberdeck.emu.netplay.NetpacketCodec
import com.emberdeck.emu.netplay.NetpacketFrame
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream

class EmberdeckUnitTest {

    @Test
    fun detectAllSevenConsolesByExtension() {
        assertEquals(ConsoleSystem.NES, ConsoleSystem.detectFromFileName("mario.nes"))
        assertEquals(ConsoleSystem.SNES, ConsoleSystem.detectFromFileName("zelda.sfc"))
        assertEquals(ConsoleSystem.GBC, ConsoleSystem.detectFromFileName("pokemon_crystal.gbc"))
        assertEquals(ConsoleSystem.GBA, ConsoleSystem.detectFromFileName("emerald.gba"))
        assertEquals(ConsoleSystem.NDS, ConsoleSystem.detectFromFileName("platinum.nds"))
        assertEquals(ConsoleSystem.N3DS, ConsoleSystem.detectFromFileName("ocarina.3ds"))
        assertEquals(ConsoleSystem.WII, ConsoleSystem.detectFromFileName("galaxy.rvz"))
        assertEquals(ConsoleSystem.WII, ConsoleSystem.detectFromFileName("brawl.wbfs"))
        assertNull(ConsoleSystem.detectFromFileName("readme.txt"))
    }

    @Test
    fun hwGlDefaultsEnabledFor3DConsolesOnly() {
        assertTrue(ConsoleSystem.NDS.defaultHwGl)
        assertTrue(ConsoleSystem.N3DS.defaultHwGl)
        assertTrue(ConsoleSystem.WII.defaultHwGl)
        assertTrue(!ConsoleSystem.NES.defaultHwGl)
        assertTrue(!ConsoleSystem.SNES.defaultHwGl)
        assertTrue(!ConsoleSystem.GBC.defaultHwGl)
        assertTrue(!ConsoleSystem.GBA.defaultHwGl)
    }

    @Test
    fun oldSaveStatesPointAtACoreThatIsStillOffered() {
        for (system in ConsoleSystem.entries) {
            assertTrue(system.name, system.cores.any { it.id == system.originalCoreId })
        }
        assertEquals("sameboy", ConsoleSystem.GBC.defaultCore.id)
        assertEquals("mgba", ConsoleSystem.GBA.defaultCore.id)
    }

    @Test
    fun netpacketCodecRoundTrip() {
        val original = NetpacketFrame(
            clientId = 1,
            flags = 0x05,
            payload = byteArrayOf(0xDE.toByte(), 0xAD.toByte(), 0xBE.toByte(), 0xEF.toByte(), 1, 2, 3)
        )
        val baos = ByteArrayOutputStream()
        NetpacketCodec.encode(original, baos)

        val decoded = NetpacketCodec.decode(ByteArrayInputStream(baos.toByteArray()))
        assertNotNull(decoded)
        assertEquals(original, decoded)
    }
}
