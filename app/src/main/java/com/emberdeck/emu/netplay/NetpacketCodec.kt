package com.emberdeck.emu.netplay

import java.io.DataInputStream
import java.io.DataOutputStream
import java.io.IOException
import java.util.zip.Deflater
import java.util.zip.Inflater

/** One message between two linked phones. */
class NetpacketFrame(val kind: Int, val payload: ByteArray) {
    /** The core's own data, without the number in front. */
    fun coreData() = payload.copyOfRange(1, payload.size)

    companion object {
        /** [phone] is who it's for on the way to the waiting phone, and who it's from on the way back. */
        fun core(phone: Int, data: ByteArray) = NetpacketFrame(CORE, ByteArray(data.size + 1).also {
            it[0] = phone.toByte()
            data.copyInto(it, 1)
        })

        /** From the emulator core on one phone to the one on another, after the number of a phone. */
        const val CORE = 0
        /** Between the two apps, as text. */
        const val APP = 1
        /** A datagram of the [FastLane] that takes the TCP line. */
        const val LANE = 2
    }
}

/** On the wire: a byte with the kind, the length as four bytes, the content. Long content is compressed. */
object NetpacketCodec {
    private const val COMPRESSED = 0x80
    private const val COMPRESS_FROM = 4096
    private const val MAX_SIZE = 8 * 1024 * 1024

    fun encode(frame: NetpacketFrame, out: DataOutputStream) {
        if (frame.payload.size < COMPRESS_FROM) {
            out.writeByte(frame.kind)
            out.writeInt(frame.payload.size)
            out.write(frame.payload)
            return
        }
        val deflater = Deflater(Deflater.BEST_SPEED)
        try {
            deflater.setInput(frame.payload)
            deflater.finish()
            val buffer = ByteArray(frame.payload.size + frame.payload.size / 100 + 64)
            var size = 0
            while (!deflater.finished()) size += deflater.deflate(buffer, size, buffer.size - size)
            out.writeByte(frame.kind or COMPRESSED)
            out.writeInt(size + 4)
            out.writeInt(frame.payload.size)
            out.write(buffer, 0, size)
        } finally {
            deflater.end()
        }
    }

    fun decode(input: DataInputStream): NetpacketFrame {
        val kind = input.readUnsignedByte()
        val length = input.readInt()
        if (length !in 0..MAX_SIZE) throw IOException("Bad message length $length")
        if (kind and COMPRESSED == 0) return NetpacketFrame(kind, ByteArray(length).also(input::readFully))
        val size = input.readInt()
        if (size !in 0..MAX_SIZE || length < 4) throw IOException("Bad message length $size")
        val packed = ByteArray(length - 4).also(input::readFully)
        val inflater = Inflater()
        try {
            inflater.setInput(packed)
            val payload = ByteArray(size)
            var done = 0
            while (done < size) {
                val n = inflater.inflate(payload, done, size - done)
                if (n == 0) throw IOException("Broken message")
                done += n
            }
            return NetpacketFrame(kind and COMPRESSED.inv(), payload)
        } catch (e: java.util.zip.DataFormatException) {
            throw IOException(e)
        } finally {
            inflater.end()
        }
    }
}
