package com.emberdeck.emu.netplay

import android.Manifest
import android.annotation.SuppressLint
import android.bluetooth.BluetoothAdapter
import android.bluetooth.BluetoothClass
import android.bluetooth.BluetoothDevice
import android.bluetooth.BluetoothManager
import android.bluetooth.BluetoothSocket
import android.content.Context
import android.content.pm.PackageManager
import android.net.wifi.WifiManager
import android.os.Build
import android.util.Log
import androidx.core.content.ContextCompat
import java.io.Closeable
import java.io.IOException
import java.net.DatagramPacket
import java.net.DatagramSocket
import java.net.Inet4Address
import java.net.InetAddress
import java.net.InetSocketAddress
import java.net.NetworkInterface
import java.net.ServerSocket
import java.net.Socket
import java.util.UUID
import java.util.concurrent.atomic.AtomicBoolean

/** A phone that waits for us on the same Wi-Fi. */
data class WifiPhone(
    val name: String, val address: String, val port: Int, val game: String,
    /** The same on all networks for as long as it waits. "" from an older Emberdeck. */
    val id: String = "",
    /** Whether [address] is reached over Wi-Fi Direct, without a router in between. */
    val direct: Boolean = false,
    /** Where else to try, if it can't be reached there. */
    val otherAddresses: List<String> = emptyList()
) {
    companion object {
        /** A phone on two networks is heard on both. Lists each once, by the direct way if there is one. */
        fun merge(heard: Collection<WifiPhone>) = heard.groupBy { it.id.ifEmpty { it.address } }.values.map { ways ->
            val best = ways.firstOrNull { it.direct } ?: ways.first()
            best.copy(otherAddresses = ways.map { it.address }.distinct() - best.address)
        }
    }
}

/** Brings two phones together, over Wi-Fi (or one phone's hotspot) or Bluetooth. */
class LinkFinder(private val context: Context) {

    private val bluetooth: BluetoothAdapter?
        get() = (context.getSystemService(Context.BLUETOOTH_SERVICE) as? BluetoothManager)?.adapter

    val hasBluetooth get() = bluetooth != null
    val bluetoothOn get() = bluetooth?.isEnabled == true
    val bluetoothAllowed
        get() = Build.VERSION.SDK_INT < Build.VERSION_CODES.S ||
            ContextCompat.checkSelfPermission(context, Manifest.permission.BLUETOOTH_CONNECT) == PackageManager.PERMISSION_GRANTED

    /** Paired devices that could run Emberdeck, so no headphones or game controllers. */
    @SuppressLint("MissingPermission")
    fun pairedPhones(): List<BluetoothDevice> {
        if (!bluetoothAllowed || !bluetoothOn) return emptyList()
        return bluetooth?.bondedDevices.orEmpty().filter {
            when (it.bluetoothClass?.majorDeviceClass) {
                BluetoothClass.Device.Major.PHONE, BluetoothClass.Device.Major.COMPUTER,
                BluetoothClass.Device.Major.UNCATEGORIZED, BluetoothClass.Device.Major.MISC, null -> true
                else -> false
            }
        }.sortedBy { it.bluetoothClass?.majorDeviceClass != BluetoothClass.Device.Major.PHONE }
    }

    /** Local networks this phone is on, the Wi-Fi first. Mobile data and VPNs can't reach another phone. */
    private fun networks() = runCatching {
        NetworkInterface.getNetworkInterfaces().toList()
            .filter { it.isUp && !it.isLoopback && !it.isPointToPoint && !it.name.startsWith("rmnet") && !it.name.startsWith("dummy") }
            .sortedBy { !it.name.startsWith("wlan") }
            .flatMap { it.interfaceAddresses }.filter { it.address is Inet4Address }
    }.getOrDefault(emptyList())

    /** Whether [address] belongs to a phone that this one is connected to over Wi-Fi Direct. */
    fun isDirect(address: InetAddress?): Boolean = address != null && runCatching {
        NetworkInterface.getNetworkInterfaces().toList().filter { it.isUp && it.name.startsWith("p2p") }
            .flatMap { it.interfaceAddresses }.any { it.address is Inet4Address && sameNetwork(it.address, address, it.networkPrefixLength.toInt()) }
    }.getOrDefault(false)

