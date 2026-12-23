package com.emberdeck.emu.netplay

import android.bluetooth.BluetoothDevice
import android.content.Context
import com.emberdeck.emu.core.NativeEmulator

enum class LinkMode {
    NONE,
    WIFI_HOST,
    WIFI_CLIENT,
    BT_HOST,
    BT_CLIENT
}

/**
 * Coordinates Wi-Fi LAN (GBA/NDS/3DS) and Bluetooth RFCOMM (NDS/GBA trading)
 * transports with the C++ libretro netpacket bridge in NativeEmulator.
 */
class LinkTransportManager(
    context: Context,
    private val onStatusChanged: (mode: LinkMode, statusText: String) -> Unit
) {
    var activeMode: LinkMode = LinkMode.NONE
        private set

    private var localClientId: Int = 0
    private var activePeerId: Int = -1

    val wifiTransport = WifiLinkTransport(
        context = context,
        onConnected = { localId, peerId, peerLabel ->
            handlePeerConnected(localId, peerId, "Wi-Fi linked with $peerLabel")
        },
        onPacketReceived = { frame ->
            NativeEmulator.nativeOnNetpacketReceived(frame.clientId, frame.payload)
        },
        onDisconnected = { reason ->
            handleDisconnected("Wi-Fi link ended: $reason")
        }
    )

    val btTransport = BluetoothLinkTransport(
        context = context,
        onConnected = { localId, peerId, peerLabel ->
            handlePeerConnected(localId, peerId, "Bluetooth linked with $peerLabel")
        },
        onPacketReceived = { frame ->
            NativeEmulator.nativeOnNetpacketReceived(frame.clientId, frame.payload)
        },
        onDisconnected = { reason ->
            handleDisconnected("Bluetooth link ended: $reason")
        }
    )

    init {
        NativeEmulator.packetSendListener = { flags, clientId, data ->
            val frame = NetpacketFrame(clientId = localClientId, flags = flags, payload = data)
            when (activeMode) {
                LinkMode.WIFI_HOST, LinkMode.WIFI_CLIENT -> wifiTransport.send(frame)
                LinkMode.BT_HOST, LinkMode.BT_CLIENT -> btTransport.send(frame)
                LinkMode.NONE -> Unit
            }
        }
    }

    fun startWifiHost(hostName: String, systemId: String) {
        stop()
        activeMode = LinkMode.WIFI_HOST
        wifiTransport.startHosting(hostName, systemId) { ip, port ->
            onStatusChanged(activeMode, "Hosting Wi-Fi Link at $ip:$port — waiting for peer...")
        }
    }

    fun joinWifiHost(ip: String, port: Int = WifiLinkTransport.TCP_PORT) {
        stop()
        activeMode = LinkMode.WIFI_CLIENT
        onStatusChanged(activeMode, "Connecting to $ip:$port...")
        wifiTransport.connectToHost(ip, port)
    }

    fun startBluetoothHost() {
        stop()
        activeMode = LinkMode.BT_HOST
        btTransport.startHosting {
            onStatusChanged(activeMode, "Hosting Bluetooth Trade — waiting for paired device...")
        }
    }

    fun joinBluetoothDevice(device: BluetoothDevice) {
        stop()
        activeMode = LinkMode.BT_CLIENT
        onStatusChanged(activeMode, "Connecting over Bluetooth RFCOMM...")
        btTransport.connectToDevice(device)
    }

    private fun handlePeerConnected(localId: Int, peerId: Int, msg: String) {
        localClientId = localId
        activePeerId = peerId
        NativeEmulator.nativeStartNetpacket(localId)
        NativeEmulator.nativeOnPeerConnected(peerId)
        onStatusChanged(activeMode, msg)
    }

    private fun handleDisconnected(reason: String) {
        if (activePeerId >= 0) {
            NativeEmulator.nativeOnPeerDisconnected(activePeerId)
            activePeerId = -1
        }
        NativeEmulator.nativeStopNetpacket()
        activeMode = LinkMode.NONE
        onStatusChanged(LinkMode.NONE, reason)
    }

    fun stop() {
        wifiTransport.stop()
        btTransport.stop()
        if (activePeerId >= 0) {
            NativeEmulator.nativeOnPeerDisconnected(activePeerId)
            activePeerId = -1
        }
        if (activeMode != LinkMode.NONE) {
            NativeEmulator.nativeStopNetpacket()
            activeMode = LinkMode.NONE
            onStatusChanged(LinkMode.NONE, "Disconnected")
        }
    }

    fun release() {
        stop()
        NativeEmulator.packetSendListener = null
    }
}
