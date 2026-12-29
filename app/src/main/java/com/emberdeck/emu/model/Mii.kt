package com.emberdeck.emu.model

import kotlin.random.Random

/** One setting of a [Mii]: where its bits are, and the values the console's own maker allows. */
enum class MiiPart(val at: Int, val shift: Int, val bits: Int, val max: Int, val min: Int = 0) {
    GIRL(0x18, 0, 1, 1), MONTH(0x18, 1, 4, 12), DAY(0x18, 5, 5, 31), COLOR(0x18, 10, 4, 11),
    HEIGHT(0x2E, 0, 8, 127), WIDTH(0x2F, 0, 8, 127),
    FACE(0x30, 1, 4, 11), SKIN(0x30, 5, 3, 5), WRINKLES(0x31, 0, 4, 11), MAKEUP(0x31, 4, 4, 11),
    HAIR(0x32, 0, 8, 131), HAIR_COLOR(0x33, 0, 3, 7), HAIR_FLIP(0x33, 3, 1, 1),
    EYE(0x34, 0, 6, 59), EYE_COLOR(0x34, 6, 3, 5), EYE_SIZE(0x34, 9, 4, 7), EYE_STRETCH(0x34, 13, 3, 6),
    EYE_TURN(0x34, 16, 5, 7), EYE_X(0x34, 21, 4, 12), EYE_Y(0x34, 25, 5, 18),
    BROW(0x38, 0, 5, 23), BROW_COLOR(0x38, 5, 3, 7), BROW_SIZE(0x38, 8, 4, 8), BROW_STRETCH(0x38, 12, 3, 6),
    BROW_TURN(0x38, 16, 4, 11), BROW_X(0x38, 21, 4, 12), BROW_Y(0x38, 25, 5, 18, min = 3),
    NOSE(0x3C, 0, 5, 17), NOSE_SIZE(0x3C, 5, 4, 8), NOSE_Y(0x3C, 9, 5, 18),
    MOUTH(0x3E, 0, 6, 35), MOUTH_COLOR(0x3E, 6, 3, 4), MOUTH_SIZE(0x3E, 9, 4, 8), MOUTH_STRETCH(0x3E, 13, 3, 6),
    MOUTH_Y(0x40, 0, 5, 18), MUSTACHE(0x40, 5, 3, 5),
    BEARD(0x42, 0, 3, 5), BEARD_COLOR(0x42, 3, 3, 7), MUSTACHE_SIZE(0x42, 6, 4, 8), MUSTACHE_Y(0x42, 10, 5, 16),
    GLASSES(0x44, 0, 4, 8), GLASSES_COLOR(0x44, 4, 3, 5), GLASSES_SIZE(0x44, 7, 4, 7), GLASSES_Y(0x44, 11, 5, 20),
    MOLE(0x46, 0, 1, 1), MOLE_SIZE(0x46, 1, 4, 8), MOLE_X(0x46, 5, 5, 16), MOLE_Y(0x46, 10, 5, 30)
}

/** A Mii as the 3DS keeps it, see https://www.3dbrew.org/wiki/Mii. */
class Mii(bytes: ByteArray) {
    private val data = bytes.copyOf(SIZE)
    val bytes get() = data.copyOf()

    /** What games tell Miis apart by. 0 is an empty place in a list. */
    var id: Int
        get() = (0..3).fold(0) { all, i -> all shl 8 or (data[ID + i].toInt() and 0xFF) }
        set(value) = (0..3).forEach { data[ID + it] = (value ushr (24 - 8 * it)).toByte() }

    var name: String by Text(0x1A)
    var author: String by Text(0x48)

    operator fun get(part: MiiPart): Int = (word(part.at) ushr part.shift) and ((1 shl part.bits) - 1)

    operator fun set(part: MiiPart, value: Int) {
        val mask = ((1 shl part.bits) - 1) shl part.shift
        val word = word(part.at) and mask.inv() or (value.coerceIn(part.min, part.max) shl part.shift)
        for (i in 0..3) data[part.at + i] = (word ushr (8 * i)).toByte()
    }

    /** Whether a console would take it. Games may crash over parts that don't exist. */
    val isValid get() = data[0].toInt() == 3 && id != 0 && MiiPart.entries.all { this[it] in it.min..it.max }

    fun copy() = Mii(data)

    /** The place it's shown at in the console's own lists. */
    fun placeAt(slot: Int) {
        data[2] = (slot / 10 or (slot % 10 shl 4)).toByte()
    }

    /** Which console made it, 14 bytes around the [id]. The console's own maker only edits its own Miis. */
    var maker: ByteArray
        get() = data.copyOfRange(4, 12) + data.copyOfRange(16, 22)
        set(value) {
            value.copyInto(data, 4, 0, 8)
            value.copyInto(data, 16, 8, 14)
        }

    private fun word(at: Int) = (0..3).fold(0) { all, i -> all or ((data[at + i].toInt() and 0xFF) shl (8 * i)) }

