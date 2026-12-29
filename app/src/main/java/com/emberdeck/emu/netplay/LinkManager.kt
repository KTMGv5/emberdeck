package com.emberdeck.emu.netplay

import android.bluetooth.BluetoothDevice
import android.content.Context
import android.net.wifi.WifiManager
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.util.Log
import com.emberdeck.emu.core.NativeEmulator
import com.emberdeck.emu.model.ConsoleSystem
import java.io.Closeable
import java.io.FileInputStream
import java.util.zip.CRC32

/** The game on this phone, as the other phone needs to know it. */
data class LinkGame(val system: String, val core: String, val title: String, val size: Long, val sum: Long)

/**
 * Links this phone's game with another phone's: finds it, checks that the two games fit, and then
 * passes the cores' packets on. Use from the main thread; [onChanged] comes there too.
 */
class LinkManager(
    context: Context,
    /** Runs something on the game's thread. */
    private val inGame: (() -> Unit) -> Unit,
    /** Finds the other phone's game in this phone's library, as a path. Off the main thread. */
    private val findGame: (LinkGame) -> String?,
    private val onChanged: (LinkManager) -> Unit
) {
    enum class State { IDLE, WAITING, CALLING, CHECKING, LINKED }

    val finder = LinkFinder(context)
    var state = State.IDLE
        private set
    /** Something the player should read, or "". */
    var message = ""
        private set
    var peerName = ""
        private set

    private val main = Handler(Looper.getMainLooper())
    private val wifi = context.applicationContext.getSystemService(Context.WIFI_SERVICE) as? WifiManager
    private var wifiLock: WifiManager.WifiLock? = null
    @Volatile private var attempt = 0 // whatever belongs to an earlier one is ignored
    private var pending: Closeable? = null
    private var line: LinkConnection? = null
    private var host = false
    private var ownGame: LinkGame? = null
    private var ownReady = false
    private var peerReady = false
    @Volatile private var bluetoothStuck = false
    @Volatile private var lastHeard = 0L
    /** An Emberdeck from before there were heartbeats is only gone when the line is. */
    @Volatile private var peerBeats = false
    @Volatile private var peerAway = false
    private var lastBeat = 0L
    private var silent = false
    private var away = false

    val isActive get() = state != State.IDLE

    fun wait(game: () -> LinkGame, label: String) = begin(State.WAITING, true, game, "Waiting for the other phone…") { mine ->
        finder.wait(label, { connected(mine, it) }, onBluetoothStuck = {
            if (mine == attempt) bluetoothStuck = true
            main.post {
                if (mine != attempt || state != State.WAITING) return@post
                show("Waiting over Wi-Fi only.\nFor Bluetooth, turn it off and on again on this phone.")
            }
        }) { fail(mine, if (bluetoothStuck) "Bluetooth is stuck. Turn it off and on again on this phone, then try once more." else "Turn on Wi-Fi or Bluetooth first.") }
    }

    fun join(phone: WifiPhone, game: () -> LinkGame) = begin(State.CALLING, false, game, "Calling ${phone.name}…") { mine ->
        finder.callWifi(phone.address, phone.port, phone.name, { connected(mine, it) }) { fail(mine, it) }
    }

    fun join(device: BluetoothDevice, name: String, game: () -> LinkGame) = begin(State.CALLING, false, game, "Calling $name…") { mine ->
        finder.callBluetooth(device, { connected(mine, it) }) { fail(mine, it) }
    }

    private fun begin(next: State, asHost: Boolean, game: () -> LinkGame, text: String, open: (Int) -> Closeable) {
        hangUp()
        val mine = ++attempt
        host = asHost
        ownGame = null
        bluetoothStuck = false
        set(next, text)
        // The checksum takes a moment for big games, and nobody answers sooner than that anyway
        Thread {
            val own = runCatching(game).getOrNull()
            main.post {
                if (mine != attempt) return@post
                if (own == null) return@post fail(mine, "This game's file can't be read right now.")
                ownGame = own
                pending = open(mine)
            }
        }.start()
    }

    private fun connected(mine: Int, connection: LinkConnection) {
        main.post {
            if (mine != attempt || line != null) return@post connection.close()
            pending = null
            line = connection
            peerName = connection.peerName
            ownReady = false
            peerReady = false
            peerBeats = false
            peerAway = false
            silent = false
            set(State.CHECKING, "Connecting with $peerName…")
            connection.start({ received(mine, connection, it) }) { fail(mine, "The link to $peerName has ended.") }
            val own = ownGame ?: return@post
            say(connection, "hello", VERSION, own.system, own.core, own.size, own.sum, Build.MODEL, own.title)
            // An older Emberdeck doesn't know this greeting and says nothing
            main.postDelayed({
                if (mine == attempt && state == State.CHECKING && !peerReady) fail(mine, "$peerName doesn't answer. Both phones need the newest Emberdeck.")
            }, 15_000)
        }
    }

    private fun say(to: LinkConnection, vararg words: Any) =
        to.send(NetpacketFrame(NetpacketFrame.APP, words.joinToString("\n") { it.toString().replace('\n', ' ') }.toByteArray()))

    private fun received(mine: Int, from: LinkConnection, frame: NetpacketFrame) {
        lastHeard = SystemClock.elapsedRealtime()
        if (frame.kind == NetpacketFrame.CORE) {
            NativeEmulator.nativeOnNetpacketReceived(if (host) 1 else 0, frame.payload)
            return
        }
        val words = frame.payload.decodeToString().split('\n')
        when (words[0]) {
            "hello" -> {
                if (words.size < 8) return
                if (words[1] != VERSION.toString()) return fail(mine, "The two phones have different versions of Emberdeck. Update both.")
                val theirs = LinkGame(words[2], words[3], words[7], words[4].toLongOrNull() ?: 0, words[5].toLongOrNull() ?: 0)
                main.post { if (mine == attempt) peerName = words[6] }
                check(mine, from, theirs)
            }
            "ready" -> main.post {
                if (mine != attempt) return@post
                peerReady = true
                startIfReady()
            }
            "beat" -> {
                peerAway = words.getOrNull(1) == "away"
                peerBeats = true
            }
            "no" -> fail(mine, words.getOrElse(1) { "The other phone can't link." })
        }
    }

    /** Off the main thread. */
    private fun check(mine: Int, from: LinkConnection, theirs: LinkGame) {
        val own = ownGame ?: return
        fun refuse(here: String, there: String) {
            say(from, "no", there)
            fail(mine, here)
        }
        if (theirs.system != own.system) {
            return refuse("The other phone is playing ${theirs.title}, a game for another console.", "The other phone is playing ${own.title}, a game for another console.")
        }
        if (theirs.core != own.core) {
            val text = "The two phones use different cores (${own.core} and ${theirs.core}). Pick the same one under \"Core for this game\"."
            return refuse(text, text)
        }
        var partner = ""
        if (own.core in RUNS_BOTH && (theirs.sum != own.sum || theirs.size != own.size)) {
            partner = findGame(theirs) ?: return refuse(
                "The other phone is playing ${theirs.title}. To link two different games, both phones need both of them. Add it to this phone, then try again.",
                "The other phone doesn't have ${own.title}. To link two different games, both phones need both of them."
            )
        }
        inGame {
            val ok = NativeEmulator.nativeSetLinkPartnerGame(partner)
            main.post {
                if (mine != attempt) return@post
                if (!ok) return@post refuse("${theirs.title} can't be read right now.", "The other phone couldn't open ${theirs.title}.")
                ownReady = true
                say(from, "ready")
                startIfReady()
            }
        }
    }

    private fun startIfReady() {
        val to = line ?: return
        if (!ownReady || !peerReady || state == State.LINKED) return
        NativeEmulator.packetSendListener = { _, _, data -> to.send(NetpacketFrame(NetpacketFrame.CORE, data)) }
        if (to.overWifi) keepWifiAwake()
        val id = if (host) 0 else 1
        inGame {
            NativeEmulator.nativeStartNetpacket(id)
            NativeEmulator.nativeOnPeerConnected(1 - id)
        }
        Log.i(TAG, "linked over ${if (to.overWifi) "Wi-Fi" else "Bluetooth"} as ${if (host) "host" else "guest"}")
        set(State.LINKED, linkedText())
        lastHeard = SystemClock.elapsedRealtime()
        lastBeat = lastHeard
        beat(attempt)
    }

    /** Every second. A phone that is switched off or out of reach doesn't hang up, so silence has to tell. */
    private fun beat(mine: Int) {
        val to = line ?: return
        if (mine != attempt || state != State.LINKED) return
        val now = SystemClock.elapsedRealtime()
        // This phone slept, and what the other one sent is still on its way in
        if (now - lastBeat > 3 * BEAT_MS) lastHeard = now
        lastBeat = now
        say(to, "beat", if (away) "away" else "here")
        val quiet = if (peerBeats) now - lastHeard else 0
        if (quiet > GONE_MS) return fail(mine, "The link to $peerName has ended.")
        val was = silent
        silent = quiet > WAITING_MS || peerAway
        if (peerAway) show("$peerName has left the game for a moment…")
        else if (silent) show("Waiting for $peerName…")
        else if (was) show(linkedText())
        main.postDelayed({ beat(mine) }, BEAT_MS)
    }

    /** Whether this phone's player is in another app, where the game stands still. */
    fun setAway(now: Boolean) {
        away = now
        if (state == State.LINKED) line?.let { say(it, "beat", if (now) "away" else "here") }
    }

    /** DS and 3DS games wait for the other console many times a second, each time as long as the radio takes. */
    private fun linkedText() = "Linked with $peerName" +
        if (line?.overWifi == false && ownGame?.system in WIRELESS) ".\n${ConsoleSystem.fromId(ownGame?.system)?.shortName} games are too slow over Bluetooth. Use Wi-Fi or one phone's hotspot." else ""

    /** Power saving would hold packets back for up to a tenth of a second. */
    private fun keepWifiAwake() {
        @Suppress("DEPRECATION")
        val mode = if (Build.VERSION.SDK_INT >= 29) WifiManager.WIFI_MODE_FULL_LOW_LATENCY else WifiManager.WIFI_MODE_FULL_HIGH_PERF
        wifiLock = wifi?.createWifiLock(mode, "emberdeck-link")?.apply { setReferenceCounted(false); runCatching { acquire() } }
    }

    private fun fail(mine: Int, text: String) {
        main.post {
            if (mine != attempt) return@post
            hangUp()
            set(State.IDLE, text)
        }
    }

    /** What the core says about a link that is running, as a text to show, or null for "all is well". */
    fun report(status: Int) {
        if (state != State.LINKED || silent) return
        when (status) {
            1 -> show("Getting both games ready…")
            3 -> show("Waiting for $peerName…")
            4, 5, 6 -> fail(attempt, "The two games couldn't be linked. Start both again, then link before you go into the game's multiplayer menu.")
            else -> show(linkedText())
        }
    }

    private fun show(text: String) {
        if (text != message) set(state, text)
    }

    fun stop() {
        if (!isActive) return
        hangUp()
        set(State.IDLE, "")
    }

    private fun hangUp() {
        ++attempt
        runCatching { pending?.close() }
        pending = null
        val old = line
        line = null
        if (old != null) {
            NativeEmulator.packetSendListener = null
            // The DS core may be waiting for the other phone right now, and this ends that at once
            if (ownGame?.system == ConsoleSystem.NDS.id) NativeEmulator.nativeOnPeerDisconnected(if (host) 1 else 0)
            inGame { NativeEmulator.nativeStopNetpacket() }
            old.closeAfterSending()
        }
        runCatching { wifiLock?.release() }
        wifiLock = null
    }

    private fun set(next: State, text: String) {
        state = next
        message = text
        onChanged(this)
    }

    companion object {
        private const val TAG = "Emberdeck-Link"
        private const val VERSION = 2
        private const val BEAT_MS = 1000L
        private const val WAITING_MS = 3000L
        private const val GONE_MS = 15_000L
        /** These cores run both phones' consoles (cores/link), so they need both games. */
        val RUNS_BOTH = setOf("mgba", "sameboy")
        private val WIRELESS = setOf(ConsoleSystem.NDS.id, ConsoleSystem.N3DS.id)

        fun sumOf(file: FileInputStream): Long = file.use {
            val crc = CRC32()
            val buffer = ByteArray(256 * 1024)
            while (true) {
                val n = it.read(buffer)
                if (n < 0) break
                crc.update(buffer, 0, n)
            }
            crc.value
        }
    }
}
