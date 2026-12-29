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
import java.util.concurrent.ConcurrentHashMap
import java.util.zip.CRC32

/** The game on this phone, as the other phone needs to know it. */
data class LinkGame(val system: String, val core: String, val title: String, val size: Long, val sum: Long)

/**
 * Links this phone's game with other phones': finds them, checks that the games fit, and then passes the
 * cores' packets on. The phone that waits is number 0. The others are only connected to that one, which
 * hands on what they send each other. Use from the main thread; [onChanged] comes there too.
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

    /** Another phone that this one has a line to. */
    private class Phone(val id: Int, val line: LinkConnection) {
        @Volatile var name = line.peerName
        @Volatile var ownReady = false
        @Volatile var peerReady = false
        val linked get() = ownReady && peerReady
        var announced = false
        @Volatile var lastHeard = SystemClock.elapsedRealtime()
        @Volatile var away = false
        val delay = LinkDelay()
    }

    val finder = LinkFinder(context)
    var state = State.IDLE
        private set
    /** Something the player should read, or "". */
    var message = ""
        private set

    private val main = Handler(Looper.getMainLooper())
    private val wifi = context.applicationContext.getSystemService(Context.WIFI_SERVICE) as? WifiManager
    private var wifiLock: WifiManager.WifiLock? = null
    @Volatile private var attempt = 0 // whatever belongs to an earlier one is ignored
    private var pending: Closeable? = null
    /** By number. The waiting phone has all others in here, the others only number 0. */
    private val phones = ConcurrentHashMap<Int, Phone>()
    /** The phones this one has no line to, by number. */
    private val others = ConcurrentHashMap<Int, String>()
    private var host = false
    private var many = false
    private var nextId = 1
    private var ownId = 0
    private var ownGame: LinkGame? = null
    @Volatile private var bluetoothStuck = false
    private var lastBeat = 0L
    private var silent = false
    private var away = false

    val isActive get() = state != State.IDLE

    fun wait(game: () -> LinkGame, label: String, manyPhones: Boolean) = begin(State.WAITING, true, game, waitingText(manyPhones)) { mine ->
        many = manyPhones
        finder.wait(label, manyPhones, { connected(mine, it) }, onBluetoothStuck = {
            if (mine == attempt) bluetoothStuck = true
            main.post {
                if (mine != attempt || state != State.WAITING) return@post
                show("Waiting over Wi-Fi only.\nFor Bluetooth, turn it off and on again on this phone.")
            }
        }) { fail(mine, if (bluetoothStuck) "Bluetooth is stuck. Turn it off and on again on this phone, then try once more." else "Turn on Wi-Fi or Bluetooth first.") }
    }

    private fun waitingText(many: Boolean) = if (many) "Waiting for other phones…" else "Waiting for the other phone…"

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
        many = false
        nextId = 1
        ownId = 0
        ownGame = null
        silent = false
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
            if (mine != attempt || (!many && phones.isNotEmpty())) return@post connection.close()
            if (!many) pending = null
            // Never the same number twice: the DS core goes by who came first
            val phone = Phone(if (host) nextId++ else 0, connection)
            if (phones.size >= MAX_PHONES - 1 || phone.id > 254) {
                connection.start({}, {})
                say(phone, "no", "There are already $MAX_PHONES phones linked.")
                return@post connection.closeAfterSending()
            }
            phones[phone.id] = phone
            if (state != State.LINKED) set(State.CHECKING, "Connecting with ${phone.name}…")
            connection.start({ received(mine, phone, it) }) { lost(mine, phone, "The link to ${phone.name} has ended.") }
            val own = ownGame ?: return@post
            say(phone, "hello", VERSION, own.system, own.core, own.size, own.sum, Build.MODEL, own.title)
            // An older Emberdeck doesn't know this greeting and says nothing
            main.postDelayed({
                if (mine == attempt && phones[phone.id] === phone && !phone.peerReady) lost(mine, phone, "${phone.name} doesn't answer. All phones need the newest Emberdeck.")
            }, 15_000)
        }
    }

    private fun say(to: Phone, vararg words: Any) =
        to.line.send(NetpacketFrame(NetpacketFrame.APP, words.joinToString("\n") { it.toString().replace('\n', ' ') }.toByteArray()))

    /** What a core on this phone wants to tell another one, or all. */
    private fun sendFromCore(to: Int, data: ByteArray) {
        if (host) {
            val frame = NetpacketFrame.core(0, data)
            if (to == NativeEmulator.NETPACKET_BROADCAST) phones.values.forEach { if (it.linked) it.line.send(frame) }
            else phones[to]?.let { if (it.linked) it.line.send(frame) }
        } else phones[0]?.line?.send(NetpacketFrame.core(if (to == NativeEmulator.NETPACKET_BROADCAST) EVERYONE else to, data))
    }

    private fun received(mine: Int, from: Phone, frame: NetpacketFrame) {
        if (mine != attempt) return
        from.lastHeard = SystemClock.elapsedRealtime()
        if (frame.kind == NetpacketFrame.CORE) {
            if (frame.payload.size < 2) return
            val number = frame.payload[0].toInt() and 0xFF
            if (!host) return NativeEmulator.nativeOnNetpacketReceived(number, frame.coreData())
            // Handed on first, as that is the longer way
            if (number != 0) {
                val copy = NetpacketFrame(NetpacketFrame.CORE, frame.payload.copyOf().also { it[0] = from.id.toByte() })
                if (number == EVERYONE) phones.values.forEach { if (it !== from && it.linked) it.line.send(copy) }
                else phones[number]?.let { if (it !== from && it.linked) it.line.send(copy) }
            }
            if (number == 0 || number == EVERYONE) NativeEmulator.nativeOnNetpacketReceived(from.id, frame.coreData())
            return
        }
        val words = frame.payload.decodeToString().split('\n')
        when (words[0]) {
            "hello" -> {
                if (words.size < 8) return
                if (words[1] != VERSION.toString()) return lost(mine, from, "The phones have different versions of Emberdeck. Update them all.")
                val theirs = LinkGame(words[2], words[3], words[7], words[4].toLongOrNull() ?: 0, words[5].toLongOrNull() ?: 0)
                from.name = words[6]
                check(mine, from, theirs)
            }
            // With the number the waiting phone has given this one
            "ready" -> {
                if (!host) ownId = words.getOrNull(1)?.toIntOrNull() ?: 1
                from.peerReady = true
                main.post { if (mine == attempt) startIfReady(from) }
            }
            // An older Emberdeck passes over this one, and all stays on the TCP line
            "fast" -> if (!host) {
                val port = words.getOrNull(1)?.toIntOrNull()?.takeIf { it in 1..65535 } ?: return
                val token = words.getOrNull(2)?.toIntOrNull() ?: return
                val address = from.line.address ?: return
                runCatching { from.line.widen { detour -> FastLane.to(address, port, token, { received(mine, from, NetpacketFrame(NetpacketFrame.CORE, it)) }, detour) } }
            }
            "beat" -> {
                from.away = words.getOrNull(1) == "away"
                words.getOrNull(2)?.let { say(from, "echo", it) }
            }
            "echo" -> words.getOrNull(1)?.toLongOrNull()?.let { from.delay.add((System.nanoTime() / 1000 - it) / 1000f) }
            "joined" -> if (!host && words.size > 2) words[1].toIntOrNull()?.let { id ->
                others[id] = words[2]
                main.post { if (mine == attempt && state == State.LINKED) show(linkedText()) }
            }
            "left" -> if (!host) words.getOrNull(1)?.toIntOrNull()?.let { id ->
                others.remove(id)
                NativeEmulator.nativeOnPeerDisconnected(id)
                main.post { if (mine == attempt && state == State.LINKED) show(linkedText()) }
            }
            "no" -> lost(mine, from, words.getOrElse(1) { "The other phone can't link." })
        }
    }

    /** Off the main thread. */
    private fun check(mine: Int, from: Phone, theirs: LinkGame) {
        val own = ownGame ?: return
        fun refuse(here: String, there: String) {
            say(from, "no", there)
            lost(mine, from, here)
        }
        if (theirs.system != own.system) {
            return refuse("The other phone is playing ${theirs.title}, a game for another console.", "The other phone is playing ${own.title}, a game for another console.")
        }
        if (theirs.core != own.core) {
            val text = "The phones use different cores (${own.core} and ${theirs.core}). Pick the same one under \"Core for this game\"."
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
                from.ownReady = true
                say(from, "ready", from.id)
                startIfReady(from)
            }
        }
    }

    private fun startIfReady(with: Phone) {
        if (!with.linked || with.announced || phones[with.id] !== with) return
        with.announced = true
        with.lastHeard = SystemClock.elapsedRealtime()
        Log.i(TAG, "linked over ${if (with.line.overWifi) "Wi-Fi" else "Bluetooth"} as ${if (host) "host, with number ${with.id}" else "guest number $ownId"}")
        // DS games send little but often, and stand still until it comes
        if (host && with.line.overWifi && ownGame?.system == ConsoleSystem.NDS.id) openFastLane(attempt, with)
        if (host) for (other in phones.values) if (other !== with && other.linked) {
            say(other, "joined", with.id, with.name)
            say(with, "joined", other.id, other.name)
        }
        if (state == State.LINKED) {
            inGame { NativeEmulator.nativeOnPeerConnected(with.id) }
            return show(linkedText())
        }
        NativeEmulator.packetSendListener = { _, to, data -> sendFromCore(to, data) }
        if (with.line.overWifi) keepWifiAwake()
        val id = ownId
        inGame {
            NativeEmulator.nativeStartNetpacket(id)
            NativeEmulator.nativeOnPeerConnected(with.id)
        }
        set(State.LINKED, linkedText())
        lastBeat = SystemClock.elapsedRealtime()
        beat(attempt)
    }

    private fun openFastLane(mine: Int, to: Phone) {
        val token = java.security.SecureRandom().nextInt()
        // Behind a router its address may be another one than on the TCP line, so the token has to do
        val lane = runCatching { to.line.widen { detour -> FastLane(token, null, null, { received(mine, to, NetpacketFrame(NetpacketFrame.CORE, it)) }, detour) } }.getOrNull() ?: return
        say(to, "fast", lane.port, token)
    }

    /** Every second. A phone that is switched off or out of reach doesn't hang up, so silence has to tell. */
    private fun beat(mine: Int) {
        if (mine != attempt || state != State.LINKED) return
        val now = SystemClock.elapsedRealtime()
        val linked = phones.values.filter { it.linked }
        // This phone slept, and what the others sent is still on its way in
        if (now - lastBeat > 3 * BEAT_MS) linked.forEach { it.lastHeard = now }
        lastBeat = now
        linked.forEach { say(it, "beat", if (away) "away" else "here", System.nanoTime() / 1000) }
        linked.filter { now - it.lastHeard > GONE_MS }.forEach { lost(mine, it, "The link to ${it.name} has ended.") }
        val gone = linked.filter { it.away }
        val quiet = linked.filter { now - it.lastHeard > WAITING_MS }
        val was = silent
        silent = gone.isNotEmpty() || quiet.isNotEmpty()
        if (gone.isNotEmpty()) show("${names(gone)} left the game for a moment…")
        else if (silent) show("Waiting for ${names(quiet)}…")
        else if (was) show(linkedText())
        main.postDelayed({ beat(mine) }, BEAT_MS)
    }

    /** Whether this phone's player is in another app, where the game stands still. */
    fun setAway(now: Boolean) {
        away = now
        if (state == State.LINKED) phones.values.forEach { if (it.linked) say(it, "beat", if (now) "away" else "here") }
    }

    private fun names(of: List<Phone>) = join(of.map { it.name })

    /** DS and 3DS games wait for the other console many times a second, each time as long as the radio takes. */
    private fun linkedText() = "Linked with ${join(phones.values.filter { it.linked }.map { it.name } + others.values)}" +
        if (phones.values.any { !it.line.overWifi } && ownGame?.system in WIRELESS) ".\n${ConsoleSystem.fromId(ownGame?.system)?.shortName} games are too slow over Bluetooth. Use Wi-Fi or one phone's hotspot." else ""

    /** For the menu: how long packets take, and what could make them faster. */
    fun quality(): String {
        if (state != State.LINKED) return ""
        val lines = phones.values.filter { it.linked }.map { phone ->
            val usual = phone.delay.usual() ?: return@map "${phone.name}: measuring…"
            "${phone.name}: %.0f ms there and back, %.0f at worst".format(java.util.Locale.US, usual, phone.delay.worst())
        }.toMutableList()
        if (phones.values.any { it.line.overWifi } && finder.onSlowBand()) {
            lines += "This phone is on 2.4 GHz Wi-Fi. If the game stutters, switch it to your router's 5 GHz network."
        }
        if (!host && others.isNotEmpty()) lines += "${phones[0]?.name} passes everything on, so let that phone start the game's multiplayer."
        else if (host && phones.size > 1) lines += "This phone passes everything on, so let it start the game's multiplayer."
        return lines.joinToString("\n")
    }

    /** Power saving would hold packets back for up to a tenth of a second. */
    private fun keepWifiAwake() {
        @Suppress("DEPRECATION")
        val mode = if (Build.VERSION.SDK_INT >= 29) WifiManager.WIFI_MODE_FULL_LOW_LATENCY else WifiManager.WIFI_MODE_FULL_HIGH_PERF
        wifiLock = wifi?.createWifiLock(mode, "emberdeck-link")?.apply { setReferenceCounted(false); runCatching { acquire() } }
    }

    /** One phone has gone, or can't take part. The link goes on if there are others. */
    private fun lost(mine: Int, phone: Phone, text: String) {
        main.post {
            if (mine != attempt || phones[phone.id] !== phone) return@post
            val rest = phones.values.any { it !== phone && it.linked }
            if (!rest && !(many && state != State.LINKED)) return@post fail(mine, text)
            phones.remove(phone.id)
            phone.line.closeAfterSending()
            if (phone.announced) {
                NativeEmulator.nativeOnPeerDisconnected(phone.id)
                phones.values.forEach { if (it.linked) say(it, "left", phone.id) }
            }
            if (rest) show(text + "\n" + linkedText()) else set(State.WAITING, text + "\n" + waitingText(true))
        }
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
            3 -> show("Waiting for ${names(phones.values.toList())}…")
            4, 5, 6 -> fail(attempt, "The two games couldn't be linked. Start both again, then link before you go into the game's multiplayer menu.")
            else -> if (!many) show(linkedText())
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
        val old = phones.values.toList()
        phones.clear()
        others.clear()
        if (old.isNotEmpty()) {
            NativeEmulator.packetSendListener = null
            // The DS core may be waiting for another phone right now, and this ends that at once
            if (ownGame?.system == ConsoleSystem.NDS.id) old.forEach { NativeEmulator.nativeOnPeerDisconnected(it.id) }
            inGame { NativeEmulator.nativeStopNetpacket() }
            old.forEach { it.line.closeAfterSending() }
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
        private const val VERSION = 3
        private const val EVERYONE = 255
        /** As many as Mario Kart DS takes. */
        private const val MAX_PHONES = 8
        private const val BEAT_MS = 1000L
        private const val WAITING_MS = 3000L
        private const val GONE_MS = 15_000L
        /** These cores run both phones' consoles (cores/link), so they need both games. */
        val RUNS_BOTH = setOf("mgba", "sameboy")
        private val WIRELESS = setOf(ConsoleSystem.NDS.id, ConsoleSystem.N3DS.id)

        private fun join(names: List<String>) = if (names.size < 2) names.joinToString() else names.dropLast(1).joinToString() + " and " + names.last()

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