    private inner class Text(private val at: Int) {
        operator fun getValue(mii: Any?, property: Any?): String =
            CharArray(NAME_LENGTH) { i -> ((data[at + 2 * i].toInt() and 0xFF) or ((data[at + 2 * i + 1].toInt() and 0xFF) shl 8)).toChar() }
                .concatToString().substringBefore('\u0000')

        operator fun setValue(mii: Any?, property: Any?, value: String) {
            val text = fitting(value)
            for (i in 0 until NAME_LENGTH) {
                val char = text.getOrElse(i) { '\u0000' }.code
                data[at + 2 * i] = char.toByte()
                data[at + 2 * i + 1] = (char shr 8).toByte()
            }
        }
    }

    companion object {
        const val SIZE = 0x5C
        const val NAME_LENGTH = 10
        private const val ID = 12

        /** As much of a text as goes into a name. The consoles have no emojis. */
        fun fitting(text: String) = text.filterNot { it.isSurrogate() || it.isISOControl() }.take(NAME_LENGTH)

        /** An average face, without an [id] or [maker]. */
        fun plain(girl: Boolean = false) = Mii(ByteArray(SIZE).also { it[0] = 3; it[1] = 1; it[3] = 0x30 }).apply {
            name = "Mii"
            author = "Emberdeck"
            for ((part, value) in if (girl) GIRL else BOY) this[part] = value
        }

        private val BOY = mapOf(
            MiiPart.HEIGHT to 64, MiiPart.WIDTH to 64, MiiPart.COLOR to 6, MiiPart.HAIR to 26, MiiPart.HAIR_COLOR to 1,
            MiiPart.EYE to 2, MiiPart.EYE_SIZE to 4, MiiPart.EYE_STRETCH to 3, MiiPart.EYE_TURN to 4, MiiPart.EYE_X to 2, MiiPart.EYE_Y to 12,
            MiiPart.BROW to 6, MiiPart.BROW_COLOR to 1, MiiPart.BROW_SIZE to 4, MiiPart.BROW_STRETCH to 3, MiiPart.BROW_TURN to 6, MiiPart.BROW_X to 2, MiiPart.BROW_Y to 10,
            MiiPart.NOSE to 1, MiiPart.NOSE_SIZE to 4, MiiPart.NOSE_Y to 9,
            MiiPart.MOUTH to 9, MiiPart.MOUTH_SIZE to 4, MiiPart.MOUTH_STRETCH to 3, MiiPart.MOUTH_Y to 13,
            MiiPart.BEARD_COLOR to 1, MiiPart.MUSTACHE_SIZE to 4, MiiPart.MUSTACHE_Y to 10, MiiPart.GLASSES_SIZE to 4, MiiPart.GLASSES_Y to 10,
            MiiPart.MOLE_SIZE to 4, MiiPart.MOLE_X to 2, MiiPart.MOLE_Y to 20
        )
        private val GIRL = BOY + mapOf(MiiPart.GIRL to 1, MiiPart.COLOR to 7, MiiPart.HAIR to 50, MiiPart.EYE to 20, MiiPart.BROW to 1)

        /** Somebody new, with parts that go together. */
        fun random(dice: Random = Random.Default) = plain(dice.nextBoolean()).apply {
            val hair = dice.nextInt(8)
            for (part in listOf(MiiPart.COLOR, MiiPart.FACE, MiiPart.SKIN, MiiPart.HAIR, MiiPart.HAIR_FLIP, MiiPart.EYE, MiiPart.EYE_COLOR, MiiPart.BROW, MiiPart.NOSE, MiiPart.MOUTH, MiiPart.MOUTH_COLOR)) {
                this[part] = dice.nextInt(part.min, part.max + 1)
            }
            for (part in listOf(MiiPart.HAIR_COLOR, MiiPart.BROW_COLOR, MiiPart.BEARD_COLOR)) this[part] = hair
            for (part in listOf(MiiPart.EYE_X, MiiPart.EYE_Y, MiiPart.EYE_SIZE, MiiPart.BROW_Y, MiiPart.NOSE_SIZE, MiiPart.MOUTH_SIZE, MiiPart.MOUTH_Y)) {
                this[part] = this[part] + dice.nextInt(-1, 2)
            }
            this[MiiPart.HEIGHT] = dice.nextInt(24, 105)
            this[MiiPart.WIDTH] = dice.nextInt(24, 105)
            if (dice.nextInt(4) == 0) this[MiiPart.GLASSES] = dice.nextInt(1, 7)
            if (this[MiiPart.GIRL] == 0 && dice.nextInt(4) == 0) {
                this[MiiPart.MUSTACHE] = dice.nextInt(6)
                this[MiiPart.BEARD] = dice.nextInt(6)
            }
        }
    }
}

/** What a game wants when it asks for a Mii, see emberdeck_mii_request in the core. */
class MiiRequest(val canCancel: Boolean, val start: Int, private val allowed: String, val title: String) {
    /** Some games leave out those that are already playing. */
    fun takes(slot: Int) = '1' !in allowed || allowed.getOrNull(slot) == '1'

    companion object {
        fun read(bytes: ByteArray): MiiRequest? {
            val lines = bytes.decodeToString().split('\n', limit = 4)
            if (lines.size < 4) return null
            return MiiRequest(lines[0] == "1", lines[1].toLongOrNull()?.takeIf { it < MiiList.PLACES }?.toInt() ?: 0, lines[2], lines[3].trim())
        }
    }
}