    /** Whether this phone is on a Wi-Fi network, not counting Wi-Fi Direct. Without one, Android keeps looking for one. */
    fun onWifiNetwork(): Boolean = runCatching {
        val connectivity = context.getSystemService(Context.CONNECTIVITY_SERVICE) as android.net.ConnectivityManager
        @Suppress("DEPRECATION")
        connectivity.allNetworks.mapNotNull { connectivity.getNetworkCapabilities(it) }.any {
            it.hasTransport(android.net.NetworkCapabilities.TRANSPORT_WIFI) && !it.hasCapability(android.net.NetworkCapabilities.NET_CAPABILITY_WIFI_P2P)
        }
    }.getOrDefault(true)

    fun wifiAddress(): String? = networks().firstOrNull()?.address?.hostAddress

    /**
     * Waits for the other phone, over Wi-Fi and Bluetooth at once. The first to arrive gets the line.
     * Close the result to stop waiting; [onFailed] only comes if no way of waiting works.
     * [onBluetoothStuck] comes if Bluetooth is on but refuses to listen.
     * With [many], the Wi-Fi stays open for more phones until the result is closed.
     */
    @SuppressLint("MissingPermission")
    fun wait(game: String, many: Boolean, onConnected: (LinkConnection) -> Unit, onBluetoothStuck: () -> Unit, onFailed: () -> Unit): Closeable {
        val doors = java.util.concurrent.CopyOnWriteArrayList<Closeable>()
        val done = AtomicBoolean(false)
        val open = java.util.concurrent.atomic.AtomicInteger(2)
        fun closeDoors() = doors.forEach { runCatching { it.close() } }
        val linked = AtomicBoolean(false)
        fun arrived(make: () -> LinkConnection, socket: Closeable) {
            if (done.getAndSet(true)) socket.close() else {
                closeDoors()
                onConnected(make())
            }
        }
        fun door(name: String, work: () -> Unit) = background(name) {
            try {
                work()
            } catch (e: Exception) {
                Log.i(TAG, "waiting over $name ended: ${e.message}")
            }
            if (open.decrementAndGet() == 0 && !done.getAndSet(true)) onFailed()
        }
        door("Wi-Fi") {
            if (wifiAddress() == null) throw IOException("not on a local network")
            val server = ServerSocket()
            doors += server
            server.reuseAddress = true
            server.bind(InetSocketAddress(WIFI_PORT))
            beacon(game, done, linked)
            while (many) {
                val socket = server.accept()
                linked.set(true)
                // Listening over Bluetooth takes air time from the Wi-Fi
                doors.filter { it !== server }.forEach { runCatching { it.close() } }
                hurry(socket)
                onConnected(LinkConnection(socket.inetAddress.hostAddress ?: "phone", true, socket, socket.getInputStream(), socket.getOutputStream(), socket.inetAddress))
            }
            val socket = server.accept()
            hurry(socket)
            val name = socket.inetAddress.hostAddress ?: "phone"
            arrived({ LinkConnection(name, true, socket, socket.getInputStream(), socket.getOutputStream(), socket.inetAddress) }, socket)
        }
        door("Bluetooth") {
            if (!bluetoothAllowed || !bluetoothOn) throw IOException("off or not allowed")
            var tries = 0
            var socket: BluetoothSocket? = null
            while (socket == null) {
                val server = bluetooth!!.listenUsingRfcommWithServiceRecord("Emberdeck link", BLUETOOTH_ID)
                doors += server
                if (done.get() || linked.get()) server.close()
                val since = System.nanoTime()
                try {
                    socket = server.accept()
                } catch (e: IOException) {
                    if (done.get() || linked.get()) throw e
                    // Android 14 hands out a channel that doesn't exist about every 30th time. The next one is fine.
                    Log.i(TAG, "listening over Bluetooth failed: ${e.message}")
                    runCatching { server.close() }
                    if (System.nanoTime() - since < 2_000_000_000 && ++tries >= 4) {
                        onBluetoothStuck()
                        throw e
                    }
                    Thread.sleep(150)
                }
            }
            val name = socket.remoteDevice?.name ?: "phone"
            arrived({ LinkConnection(name, false, socket, socket.inputStream, socket.outputStream) }, socket)
        }
        return Closeable {
            done.set(true)
            closeDoors()
        }
    }

