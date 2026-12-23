package com.emberdeck.emu.netplay

import java.io.DataInputStream
import java.io.DataOutputStream
import java.io.InputStream
import java.io.OutputStream

/**
 * Shared binary framing codec used by both Wi-Fi LAN (GBA/NDS/3DS) and
 * Bluetooth Classic RFCOMM (NDS/GBA local trading) transports.
 *
 * Frame layout:
 *   uint16 clientId (big-endian)
 *   int32  flags    (big-endian)
 *   int32  length   (big-endian)
 *   byte[] payload
 */
data class NetpacketFrame(
    val clientId: Int,
    val flags: Int,
    val payload: ByteArray
) {
    override fun equals(other: Any?): Boolean {
        if (this === other) return true
        if (other !is NetpacketFrame) return false
        return clientId == other.clientId && flags == other.flags && payload.contentEquals(other.payload)
    }

    override fun hashCode(): Int {
        var result = clientId
        result = 31 * result + flags
        result = 31 * result + payload.contentHashCode()
        return result
    }
}

object NetpacketCodec {
    private const val MAX_PACKET_SIZE = 2 * 1024 * 1024 // 2 MB sanity limit

    fun encode(frame: NetpacketFrame, out: OutputStream) {
        val dos = DataOutputStream(out)
        dos.writeShort(frame.clientId and 0xFFFF)
        dos.writeInt(frame.flags)
        dos.writeInt(frame.payload.size)
        dos.write(frame.payload)
        dos.flush()
    }

    fun decode(input: InputStream): NetpacketFrame {
        val dis = DataInputStream(input)
        val clientId = dis.readUnsignedShort()
        val flags = dis.readInt()
        val len = dis.readInt()
        if (len < 0 || len > MAX_PACKET_SIZE) {
            throw IllegalStateException("Invalid netpacket frame length: $len")
        }
        val payload = ByteArray(len)
        dis.readFully(payload)
        return NetpacketFrame(clientId = clientId, flags = flags, payload = payload)
    }
}
