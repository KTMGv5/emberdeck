package com.emberdeck.emu.ui

import android.hardware.input.InputManager
import android.view.InputDevice
import android.view.InputEvent
import android.view.KeyEvent
import android.view.MotionEvent
import com.emberdeck.emu.core.NativeEmulator
import com.emberdeck.emu.model.PadMapping
import kotlin.math.hypot

/**
 * Turns the keys, hats, triggers and sticks of controllers into presses of what they are mapped to.
 * Many controllers report the same button in two ways, so a target is let go only once nothing holds it.
 */
class PadInput(private val onTarget: (target: Int, pressed: Boolean) -> Unit) {
    var mapping = PadMapping.DEFAULT
        set(value) { releaseAll(); field = value }

    private val keys = mutableSetOf<Int>()
    private var axes = emptySet<Int>()
    private var stick = emptySet<Int>()
    private var held = emptySet<Int>()

    /** False if this key does nothing. */
    fun key(code: Int, pressed: Boolean): Boolean {
        if (mapping[code] == null) return false
        if (pressed) keys += code else keys -= code
        update()
        return true
    }

    /** [now]: the keys that hats and triggers stand for. [directions]: D-pad targets held with a stick. */
    fun axes(now: Set<Int>, directions: Set<Int>) {
        axes = now
        stick = directions
        update()
    }

    fun releaseAll() {
        keys.clear()
        axes(emptySet(), emptySet())
    }

    private fun update() {
        val now = (keys + axes).mapNotNull { mapping[it] }.toSet() + stick
        val before = held
        held = now
        for (target in before - now) onTarget(target, false)
        for (target in now - before) onTarget(target, true)
    }

    companion object {
        private const val PRESSED = 0.5f
        private const val TRIGGER = 0.35f
        private const val DEAD = 0.12f

        /** The keys that the hat and triggers of a joystick [event] stand for. */
        fun keysOf(event: MotionEvent): Set<Int> {
            val hatX = event.getAxisValue(MotionEvent.AXIS_HAT_X)
            val hatY = event.getAxisValue(MotionEvent.AXIS_HAT_Y)
            // Some controllers report their triggers as pedals
            val left = maxOf(event.getAxisValue(MotionEvent.AXIS_LTRIGGER), event.getAxisValue(MotionEvent.AXIS_BRAKE))
            val right = maxOf(event.getAxisValue(MotionEvent.AXIS_RTRIGGER), event.getAxisValue(MotionEvent.AXIS_GAS))
            return buildSet {
                if (hatX < -PRESSED) add(KeyEvent.KEYCODE_DPAD_LEFT)
                if (hatX > PRESSED) add(KeyEvent.KEYCODE_DPAD_RIGHT)
                if (hatY < -PRESSED) add(KeyEvent.KEYCODE_DPAD_UP)
                if (hatY > PRESSED) add(KeyEvent.KEYCODE_DPAD_DOWN)
                if (left > TRIGGER) add(KeyEvent.KEYCODE_BUTTON_L2)
                if (right > TRIGGER) add(KeyEvent.KEYCODE_BUTTON_R2)
            }
        }

        fun directions(x: Float, y: Float): Set<Int> = buildSet {
            if (x < -PRESSED) add(NativeEmulator.BTN_LEFT)
            if (x > PRESSED) add(NativeEmulator.BTN_RIGHT)
            if (y < -PRESSED) add(NativeEmulator.BTN_UP)
            if (y > PRESSED) add(NativeEmulator.BTN_DOWN)
        }

        /** A worn stick rests a little off the middle, which must not count. The rest still reaches from 0 to 1. */
        fun withoutDrift(x: Float, y: Float): Pair<Float, Float> {
            val far = hypot(x, y)
            if (far <= DEAD) return 0f to 0f
            val scale = (far - DEAD) / (1 - DEAD) / far
            return (x * scale).coerceIn(-1f, 1f) to (y * scale).coerceIn(-1f, 1f)
        }

        fun isJoystickMove(event: MotionEvent) =
            event.isFromSource(InputDevice.SOURCE_JOYSTICK) && event.action == MotionEvent.ACTION_MOVE

        fun isFromPad(event: InputEvent) = event.device?.let(::isPad) == true

        /** Fingerprint readers and the like can call themselves gamepads too, so it must have the buttons and directions of one. */
        fun isPad(device: InputDevice): Boolean {
            if (device.isVirtual || !device.supportsSource(InputDevice.SOURCE_GAMEPAD)) return false
            val buttons = device.hasKeys(KeyEvent.KEYCODE_BUTTON_A, KeyEvent.KEYCODE_BUTTON_B, KeyEvent.KEYCODE_DPAD_UP, KeyEvent.KEYCODE_DPAD_LEFT)
            return buttons[0] && buttons[1] && (device.supportsSource(InputDevice.SOURCE_JOYSTICK) || buttons[2] && buttons[3])
        }

        /** The name of a connected controller, or null if there is none. */
        fun connected(manager: InputManager): String? =
            manager.inputDeviceIds.asList().firstNotNullOfOrNull { id -> manager.getInputDevice(id)?.takeIf(::isPad)?.name }
    }
}
