package com.emberdeck.emu.model

import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL
import java.text.Normalizer

/** A 3DS room that anybody can find. Everything but [room] is only text that strangers wrote. */
class PublicRoom(val room: WirelessRoom, val name: String, val game: String, val players: Int, val places: Int, val locked: Boolean, private val played: List<String>) {
    val full get() = places in 1..players

    /** What is played there, if the room is meant for something else. */
    val playing get() = played.filter { it.isNotEmpty() && !it.equals(game, true) }.take(2).let { if (it.isEmpty()) "" else "now " + it.joinToString(" and ") }

    /** Rooms rarely name a game exactly, so one longer word of its title has to do. */
    fun fits(title: String): Boolean {
        val here = words(listOf(name, game).plus(played).joinToString(" "))
        return words(title).any { it.length >= 4 && it !in COMMON && it in here }
    }

    private companion object {
        val COMMON = setOf("nintendo", "with", "from", "edition", "europe", "world", "japan", "korea", "decrypted", "game", "room", "online", "multiplayer", "super", "ultimate")

        fun words(text: String) = Normalizer.normalize(text, Normalizer.Form.NFD).replace(Regex("\\p{M}"), "")
            .lowercase().split(Regex("[^\\p{L}\\p{N}]+")).toSet()
    }
}

/**
 * The list of public rooms. Azahar's makers don't run one. This is the server of a fan, which took over after Citra's
 * had closed. It has no encrypted address, so res/xml/network_security.xml makes an exception for it.
 */
object PublicRooms {
    private const val ADDRESS = "http://88.198.47.46:5000/lobby"
    private const val MOST_BYTES = 2_000_000
    /** Network::network_version in the core. Rooms of another one turn us away. */
    private const val VERSION = 4

    /** Not on the main thread. */
    fun load(): List<PublicRoom> {
        val connection = (URL(ADDRESS).openConnection() as HttpURLConnection).apply {
            connectTimeout = 10_000
            readTimeout = 10_000
            instanceFollowRedirects = false
            setRequestProperty("User-Agent", "Emberdeck")
            setRequestProperty("Accept", "application/json")
        }
        try {
            check(connection.responseCode == HttpURLConnection.HTTP_OK) { "it answered ${connection.responseCode}" }
            val bytes = connection.inputStream.use { input ->
                val out = java.io.ByteArrayOutputStream()
                val part = ByteArray(16 * 1024)
                while (true) {
                    val size = input.read(part)
                    if (size < 0) break
                    out.write(part, 0, size)
                    check(out.size() <= MOST_BYTES) { "the list is too long" }
                }
                out.toByteArray()
            }
            return read(bytes.decodeToString())
        } finally {
            connection.disconnect()
        }
    }

    /** One room that can't be read doesn't spoil the others. The fullest come first. */
    fun read(json: String): List<PublicRoom> {
        val rooms = JSONObject(json).getJSONArray("rooms")
        return (0 until rooms.length()).mapNotNull { rooms.optJSONObject(it)?.let(::room) }
            .sortedWith(compareBy({ -it.players }, { it.name.lowercase() }))
    }

    private fun room(json: JSONObject): PublicRoom? {
        if (json.optInt("netVersion", VERSION) != VERSION) return null
        val room = WirelessRoom.of("${json.optString("address")}:${json.optInt("port")}") ?: return null
        val players = json.optJSONArray("players")
        val played = (0 until (players?.length() ?: 0)).mapNotNull { players?.optJSONObject(it)?.optString("gameName")?.let(::clean) }
        return PublicRoom(room, clean(json.optString("name")).ifEmpty { room.toString() }, clean(json.optString("preferredGameName")),
            players?.length() ?: 0, json.optInt("maxPlayers"), json.optBoolean("hasPassword"), played.distinct())
    }

    private fun clean(text: String) = text.replace(Regex("[\\p{Cc}\\p{Cf}\\s]+"), " ").trim().let { if (it.length > 80) it.take(79) + "…" else it }
}
