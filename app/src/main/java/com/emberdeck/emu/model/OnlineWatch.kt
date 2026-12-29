package com.emberdeck.emu.model

/**
 * Tells the player when a DS game goes online. The core stands in for a Wi-Fi router, and says how far the game has
 * got with it: 0 is not connected, 1 is on its way and 2 is connected.
 */
class OnlineWatch {
    var isOnline = false
        private set
    private var since = 0L

    /** What to tell the player now, or null. [server] is what the DS's online server is called. */
    fun update(status: Int, now: Long, server: String): String? {
        if (status == 2 && !isOnline) {
            isOnline = true
            since = now
            return "Connecting to $server…"
        }
        // 1 is also what a game goes through while it changes its connection
        if (status != 0 || !isOnline) return null
        isOnline = false
        return if (now - since < SHORT_MS) "Disconnected from $server. If the game shows an error, try another one under Online server in the menu."
        else "Disconnected from $server"
    }

    companion object {
        private const val SHORT_MS = 30_000L
    }
}