    /** Takes calls from linked phones whose line was cut. New ones don't learn of it. Null if that isn't possible. */
    fun waitAgain(onConnected: (LinkConnection) -> Unit): ServerSocket? {
        val server = try {
            ServerSocket(0)
        } catch (e: IOException) {
            Log.w(TAG, "waiting for cut lines: ${e.message}")
            return null
        }
        Log.i(TAG, "cut lines come back at port ${server.localPort}")
        background("again") {
            while (true) {
                val socket = server.accept()
                runCatching {
                    hurry(socket)
                    onConnected(LinkConnection(socket.inetAddress.hostAddress ?: "phone", true, socket, socket.getInputStream(), socket.getOutputStream(), socket.inetAddress))
                }
            }
        }
        return server
    }

    /** Says "here I am" to the local network until the other phone has come. */
    private fun beacon(game: String, done: AtomicBoolean, linked: AtomicBoolean) = background("beacon") {
        DatagramSocket().use { socket ->
            socket.broadcast = true
            val id = java.lang.Long.toHexString(java.security.SecureRandom().nextLong())
            val text = listOf(BEACON, WIFI_PORT, clean(Build.MODEL), clean(game), id).joinToString("|").toByteArray()
            while (!done.get()) {
                val targets = networks().mapNotNull { it.broadcast } + InetAddress.getByName("255.255.255.255")
                for (to in targets.distinct()) runCatching { socket.send(DatagramPacket(text, text.size, to, BEACON_PORT)) }
                Thread.sleep(if (linked.get()) 1500 else 500)
            }
        }
    }

    /** Listens for waiting phones. Blocks for [millis], or until the first one has been heard for a moment. */
    fun search(millis: Long): List<WifiPhone> {
        val found = linkedMapOf<String, WifiPhone>()
        val wifi = context.applicationContext.getSystemService(Context.WIFI_SERVICE) as? WifiManager
        val lock = wifi?.createMulticastLock("emberdeck-search")?.apply { setReferenceCounted(false); acquire() }
        try {
            DatagramSocket(null).use { socket ->
                socket.reuseAddress = true
                socket.bind(InetSocketAddress(BEACON_PORT))
                socket.soTimeout = 300
                val packet = DatagramPacket(ByteArray(512), 512)
                var end = System.currentTimeMillis() + millis
                while (System.currentTimeMillis() < end) {
                    packet.length = 512
                    try {
                        socket.receive(packet)
                    } catch (_: java.net.SocketTimeoutException) {
                        continue
                    }
                    val parts = String(packet.data, 0, packet.length).split('|')
                    val address = packet.address.hostAddress ?: continue
                    if (parts.size < 4 || parts[0] != BEACON) continue
                    if (found.isEmpty()) end = minOf(end, System.currentTimeMillis() + 900)
                    found[address] = WifiPhone(parts[2], address, parts[1].toIntOrNull() ?: WIFI_PORT, parts[3], parts.getOrElse(4) { "" }, isDirect(packet.address))
                }
            }
        } catch (e: IOException) {
            Log.w(TAG, "search: ${e.message}")
        } finally {
            lock?.release()
        }
        return WifiPhone.merge(found.values)
    }

    /** Calls a waiting phone. [onFailed] gets a sentence for the player. Close the result to give up. */
    fun callWifi(address: String, port: Int, name: String, timeout: Int = 6000, onConnected: (LinkConnection) -> Unit, onFailed: (String) -> Unit): Closeable {
        val socket = Socket()
        return call(socket, onFailed, "Couldn't reach $name. Both phones must be on the same Wi-Fi, and the other one must be waiting.") {
            hurry(socket)
            socket.connect(InetSocketAddress(address, port), timeout)
            onConnected(LinkConnection(name, true, socket, socket.getInputStream(), socket.getOutputStream(), socket.inetAddress))
        }
    }

