package com.emberdeck.emu.model

import android.view.KeyEvent
import com.emberdeck.emu.core.NativeEmulator

/**
 * Which key of a controller or keyboard does what. A target is a libretro joypad id or one of the
 * actions below. Triggers and hats count as the keys they stand for, see [PadInput].
 */
data class PadMapping(private val targets: Map<Int, Int>) {
    operator fun get(key: Int): Int? = targets[key]

    /** Controller keys first. */
    fun keysFor(target: Int): List<Int> = targets.filterValues { it == target }.keys.sortedWith(compareBy({ !isPadKey(it) }, { it }))

    /**
     * Gives [target] this [key] instead of the one it had on the same kind of device. If that leaves
     * the key's former target with nothing there, it gets the old key in exchange.
     */
    fun assign(target: Int, key: Int): PadMapping {
        val former = targets[key]
        if (former == target) return this
        val kind = isPadKey(key)
        val old = keysFor(target).filter { isPadKey(it) == kind }
        val now = targets - old.toSet() + (key to target)
        val bereft = former != null && now.none { it.value == former && isPadKey(it.key) == kind }
        return PadMapping(if (bereft) now + old.associateWith { former!! } else now)
    }

    fun clear(target: Int) = PadMapping(targets.filterValues { it != target })

    fun save(): String = targets.entries.sortedBy { it.key }.joinToString(",") { "${it.key}=${it.value}" }

    companion object {
        const val MENU = 100
        const val REWIND = 101
        const val FAST_FORWARD = 102

        /** A and B together. */
        const val AB = 103

        /** DS only: closes the console, or opens it again. */
        const val LID = 104

        /** The microphone. On the DS its button counts as the left stick press, as it did before this was here. */
        const val MIC = 105

        /** By place rather than by letter: the lower button of an Xbox pad is the lower one here too. */
        val DEFAULT = PadMapping(mapOf(
            KeyEvent.KEYCODE_BUTTON_A to NativeEmulator.BTN_B, KeyEvent.KEYCODE_Z to NativeEmulator.BTN_B,
            KeyEvent.KEYCODE_BUTTON_B to NativeEmulator.BTN_A, KeyEvent.KEYCODE_X to NativeEmulator.BTN_A,
            KeyEvent.KEYCODE_BUTTON_X to NativeEmulator.BTN_Y, KeyEvent.KEYCODE_A to NativeEmulator.BTN_Y,
            KeyEvent.KEYCODE_BUTTON_Y to NativeEmulator.BTN_X, KeyEvent.KEYCODE_S to NativeEmulator.BTN_X,
            KeyEvent.KEYCODE_BUTTON_L1 to NativeEmulator.BTN_L, KeyEvent.KEYCODE_Q to NativeEmulator.BTN_L,
            KeyEvent.KEYCODE_BUTTON_R1 to NativeEmulator.BTN_R, KeyEvent.KEYCODE_W to NativeEmulator.BTN_R,
            KeyEvent.KEYCODE_BUTTON_L2 to NativeEmulator.BTN_L2,
            KeyEvent.KEYCODE_BUTTON_R2 to NativeEmulator.BTN_R2,
            KeyEvent.KEYCODE_BUTTON_THUMBL to NativeEmulator.BTN_L3,
            KeyEvent.KEYCODE_BUTTON_THUMBR to NativeEmulator.BTN_R3,
            KeyEvent.KEYCODE_BUTTON_SELECT to NativeEmulator.BTN_SELECT, KeyEvent.KEYCODE_SHIFT_RIGHT to NativeEmulator.BTN_SELECT,
            KeyEvent.KEYCODE_BUTTON_START to NativeEmulator.BTN_START, KeyEvent.KEYCODE_ENTER to NativeEmulator.BTN_START,
            KeyEvent.KEYCODE_DPAD_UP to NativeEmulator.BTN_UP,
            KeyEvent.KEYCODE_DPAD_DOWN to NativeEmulator.BTN_DOWN,
            KeyEvent.KEYCODE_DPAD_LEFT to NativeEmulator.BTN_LEFT,
            KeyEvent.KEYCODE_DPAD_RIGHT to NativeEmulator.BTN_RIGHT,
            KeyEvent.KEYCODE_BUTTON_MODE to MENU
        ))

        fun load(saved: String?): PadMapping {
            if (saved == null) return DEFAULT
            return PadMapping(saved.split(',').mapNotNull { pair ->
                val key = pair.substringBefore('=').toIntOrNull()
                val target = pair.substringAfter('=', "").toIntOrNull()
                if (key == null || target == null) null else key to target
            }.toMap())
        }

        fun isDirection(key: Int) = key in KeyEvent.KEYCODE_DPAD_UP..KeyEvent.KEYCODE_DPAD_RIGHT

        fun isPadKey(key: Int) = isDirection(key) || key == KeyEvent.KEYCODE_DPAD_CENTER || key == KeyEvent.KEYCODE_BACK ||
            key in KeyEvent.KEYCODE_BUTTON_A..KeyEvent.KEYCODE_BUTTON_MODE || key in KeyEvent.KEYCODE_BUTTON_1..KeyEvent.KEYCODE_BUTTON_16

        fun keyName(key: Int): String = when (key) {
            KeyEvent.KEYCODE_DPAD_UP -> "D-pad up"
            KeyEvent.KEYCODE_DPAD_DOWN -> "D-pad down"
            KeyEvent.KEYCODE_DPAD_LEFT -> "D-pad left"
            KeyEvent.KEYCODE_DPAD_RIGHT -> "D-pad right"
            KeyEvent.KEYCODE_BUTTON_THUMBL -> "Left stick press"
            KeyEvent.KEYCODE_BUTTON_THUMBR -> "Right stick press"
            KeyEvent.KEYCODE_BUTTON_MODE -> "Home"
            KeyEvent.KEYCODE_BACK -> "Back"
            else -> {
                val name = KeyEvent.keyCodeToString(key).removePrefix("KEYCODE_")
                val words = name.removePrefix("BUTTON_").replace('_', ' ').lowercase().replaceFirstChar { it.uppercase() }
                if (isPadKey(key)) words else "$words key"
            }
        }
    }
}
