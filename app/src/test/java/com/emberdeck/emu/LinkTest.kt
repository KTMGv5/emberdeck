package com.emberdeck.emu

import com.emberdeck.emu.netplay.FastLane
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

    /** Two lanes with a network in between that does to each datagram what [fate] says: how often it arrives. */
    private fun overBadNetwork(count: Int, blocked: Boolean, fate: (java.util.Random) -> Int): Pair<List<Int>, List<Int>> {
        val here = java.net.InetAddress.getLoopbackAddress()
        val atHost = java.util.Collections.synchronizedList(ArrayList<Int>())
        val atGuest = java.util.Collections.synchronizedList(ArrayList<Int>())
        fun number(data: ByteArray) = java.nio.ByteBuffer.wrap(data).getInt()
        lateinit var guest: FastLane
        lateinit var host: FastLane
        host = FastLane(77, null, null, { atHost += number(it) }, { guest.received(it) })
        val middle = java.net.DatagramSocket(0, here)
        guest = FastLane.to(here, middle.localPort, 77, { atGuest += number(it) }, { host.received(it) })
        val random = java.util.Random(5)
        var cut = false
        val network = Thread {
            var guestAt: java.net.SocketAddress? = null
            val packet = java.net.DatagramPacket(ByteArray(8000), 8000)
            runCatching {
                while (true) {
                    packet.length = 8000
                    middle.receive(packet)
                    val fromHost = packet.port == host.port
                    if (!fromHost) guestAt = packet.socketAddress
                    val to = if (fromHost) guestAt else java.net.InetSocketAddress(here, host.port)
                    if (!cut) repeat(fate(random)) { middle.send(java.net.DatagramPacket(packet.data.copyOf(packet.length), packet.length, to)) }
                }
            }
        }.apply { isDaemon = true; start() }
        host.start()
        guest.start()
        val until = System.currentTimeMillis() + 5000
        while (!(host.open && guest.open) && System.currentTimeMillis() < until) Thread.sleep(5)
        cut = blocked
        repeat(count) {
            val data = java.nio.ByteBuffer.allocate(if (it % 50 == 0) 2050 else 60).putInt(it).array()
            host.send(data)
            guest.send(data)
            Thread.sleep(2)
        }
        val end = System.currentTimeMillis() + 6000
        while ((atHost.size < count || atGuest.size < count) && System.currentTimeMillis() < end) Thread.sleep(5)
        host.close(); guest.close(); middle.close(); network.join(1000)
        return atHost.toList() to atGuest.toList()
    }

    @Test
    fun fastLaneLosesNothing() {
        // A third gets lost, some come twice
        val (host, guest) = overBadNetwork(400, blocked = false) { if (it.nextInt(3) == 0) 0 else 1 + it.nextInt(2) }
        assertEquals((0 until 400).toList(), host)
        assertEquals((0 until 400).toList(), guest)
    }

    @Test
    fun fastLaneFindsAWayAroundABlock() {
        val (host, guest) = overBadNetwork(50, blocked = true) { 1 }
        assertEquals((0 until 50).toList(), host)
        assertEquals((0 until 50).toList(), guest)
    }

    @Test
    fun fastLaneIgnoresStrangers() {
        val got = ArrayList<ByteArray>()
        val lane = FastLane(77, null, null, { got += it }, {})
        val packet = java.nio.ByteBuffer.allocate(18).putInt(78).putInt(0).putInt(0).putShort(4).putInt(9).array()
        assertEquals(false, lane.received(packet))
        assertEquals(false, lane.received(ByteArray(3)))
        java.nio.ByteBuffer.wrap(packet).putInt(77).putShort(12, 4000) // says it is longer than it is
        assertEquals(true, lane.received(packet))
        assertEquals(0, got.size)
        lane.close()
    }

    @Test
    fun aPhoneOnTwoNetworksIsListedOnce() {
        val router = com.emberdeck.emu.netplay.WifiPhone("Phone", "10.0.0.5", 1, "Game", "a")
        val direct = router.copy(address = "192.168.49.1", direct = true)
        val twin = router.copy(address = "10.0.0.6", id = "b")
        val old = router.copy(address = "10.0.0.7", id = "")
        val found = com.emberdeck.emu.netplay.WifiPhone.merge(listOf(router, twin, direct, old, old.copy(address = "10.0.0.8")))
        org.junit.Assert.assertEquals(listOf("192.168.49.1", "10.0.0.6", "10.0.0.7", "10.0.0.8"), found.map { it.address })
        org.junit.Assert.assertEquals(listOf("10.0.0.5"), found[0].otherAddresses)
    }

    @Test
    fun onlyAddressesInTheSameNetworkAreDirect() {
        fun same(a: String, b: String, prefix: Int) = com.emberdeck.emu.netplay.LinkFinder.sameNetwork(java.net.InetAddress.getByName(a), java.net.InetAddress.getByName(b), prefix)
        org.junit.Assert.assertTrue(same("192.168.49.1", "192.168.49.200", 24))
        org.junit.Assert.assertFalse(same("192.168.49.1", "192.168.2.200", 24))
        org.junit.Assert.assertFalse(same("10.0.0.1", "10.0.0.200", 25))
    }

    @Test
    fun aLateConfirmationCountsAsOneStall() {
        val stalls = mutableListOf<Long>()
        val lane = FastLane(77, null, null, {}, {}, { stalls += it })
        fun confirm(next: Int) = lane.received(java.nio.ByteBuffer.allocate(8).putInt(77).putInt(next).array())
        lane.send(byteArrayOf(1))
        confirm(1)
        lane.send(byteArrayOf(2))
        Thread.sleep(40)
        lane.send(byteArrayOf(3))
        Thread.sleep(80)
        confirm(2)
        confirm(3)
        lane.close()
        org.junit.Assert.assertEquals(1, stalls.size)
        org.junit.Assert.assertTrue(stalls[0] >= 120)
    }
}
