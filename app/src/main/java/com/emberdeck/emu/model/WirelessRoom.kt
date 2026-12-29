package com.emberdeck.emu.model

/** A server that carries the local wireless of 3DS games, the same kind the desktop version of Azahar opens and joins. */
data class WirelessRoom(val host: String, val port: Int) {
    override fun toString() = if (port == PORT) host else "$host:$port"

    companion object {
        const val PORT = 24872
        private val HOST = Regex("[A-Za-z0-9](?:[A-Za-z0-9.-]{0,251}[A-Za-z0-9])?")
        private val NAME = Regex("[ a-zA-Z0-9._-]{4,20}")

        /** Reads "address" or "address:port", or gives null if [text] is neither. */
        fun of(text: String): WirelessRoom? {
            val parts = text.trim().split(':')
            if (parts.size > 2 || !HOST.matches(parts[0])) return null
            val port = if (parts.size == 1) PORT else parts[1].toIntOrNull()?.takeIf { it in 1..65535 } ?: return null
            return WirelessRoom(parts[0], port)
        }

        /** What the servers accept. */
        fun isName(name: String) = NAME.matches(name)

        /** Why there is no room, from the core's emberdeck_room_status. */
        fun problem(status: Int) = when (status - 10) {
            0 -> "The connection to the room is gone."
            1 -> "The room's host has removed you."
            3 -> "Somebody in the room already has this name."
            4, 5 -> "Somebody in the room has the same console as you."
            6 -> "The room runs a different version."
            7 -> "That isn't the room's password."
            8 -> "No room answers at this address."
            9 -> "The room is full."
            10 -> "The room's host doesn't let you in."
            else -> "The room couldn't be joined."
        }
    }
}
