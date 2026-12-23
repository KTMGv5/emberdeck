package com.emberdeck.emu.netplay

import android.content.Context
import android.net.wifi.WifiManager
import android.util.Log
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.BufferedInputStream
import java.io.BufferedOutputStream
import java.net.DatagramPacket
import java.net.DatagramSocket
import java.net.Inet4Address
import java.net.InetAddress
import java.net.InetSocketAddress
import java.net.NetworkInterface
import java.net.ServerSocket
import java.net.Socket
import java.util.concurrent.atomic.AtomicBoolean

data class DiscoveredWifiHost(
    val hostName: String,
    val systemId: String,
    val ipAddress: String,
    val port: Int
)

/**
 * Low-latency local Wi-Fi link transport for GBA/NDS/3DS wireless/cable play.
 * Uses UDP broadcast discovery (port 45120) and TCP_NODELAY streaming (port 45121).
 */
class WifiLinkTransport(
    private val context: Context,
    private val onConnected: (localClientId: Int, peerClientId: Int, peerLabel: String) -> Unit,
    private val onPacketReceived: (frame: NetpacketFrame) -> Unit,
    private val onDisconnected: (reason: String) -> Unit
) {
    private val running = AtomicBoolean(false)
    private var serverSocket: ServerSocket? = null
    private var socket: Socket? = null
    private var output: BufferedOutputStream? = null
    private var beaconSocket: DatagramSocket? = null
    private var readerThread: Thread? = null
    private var beaconThread: Thread? = null
    private val writeLock = Any()

    val isConnected: Boolean get() = socket?.isConnected == true && socket?.isClosed == false

    fun getLocalIpAddress(): String {
        try {
            val ifaces = NetworkInterface.getNetworkInterfaces()
            while (ifaces.hasMoreElements()) {
                val iface = ifaces.nextElement()
                if (!iface.isUp || iface.isLoopback) continue
                val addrs = iface.inetAddresses
                while (addrs.hasMoreElements()) {
                    val addr = addrs.nextElement()
                    if (addr is Inet4Address && !addr.isLoopbackAddress) {
                        return addr.hostAddress ?: continue
                    }
                }
            }
        } catch (_: Exception) {
        }
        return "0.0.0.0"
    }

    fun startHosting(hostName: String, systemId: String, onWaiting: (ip: String, port: Int) -> Unit) {
        stop()
        running.set(true)
        val ip = getLocalIpAddress()

        beaconThread = Thread {
            try {
                beaconSocket = DatagramSocket().apply { broadcast = true }
                val payload = "NC_LINK|1|$hostName|$systemId|$TCP_PORT".toByteArray(Charsets.UTF_8)
                val bcast = InetAddress.getByName("255.255.255.255")
                while (running.get() && !isConnected) {
                    try {
                        beaconSocket?.send(DatagramPacket(payload, payload.size, bcast, DISCOVERY_PORT))
                    } catch (_: Exception) {
                    }
                    Thread.sleep(1000)
                }
            } catch (_: Exception) {
            } finally {
                beaconSocket?.close()
                beaconSocket = null
            }
        }.apply { isDaemon = true; start() }

        readerThread = Thread {
            try {
                val ss = ServerSocket()
                ss.reuseAddress = true
                ss.bind(InetSocketAddress(TCP_PORT))
                serverSocket = ss
                onWaiting(ip, TCP_PORT)

                val client = ss.accept()
                client.tcpNoDelay = true
                socket = client
                output = BufferedOutputStream(client.getOutputStream())
                val peerIp = client.inetAddress.hostAddress ?: "Wi-Fi Peer"
                onConnected(HOST_CLIENT_ID, GUEST_CLIENT_ID, peerIp)
                readLoop(BufferedInputStream(client.getInputStream()))
            } catch (e: Exception) {
                if (running.get()) {
                    Log.w(TAG, "Host error: ${e.message}")
                    onDisconnected(e.message ?: "Host socket closed")
                }
            } finally {
                stop()
            }
        }.apply { isDaemon = true; start() }
    }

    fun connectToHost(hostIp: String, port: Int = TCP_PORT) {
        stop()
        running.set(true)
        readerThread = Thread {
            try {
                val s = Socket()
                s.tcpNoDelay = true
                s.connect(InetSocketAddress(hostIp, port), 8000)
                socket = s
                output = BufferedOutputStream(s.getOutputStream())
                onConnected(GUEST_CLIENT_ID, HOST_CLIENT_ID, hostIp)
                readLoop(BufferedInputStream(s.getInputStream()))
            } catch (e: Exception) {
                if (running.get()) {
                    Log.w(TAG, "Client error: ${e.message}")
                    onDisconnected(e.message ?: "Connection failed")
                }
            } finally {
                stop()
            }
        }.apply { isDaemon = true; start() }
    }

    suspend fun discoverHosts(timeoutMs: Long = 2500L): List<DiscoveredWifiHost> = withContext(Dispatchers.IO) {
        val found = linkedMapOf<String, DiscoveredWifiHost>()
        val wifiMgr = context.applicationContext.getSystemService(Context.WIFI_SERVICE) as? WifiManager
        val lock = wifiMgr?.createMulticastLock("emberdeck_discovery")?.apply {
            setReferenceCounted(false)
            acquire()
        }
        var ds: DatagramSocket? = null
        try {
            ds = DatagramSocket(DISCOVERY_PORT).apply {
                reuseAddress = true
                soTimeout = 400
            }
            val buf = ByteArray(512)
            val deadline = System.currentTimeMillis() + timeoutMs
            while (System.currentTimeMillis() < deadline) {
                val pkt = DatagramPacket(buf, buf.size)
                try {
                    ds.receive(pkt)
                    val msg = String(pkt.data, 0, pkt.length, Charsets.UTF_8)
                    val parts = msg.split('|')
                    if (parts.size >= 5 && parts[0] == "NC_LINK") {
                        val ip = pkt.address.hostAddress ?: continue
                        val port = parts[4].toIntOrNull() ?: TCP_PORT
                        found[ip] = DiscoveredWifiHost(
                            hostName = parts[2],
                            systemId = parts[3],
                            ipAddress = ip,
                            port = port
                        )
                    }
                } catch (_: Exception) {
                }
            }
        } catch (_: Exception) {
        } finally {
            ds?.close()
            lock?.release()
        }
        found.values.toList()
    }

    fun send(frame: NetpacketFrame) {
        val out = output ?: return
        synchronized(writeLock) {
            try {
                NetpacketCodec.encode(frame, out)
            } catch (e: Exception) {
                if (running.get()) {
                    onDisconnected("Send failed: ${e.message}")
                    stop()
                }
            }
        }
    }

    private fun readLoop(input: BufferedInputStream) {
        while (running.get()) {
            val frame = NetpacketCodec.decode(input)
            onPacketReceived(frame)
        }
    }

    fun stop() {
        val wasRunning = running.getAndSet(false)
        try { beaconSocket?.close() } catch (_: Exception) {}
        try { socket?.close() } catch (_: Exception) {}
        try { serverSocket?.close() } catch (_: Exception) {}
        beaconSocket = null
        socket = null
        serverSocket = null
        output = null
        if (wasRunning) {
            Log.i(TAG, "Wi-Fi link stopped")
        }
    }

    companion object {
        private const val TAG = "WifiLinkTransport"
        const val DISCOVERY_PORT = 45120
        const val TCP_PORT = 45121
        const val HOST_CLIENT_ID = 0
        const val GUEST_CLIENT_ID = 1
    }
}
