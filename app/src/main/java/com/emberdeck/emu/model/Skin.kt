package com.emberdeck.emu.model

/** The colors of a console's body and controls. */
class Palette(val shell: Int, val dpad: Int, val pill: Int, val pillText: Int, val caption: Int, val stick: Int = dpad)

/** How buttons are made. */
enum class Finish { PLASTIC, JELLY, RIMMED, GLOW }

/** What the touch controls look like. [accent] is the rim of [Finish.RIMMED] buttons. */
enum class Skin(val id: String, val label: String, val finish: Finish, val accent: Int = 0) {
    CONSOLE("console", "Original", Finish.PLASTIC),
    CLEAR("clear", "See-through", Finish.JELLY),
    GOLD("gold", "Gold", Finish.RIMMED, rgb(0xFFE08A)),
    CARBON("carbon", "Carbon", Finish.RIMMED, rgb(0xFF8A2B)),
    NEON("neon", "Neon", Finish.GLOW),
    GALAXY("galaxy", "Galaxy", Finish.JELLY),
    WALNUT("walnut", "Walnut", Finish.RIMMED, rgb(0xE0B565)),
    CUSTOM("custom", "My colors", Finish.PLASTIC);

    /** [mine]: the body and button colors chosen for [CUSTOM]. */
    fun palette(console: Palette, mine: Pair<Int, Int>): Palette = when (this) {
        CONSOLE -> console
        CLEAR -> Palette(console.shell, console.dpad, console.pill, console.pillText, rgb(0xFFFFFF), console.stick)
        GOLD -> Palette(rgb(0xD09A30), rgb(0x1D1814), rgb(0x1D1814), rgb(0xFFDF8A), rgb(0x3F2A06))
        CARBON -> Palette(rgb(0x1D1E22), rgb(0x2A2C31), rgb(0x2A2C31), rgb(0xFFA65C), rgb(0xC3C6CE))
        NEON -> Palette(rgb(0x160A2B), rgb(0x35E6FF), rgb(0xB46BFF), rgb(0xE9D6FF), rgb(0xD6C2FF))
        GALAXY -> Palette(rgb(0x1B1445), rgb(0x9A86FF), rgb(0x9A86FF), rgb(0x1D1440), rgb(0xDCD4FF))
        WALNUT -> Palette(rgb(0x7A4726), rgb(0x2B1A11), rgb(0xD0A24F), rgb(0x3A230F), rgb(0xF7E3C2))
        CUSTOM -> mine.let { (shell, keys) -> Palette(shell, keys, keys, inkOn(keys), inkOn(shell)) }
    }

    /** The color of the face button number [index], which is [color] on the real console. */
    fun face(color: Int, index: Int, mine: Pair<Int, Int>): Int = when (this) {
        CONSOLE, CLEAR -> color
        GOLD -> rgb(0x1D1814)
        CARBON -> rgb(0x2A2C31)
        NEON -> NEON_KEYS[index % NEON_KEYS.size]
        GALAXY -> GALAXY_KEYS[index % GALAXY_KEYS.size]
        WALNUT -> rgb(0xF2E5CB)
        CUSTOM -> mine.second
    }

    fun ink(text: Int, face: Int): Int = when (this) {
        CONSOLE, CLEAR -> text
        GOLD -> rgb(0xFFDF8A)
        CARBON -> rgb(0xFFA65C)
        NEON -> face
        WALNUT -> rgb(0x4A2A14)
        GALAXY, CUSTOM -> inkOn(face)
    }

    companion object {
        private val NEON_KEYS = listOf(rgb(0xFF3D9A), rgb(0x35E6FF), rgb(0xFFE14A), rgb(0x5CFF8F))
        private val GALAXY_KEYS = listOf(rgb(0xC94FB4), rgb(0x2AA5B8), rgb(0x7C5CFF), rgb(0x4478F0))

        /** Offered for [CUSTOM], for the body as well as the buttons. */
        val COLORS = listOf(
            0xF4EFE6, 0xB9BCC4, 0x5B606B, 0x1F2024, 0xD8343C, 0xF0722E, 0xF6C02F, 0x58B947,
            0x1F9E8F, 0x3AA7E0, 0x2F55C8, 0x6A4DAE, 0xB04CC8, 0xF08CB4, 0x8A5A3A
        ).map(::rgb)
        val MINE = COLORS[8] to COLORS[6]

        fun fromId(id: String?) = entries.firstOrNull { it.id == id } ?: CONSOLE

        /** Dark or light text, whichever reads better on [color]. */
        fun inkOn(color: Int): Int = if (luminance(color) > 0.22f) rgb(0x221A20) else rgb(0xFFF8F0)

        fun luminance(color: Int): Float {
            fun part(shift: Int) = Math.pow((color shr shift and 0xFF) / 255.0, 2.2).toFloat()
            return part(16) * 0.2126f + part(8) * 0.7152f + part(0) * 0.0722f
        }
    }
}

private fun rgb(hex: Int) = 0xFF000000.toInt() or hex
