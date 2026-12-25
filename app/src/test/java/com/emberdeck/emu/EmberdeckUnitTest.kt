package com.emberdeck.emu

import com.emberdeck.emu.model.ConsoleSystem
import com.emberdeck.emu.netplay.LinkConnection
import com.emberdeck.emu.netplay.NetpacketCodec
import com.emberdeck.emu.netplay.NetpacketFrame
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.DataInputStream
import java.io.DataOutputStream
import java.io.IOException
import java.net.ServerSocket
import java.net.Socket
import java.util.concurrent.CountDownLatch
import java.util.concurrent.LinkedBlockingQueue
import java.util.concurrent.TimeUnit
import kotlin.random.Random

class EmberdeckUnitTest {

    @Test
    fun detectConsolesByExtension() {
        assertEquals(ConsoleSystem.NES, ConsoleSystem.detectFromFileName("mario.nes"))
        assertEquals(ConsoleSystem.SNES, ConsoleSystem.detectFromFileName("zelda.sfc"))
        assertEquals(ConsoleSystem.GBC, ConsoleSystem.detectFromFileName("pokemon_crystal.gbc"))
        assertEquals(ConsoleSystem.GBA, ConsoleSystem.detectFromFileName("emerald.gba"))
        assertEquals(ConsoleSystem.NDS, ConsoleSystem.detectFromFileName("platinum.nds"))
        assertEquals(ConsoleSystem.WII, ConsoleSystem.detectFromFileName("galaxy.rvz"))
        // The Play version plays GameCube, but neither 3DS nor Wii
        val more = BuildConfig.HAS_3DS_AND_WII
        assertEquals(ConsoleSystem.N3DS.takeIf { more }, ConsoleSystem.detectFromFileName("ocarina.3ds"))
        assertEquals(ConsoleSystem.WII.takeIf { more }, ConsoleSystem.detectFromFileName("brawl.wbfs"))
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
        val sizes = listOf(0, 13, 4095, 4096, 700_000)
        val out = ByteArrayOutputStream()
        val stream = DataOutputStream(out)
        val sent = sizes.map { size -> NetpacketFrame(NetpacketFrame.CORE, ByteArray(size) { (it / 50).toByte() }) } +
            NetpacketFrame(NetpacketFrame.CORE, Random(1).nextBytes(100_000)) + // can't be made smaller
            NetpacketFrame(NetpacketFrame.APP, "ready".toByteArray())
        sent.forEach { NetpacketCodec.encode(it, stream) }
        assertTrue(out.size() < 200_000)
        val input = DataInputStream(ByteArrayInputStream(out.toByteArray()))
        for (frame in sent) {
            val got = NetpacketCodec.decode(input)
            assertEquals(frame.kind, got.kind)
            assertArrayEquals(frame.payload, got.payload)
        }
        assertEquals(-1, input.read())
    }

    @Test(expected = IOException::class)
    fun netpacketCodecRefusesNonsense() {
        NetpacketCodec.decode(DataInputStream(ByteArrayInputStream(ByteArray(9) { 0x7F })))
    }

    /** Two ends of a real socket: everything arrives in order, and the other end hears about the hang-up once. */
    @Test
    fun linkConnectionDelivers() {
        val server = ServerSocket(0)
        val a = Socket("127.0.0.1", server.localPort)
        val b = server.accept()
        val got = LinkedBlockingQueue<Int>()
        val ended = CountDownLatch(1)
        val one = LinkConnection("b", true, a, a.getInputStream(), a.getOutputStream())
        val two = LinkConnection("a", true, b, b.getInputStream(), b.getOutputStream())
        var ownEnd = false
        one.start({}, { ownEnd = true })
        two.start({ got += it.payload.size }, { ended.countDown() })
        for (i in 1..200) one.send(NetpacketFrame(NetpacketFrame.CORE, ByteArray(i * 40)))
        for (i in 1..200) assertEquals(i * 40, got.poll(5, TimeUnit.SECONDS))
        one.closeAfterSending()
        assertTrue(ended.await(5, TimeUnit.SECONDS))
        assertTrue(!ownEnd)
        server.close()
    }
}
