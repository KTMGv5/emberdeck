package com.emberdeck.emu.model

/** Servers by fans that stand in for Nintendo's, which closed in 2014. DS games find them through their [dns]. */
enum class DsServer(val label: String, val dns: String, val detail: String) {
    WIILINK("WiiLink WFC", "5.161.56.11", "Works with any DS game"),
    WIIMMFI("Wiimmfi", "95.217.77.181", "Some games need a patch first"),
    KAERU("Kaeru WFC", "178.62.43.212", "Many games without a patch"),
    ALTWFC("AltWFC", "172.104.88.237", "An older one");

    companion object {
        const val OPTION = "melonds_firmware_wfc_dns"

        fun of(dns: String) = entries.firstOrNull { it.dns == dns }

        /** The address the way the core reads it, or null if [text] isn't one. */
        fun address(text: String): String? {
            val parts = text.trim().split('.').map { part -> part.takeIf { it.length in 1..3 && it.all { c -> c in '0'..'9' } }?.toInt()?.takeIf { it <= 255 } ?: return null }
            return if (parts.size == 4 && parts[0] != 0) parts.joinToString(".") else null
        }
    }
}
