package com.emberdeck.emu

import com.emberdeck.emu.netplay.LinkDelay
import com.emberdeck.emu.netplay.NetpacketCodec
import com.emberdeck.emu.netplay.NetpacketFrame
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.DataInputStream
import java.io.DataOutputStream

class LinkTest {
    @Test
    fun coreFramesCarryThePhonesNumber() {
        for (size in listOf(1, 300, 9000)) {
            val data = ByteArray(size) { it.toByte() }
            val out = ByteArrayOutputStream()
            NetpacketCodec.encode(NetpacketFrame.core(255, data), DataOutputStream(out))
            val got = NetpacketCodec.decode(DataInputStream(ByteArrayInputStream(out.toByteArray())))
            assertEquals(NetpacketFrame.CORE, got.kind)
            assertEquals(255, got.payload[0].toInt() and 0xFF)
            assertArrayEquals(data, got.coreData())
        }
    }

    @Test
    fun delayIsTheMiddleOfTheLastHalfMinute() {
        val delay = LinkDelay()
        assertNull(delay.usual())
        delay.add(500f)
        repeat(30) { delay.add(if (it % 10 == 0) 40f else 5f) }
        assertEquals(5f, delay.usual()!!, 0f)
        assertEquals(40f, delay.worst(), 0f)
        delay.add(-3f) // a clock that was set back
        assertEquals(5f, delay.usual()!!, 0f)
    }
}
