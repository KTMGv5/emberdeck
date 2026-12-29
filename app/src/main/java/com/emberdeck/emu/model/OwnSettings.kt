package com.emberdeck.emu.model

/** What one game does differently from the others of its console, by the name of the setting. */
class OwnSettings(values: Map<String, String> = emptyMap()) {
    private val values = values.toMutableMap()

    val isEmpty get() = values.isEmpty()

    val keys: Set<String> get() = values.keys.toSet()

    operator fun get(key: String): String? = values[key]

    /** Null follows the other games again. */
    operator fun set(key: String, value: Any?) {
        if (value == null) values.remove(key) else values[key] = value.toString()
    }

    fun save(): String = values.entries.joinToString(";") { "${it.key}=${it.value}" }

    companion object {
        /** Null if the game has none of its own. */
        fun load(text: String?): OwnSettings? = text?.let {
            OwnSettings(it.split(';').filter { part -> '=' in part }.associate { part -> part.substringBefore('=') to part.substringAfter('=') })
        }
    }
}