    /** Calls a phone that was found, at its other addresses too if the best one doesn't answer. */
    fun callWifi(phone: WifiPhone, onConnected: (LinkConnection) -> Unit, onFailed: (String) -> Unit): Closeable {
        val current = java.util.concurrent.atomic.AtomicReference<Closeable?>()
        val given = AtomicBoolean(false)
        fun attempt(addresses: List<String>) {
            if (given.get()) return
            val more = addresses.drop(1)
            current.set(callWifi(addresses.first(), phone.port, phone.name, if (more.isEmpty()) 6000 else 3000, onConnected) {
                if (more.isEmpty()) onFailed(it) else attempt(more)
            })
            if (given.get()) current.get()?.close()
        }
        attempt(listOf(phone.address) + phone.otherAddresses)
        return Closeable { given.set(true); current.get()?.close() }
    }

    @SuppressLint("MissingPermission")
    fun callBluetooth(device: BluetoothDevice, onConnected: (LinkConnection) -> Unit, onFailed: (String) -> Unit): Closeable {
        val name = device.name ?: "the other phone"
        val current = java.util.concurrent.atomic.AtomicReference<Closeable?>()
        val given = AtomicBoolean(false)
        return call({ given.set(true); current.get()?.close() }, onFailed, "$name didn't answer. On that phone, choose \"Wait for the other phone\" first, then join here.") {
            // The first try often fails while the other phone wakes its radio up
            for (attempt in 1..3) {
                val socket = device.createRfcommSocketToServiceRecord(BLUETOOTH_ID)
                current.set(socket)
                if (given.get()) return@call
                try {
                    socket.connect()
                    onConnected(LinkConnection(name, false, socket, socket.inputStream, socket.outputStream))
                    return@call
                } catch (e: IOException) {
                    Log.i(TAG, "Bluetooth try $attempt: ${e.message}")
                    runCatching { socket.close() }
                    if (attempt == 3 || given.get()) throw e
                    Thread.sleep(700)
                }
            }
        }
    }

    /** Sends at once, and asks the Wi-Fi to put these packets first, as it does for video calls. */
    private fun hurry(socket: Socket) {
        socket.tcpNoDelay = true
        runCatching { socket.trafficClass = 0xA0 }
    }

    /** How crowded this phone's Wi-Fi band is likely to be: true for 2.4 GHz. */
    @Suppress("DEPRECATION")
    fun onSlowBand(): Boolean {
        val wifi = context.applicationContext.getSystemService(Context.WIFI_SERVICE) as? WifiManager
        return runCatching { wifi?.connectionInfo?.frequency }.getOrNull() in 2400..2500
    }

    private fun call(cancel: Closeable, onFailed: (String) -> Unit, sentence: String, work: () -> Unit): Closeable {
        val given = AtomicBoolean(false)
        background("call") {
            try {
                work()
            } catch (e: Exception) {
                Log.i(TAG, "call: ${e.message}")
                if (!given.get()) onFailed(sentence)
            }
        }
        return Closeable {
            given.set(true)
            runCatching { cancel.close() }
        }
    }

    private fun background(name: String, work: () -> Unit) =
        Thread({ runCatching(work) }, "link-$name").apply { isDaemon = true }.start()

    private fun clean(text: String) = text.replace('|', ' ').take(60)

    companion object {
        fun sameNetwork(a: InetAddress, b: InetAddress, prefix: Int): Boolean {
            val x = a.address
            val y = b.address
            return x.size == y.size && (0 until prefix.coerceAtMost(x.size * 8)).all { bit -> (x[bit / 8].toInt() xor y[bit / 8].toInt()) shr (7 - bit % 8) and 1 == 0 }
        }

        private const val TAG = "Emberdeck-Link"
        private const val BEACON = "EMBERDECK2"
        private const val BEACON_PORT = 45120
        const val WIFI_PORT = 45121
        private val BLUETOOTH_ID: UUID = UUID.fromString("d4e5f6a0-7b8c-4d9e-a1b2-c3d4e5f60709")
    }
}
