package com.emberdeck.emu.netplay

import java.io.BufferedInputStream
import java.io.BufferedOutputStream
import java.io.Closeable
import java.io.DataInputStream
import java.io.DataOutputStream
import java.io.InputStream
import java.io.OutputStream
import java.util.concurrent.LinkedBlockingQueue
import java.util.concurrent.atomic.AtomicBoolean

/**
 * An open line to another phone, whatever it runs over. Sending never blocks, so that the game
 * doesn't wait for the radio. [onEnd] comes once, unless this phone closed the line itself.
 */
class LinkConnection(
    val peerName: String,
    val overWifi: Boolean,
    private val socket: Closeable,
    private val input: InputStream,
    private val output: OutputStream,
    /** For the [FastLane]. Only known over Wi-Fi. */
    val address: java.net.InetAddress? = null
) {
    private val closed = AtomicBoolean(false)
    private val outbox = LinkedBlockingQueue<NetpacketFrame>()
    private var onEnd: () -> Unit = {}
    @Volatile private var lane: FastLane? = null

    fun start(onFrame: (NetpacketFrame) -> Unit, onEnd: () -> Unit) {
        this.onEnd = onEnd
        thread("reader") {
            val stream = DataInputStream(BufferedInputStream(input, 16 * 1024))
            while (!closed.get()) {
                val frame = NetpacketCodec.decode(stream)
                if (frame.kind == NetpacketFrame.LANE) lane?.received(frame.payload) else onFrame(frame)
            }
        }
        thread("writer") {
            val stream = DataOutputStream(BufferedOutputStream(output, 16 * 1024))
            while (!closed.get()) {
                NetpacketCodec.encode(outbox.take(), stream)
                if (outbox.isEmpty()) stream.flush()
            }
        }
    }

    fun send(frame: NetpacketFrame) {
        if (closed.get()) return
        val fast = lane
        if (fast != null && fast.open && frame.kind == NetpacketFrame.CORE && frame.payload.size <= FastLane.MAX_PACKET) fast.send(frame.payload)
        else outbox.put(frame)
    }

    /** Opens the way for the game's packets that [make] gives, which gets the way around it. */
    fun widen(make: ((ByteArray) -> Unit) -> FastLane): FastLane? {
        if (closed.get() || lane != null) return null
        val fast = make { outbox.put(NetpacketFrame(NetpacketFrame.LANE, it)) }
        lane = fast
        fast.start()
        if (closed.get()) fast.close()
        return fast
    }

    /** Sends what is still waiting, so that the other phone learns why, then hangs up. */
    fun closeAfterSending() {
        Thread {
            val until = System.nanoTime() + 500_000_000
            while (outbox.isNotEmpty() && System.nanoTime() < until) Thread.sleep(10)
            Thread.sleep(100)
            close()
        }.apply { isDaemon = true }.start()
    }

    fun close() {
        if (closed.getAndSet(true)) return
        release()
    }

    private fun release() {
        lane?.close()
        runCatching { socket.close() }
        outbox.put(NetpacketFrame(NetpacketFrame.APP, ByteArray(0))) // lets the writer notice
    }

    private fun thread(name: String, work: () -> Unit) = Thread({
        try {
            work()
        } catch (_: Exception) {
            if (!closed.getAndSet(true)) {
                release()
                onEnd()
            }
        }
    }, "link-$name").apply { isDaemon = true; priority = Thread.MAX_PRIORITY }.start()
}
