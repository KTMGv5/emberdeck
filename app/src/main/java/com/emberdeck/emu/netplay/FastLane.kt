package com.emberdeck.emu.netplay

import java.io.Closeable
import java.net.DatagramPacket
import java.net.DatagramSocket
import java.net.InetAddress
import java.net.InetSocketAddress
import java.net.SocketAddress
import java.nio.ByteBuffer

/**
 * Carries the small packets of a game over UDP, next to the TCP line. TCP holds everything back once one packet is
 * late, for up to a second. Here each packet travels again with the next ones until the other phone has said that it
 * came, so a lost one is replaced within a few milliseconds. They are handed on in order, each one once.
 *
 * The waiting phone opens one with [target] null and tells the other its [port] and the [token]. The other one speaks
 * first, so that it also works from behind a router.
 *
 * A datagram: the token, the number of the packet expected next, then packets with their number and length.
 */
class FastLane(
    private val token: Int,
    private val target: SocketAddress?,
    /** The only one listened to, when it is known. */
    private val from: InetAddress?,
    private val onPacket: (ByteArray) -> Unit,
    /** Takes a datagram to the other phone's [received] some other way, if the lane gets blocked. */
    private val detour: (ByteArray) -> Unit,
    /** Hears how many milliseconds a packet took to be confirmed, if that was long enough to see in the game. */
    private val onStall: (Long) -> Unit = {}
) : Closeable {
    private class Waiting(val number: Int, val data: ByteArray, var sentAt: Long) {
        val firstSentAt = sentAt
    }

    private val socket = DatagramSocket()
    val port get() = socket.localPort
    /** Whether the other phone has been heard here, so that packets can go this way. */
    @Volatile var open = false
        private set

    @Volatile private var closed = false
    @Volatile private var peer: SocketAddress? = target
    private val lock = Any()
    private val waiting = ArrayDeque<Waiting>()
    private var nextNumber = 0
    private var ackedAt = now()
    private var stallEnded = 0L
    private var spokeAt = 0L
    private var detourAt = 0L
    /** Since when the other phone waits to hear that its packets came, or 0. */
    private var owedSince = 0L

    private val inLock = Any()
    private val early = HashMap<Int, ByteArray>()
    @Volatile private var expected = 0

    fun start() {
        runCatching { socket.trafficClass = 0xA0 }
        socket.soTimeout = TICK_MS
        Thread({
            val packet = DatagramPacket(ByteArray(MAX_PACKET + 64), MAX_PACKET + 64)
            while (!closed) {
                try {
                    packet.length = packet.data.size
                    socket.receive(packet)
                    if (from == null || packet.address == from) {
                        if (received(packet.data.copyOf(packet.length))) peer = packet.socketAddress
                    }
                } catch (_: java.net.SocketTimeoutException) {
                } catch (_: Exception) {
                    // Sending to a phone that is gone can end up here. The TCP line decides about that
                    if (!closed) Thread.sleep(TICK_MS.toLong())
                }
                runCatching { tick() }
            }
        }, "link-fast").apply { isDaemon = true; priority = Thread.MAX_PRIORITY }.start()
    }

    fun send(data: ByteArray) = synchronized(lock) {
        val time = now()
        if (waiting.isEmpty()) ackedAt = time
        waiting.addLast(Waiting(nextNumber++, data, time))
        // The last few go along, in case one of them was lost
        var size = 0
        var first = waiting.size - 1
        while (first > 0 && waiting.size - first <= REPEAT && size + data.size + waiting[first - 1].data.size < MAX_REPEATED) size += waiting[--first].data.size
        speak(waiting.subList(first, waiting.size), time)
    }

    /** Resends what hasn't come after a while, and says what has come if there is nothing else to send. */
    private fun tick() {
        // Not under the lock, as nobody knows what the other way waits for
        repeatWaiting()?.let(detour)
    }

    /** Gives what has to go the other way, if the lane is blocked. */
    private fun repeatWaiting(): ByteArray? = synchronized(lock) {
        var around: ByteArray? = null
        val time = now()
        val oldest = waiting.firstOrNull()
        when {
            oldest != null && time - oldest.sentAt >= RESEND_MS -> {
                var group = ArrayList<Waiting>()
                var size = 0
                for (one in waiting.take(MAX_RESENT)) {
                    if (group.isNotEmpty() && size + one.data.size > MAX_REPEATED) {
                        speak(group, time)
                        group = ArrayList()
                        size = 0
                    }
                    one.sentAt = time
                    group += one
                    size += one.data.size
                }
                speak(group, time)
                if (time - ackedAt > BLOCKED_MS && time - detourAt > DETOUR_MS) {
                    detourAt = time
                    around = datagram(waiting.take(MAX_RESENT))
                }
            }
            (owedSince != 0L && time - owedSince >= ANSWER_MS) || time - spokeAt > QUIET_MS -> speak(emptyList(), time)
        }
        around
    }

    private fun speak(packets: List<Waiting>, time: Long) {
        val to = peer ?: return
        spokeAt = time
        owedSince = 0
        val bytes = datagram(packets)
        runCatching { socket.send(DatagramPacket(bytes, bytes.size, to)) }
    }

    private fun datagram(packets: List<Waiting>): ByteArray {
        val out = ByteBuffer.allocate(8 + packets.sumOf { 6 + it.data.size })
        out.putInt(token).putInt(expected)
        for (one in packets) out.putInt(one.number).putShort(one.data.size.toShort()).put(one.data)
        return out.array()
    }

    /** Whether it was meant for this lane. */
    fun received(datagram: ByteArray): Boolean {
        if (datagram.size < 8) return false
        val input = ByteBuffer.wrap(datagram)
        if (input.getInt() != token) return false
        val confirmed = input.getInt()
        var stall = 0L
        synchronized(lock) {
            // Those sent during a stall are part of the same one
            waiting.firstOrNull()?.takeIf { it.number < confirmed && it.firstSentAt >= stallEnded }?.let {
                val time = now()
                if (time - it.firstSentAt > STALL_MS) {
                    stall = time - it.firstSentAt
                    stallEnded = time
                }
            }
            while (waiting.isNotEmpty() && waiting.first().number < confirmed) {
                waiting.removeFirst()
                ackedAt = now()
            }
            if (input.hasRemaining() && owedSince == 0L) owedSince = now()
        }
        if (stall > 0) onStall(stall)
        open = true
        synchronized(inLock) {
            while (input.remaining() >= 6) {
                val number = input.getInt()
                val size = input.getShort().toInt() and 0xFFFF
                if (size > input.remaining()) break
                val data = ByteArray(size).also(input::get)
                if (number >= expected && number - expected < MAX_EARLY) early.putIfAbsent(number, data)
            }
            while (true) {
                val next = early.remove(expected) ?: break
                expected++
                onPacket(next)
            }
        }
        return true
    }

    override fun close() {
        closed = true
        socket.close()
    }

    private fun now() = System.nanoTime() / 1_000_000

    companion object {
        /** Bigger ones take the TCP line. */
        const val MAX_PACKET = 4096
        private const val TICK_MS = 5
        private const val ANSWER_MS = 6
        private const val RESEND_MS = 25
        private const val STALL_MS = 50
        private const val QUIET_MS = 100
        private const val BLOCKED_MS = 1000
        private const val DETOUR_MS = 50
        private const val REPEAT = 3
        private const val MAX_REPEATED = 1200
        private const val MAX_RESENT = 64
        private const val MAX_EARLY = 4096

        fun to(address: InetAddress, port: Int, token: Int, onPacket: (ByteArray) -> Unit, detour: (ByteArray) -> Unit, onStall: (Long) -> Unit = {}) =
            FastLane(token, InetSocketAddress(address, port), address, onPacket, detour, onStall)
    }
}
