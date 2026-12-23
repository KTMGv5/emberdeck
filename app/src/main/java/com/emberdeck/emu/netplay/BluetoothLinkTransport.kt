package com.emberdeck.emu.netplay

import android.annotation.SuppressLint
import android.bluetooth.BluetoothAdapter
import android.bluetooth.BluetoothDevice
import android.bluetooth.BluetoothManager
import android.bluetooth.BluetoothServerSocket
import android.bluetooth.BluetoothSocket
import android.content.Context
import android.content.pm.PackageManager
import android.os.Build
import android.util.Log
import androidx.core.content.ContextCompat
import java.io.BufferedInputStream
import java.io.BufferedOutputStream
import java.util.UUID
import java.util.concurrent.atomic.AtomicBoolean

/**
 * Bluetooth Classic RFCOMM local trading transport for NDS / GBA cores.
 * Tunnels libretro netpacket frames directly between two paired Android devices
 * with no Wi-Fi router required.
 */
class BluetoothLinkTransport(
    private val context: Context,
    private val onConnected: (localClientId: Int, peerClientId: Int, peerLabel: String) -> Unit,
    private val onPacketReceived: (frame: NetpacketFrame) -> Unit,
    private val onDisconnected: (reason: String) -> Unit
) {
    private val running = AtomicBoolean(false)
    private var serverSocket: BluetoothServerSocket? = null
    private var socket: BluetoothSocket? = null
    private var output: BufferedOutputStream? = null
    private var workerThread: Thread? = null
    private val writeLock = Any()

    private val adapter: BluetoothAdapter?
        get() = (context.getSystemService(Context.BLUETOOTH_SERVICE) as? BluetoothManager)?.adapter

    fun hasPermissions(): Boolean {
        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            ContextCompat.checkSelfPermission(context, android.Manifest.permission.BLUETOOTH_CONNECT) ==
                PackageManager.PERMISSION_GRANTED
        } else {
            ContextCompat.checkSelfPermission(context, android.Manifest.permission.BLUETOOTH) ==
                PackageManager.PERMISSION_GRANTED
        }
    }

    fun isBluetoothEnabled(): Boolean = adapter?.isEnabled == true

    @SuppressLint("MissingPermission")
    fun getPairedDevices(): List<BluetoothDevice> {
        if (!hasPermissions() || !isBluetoothEnabled()) return emptyList()
        return adapter?.bondedDevices?.toList() ?: emptyList()
    }

    @SuppressLint("MissingPermission")
    fun startHosting(onWaiting: () -> Unit) {
        stop()
        val bt = adapter ?: run {
            onDisconnected("Bluetooth not available on this device")
            return
        }
        if (!hasPermissions()) {
            onDisconnected("Bluetooth permission not granted")
            return
        }
        running.set(true)
        workerThread = Thread {
            try {
                val ss = bt.listenUsingRfcommWithServiceRecord(SERVICE_NAME, SERVICE_UUID)
                serverSocket = ss
                onWaiting()
                val client = ss.accept()
                ss.close()
                serverSocket = null
                socket = client
                output = BufferedOutputStream(client.outputStream)
                val name = client.remoteDevice?.name ?: client.remoteDevice?.address ?: "BT Peer"
                onConnected(HOST_CLIENT_ID, GUEST_CLIENT_ID, name)
                readLoop(BufferedInputStream(client.inputStream))
            } catch (e: Exception) {
                if (running.get()) {
                    Log.w(TAG, "BT host error: ${e.message}")
                    onDisconnected(e.message ?: "Bluetooth host closed")
                }
            } finally {
                stop()
            }
        }.apply { isDaemon = true; start() }
    }

    @SuppressLint("MissingPermission")
    fun connectToDevice(device: BluetoothDevice) {
        stop()
        if (!hasPermissions()) {
            onDisconnected("Bluetooth permission not granted")
            return
        }
        running.set(true)
        workerThread = Thread {
            try {
                val s = device.createRfcommSocketToServiceRecord(SERVICE_UUID)
                socket = s
                s.connect()
                output = BufferedOutputStream(s.outputStream)
                val name = device.name ?: device.address
                onConnected(GUEST_CLIENT_ID, HOST_CLIENT_ID, name)
                readLoop(BufferedInputStream(s.inputStream))
            } catch (e: Exception) {
                if (running.get()) {
                    Log.w(TAG, "BT client error: ${e.message}")
                    onDisconnected(e.message ?: "Bluetooth connection failed")
                }
            } finally {
                stop()
            }
        }.apply { isDaemon = true; start() }
    }

    fun send(frame: NetpacketFrame) {
        val out = output ?: return
        synchronized(writeLock) {
            try {
                NetpacketCodec.encode(frame, out)
            } catch (e: Exception) {
                if (running.get()) {
                    onDisconnected("BT send failed: ${e.message}")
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
        try { socket?.close() } catch (_: Exception) {}
        try { serverSocket?.close() } catch (_: Exception) {}
        socket = null
        serverSocket = null
        output = null
        if (wasRunning) {
            Log.i(TAG, "Bluetooth link stopped")
        }
    }

    companion object {
        private const val TAG = "BluetoothLinkTransport"
        private const val SERVICE_NAME = "EmberdeckLocalTrade"
        val SERVICE_UUID: UUID = UUID.fromString("d4e5f6a0-7b8c-4d9e-a1b2-c3d4e5f60708")
        const val HOST_CLIENT_ID = 0
        const val GUEST_CLIENT_ID = 1
    }
}
