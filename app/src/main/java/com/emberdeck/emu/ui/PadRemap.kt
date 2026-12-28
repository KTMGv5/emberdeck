package com.emberdeck.emu.ui

import android.view.Gravity
import android.view.KeyEvent
import android.widget.TextView
import androidx.appcompat.app.AppCompatActivity
import com.emberdeck.emu.BuildConfig
import com.emberdeck.emu.R
import com.emberdeck.emu.core.EmuSettings
import com.emberdeck.emu.core.NativeEmulator
import com.emberdeck.emu.model.ConsoleSystem
import com.emberdeck.emu.model.PadMapping
import com.emberdeck.emu.model.WiiController
import com.google.android.material.dialog.MaterialAlertDialogBuilder

/** Lets the player choose which button of a controller does what, for each console. */
class PadRemap(
    private val activity: AppCompatActivity,
    private val system: ConsoleSystem,
    private val wii: WiiController,
    private val onChanged: (PadMapping) -> Unit = {}
) {
    private val settings = EmuSettings(activity)
    private var mapping = settings.getPadMapping(system, wii)
    private var refresh = {}

    fun show() {
        val buttons = VirtualControllerView(activity).apply { configureForSystem(system, wii) }.buttonNames()
        val name = if (system == ConsoleSystem.WII) wii.label else system.shortName
        fun row(icon: Int, target: Int, label: String) = SheetRow(icon, label, live = { keys(target) }) { listen(target, label) }
        refresh = ActionSheet.show(
            activity, "Controller buttons: $name",
            buttons.map { (id, label) -> row(R.drawable.ic_gamepad, id, label) } + listOfNotNull(
                SheetRow.heading("Shortcuts"),
                row(R.drawable.ic_menu, PadMapping.MENU, "Pause menu"),
                row(R.drawable.ic_rewind, PadMapping.REWIND, "Rewind while held"),
                row(R.drawable.ic_fast_forward, PadMapping.FAST_FORWARD, "Fast forward on or off"),
                if (!system.hasAb) null else row(R.drawable.ic_gamepad, PadMapping.AB, "A and B together"),
                if (system != ConsoleSystem.NDS) null else row(R.drawable.ic_image, NativeEmulator.BTN_R3, "Next screen layout"),
                if (system != ConsoleSystem.NDS) null else row(R.drawable.ic_edit, NativeEmulator.BTN_R2, "Touch where the right stick points"),
                if (system != ConsoleSystem.NDS) null else row(R.drawable.ic_reset, PadMapping.LID, "Close or open the lid"),
                SheetRow.heading("All of them"),
                SheetRow(R.drawable.ic_reset, "Go back to the usual buttons", live = { "" }) { change(PadMapping.DEFAULT) }
            ),
            "Tap one, then press what you want for it. If that was in use already, the two trade places. Sticks always work as sticks."
        )
    }

    private fun keys(target: Int) = mapping.keysFor(target).joinToString(", ") { PadMapping.keyName(it) }.ifEmpty { "Nothing" }

    private fun change(now: PadMapping) {
        mapping = now
        settings.setPadMapping(system, wii, now)
        onChanged(now)
        refresh()
    }

    private fun listen(target: Int, label: String) {
        val dp = activity.resources.displayMetrics.density
        // Hats and triggers come as motion, which only goes to a focused view
        val prompt = TextView(activity).apply {
            text = "Press a button on your controller"
            textSize = 16f
            gravity = Gravity.CENTER
            setTextColor(activity.lookColor(R.attr.textSecondary))
            setPadding((24 * dp).toInt(), (28 * dp).toInt(), (24 * dp).toInt(), (20 * dp).toInt())
            isFocusable = true
            isFocusableInTouchMode = true
        }
        val dialog = MaterialAlertDialogBuilder(activity)
            .setTitle(label)
            .setView(prompt)
            .setNegativeButton("Cancel", null)
            .setNeutralButton("Use nothing") { _, _ -> change(mapping.clear(target)) }
            .create()
        fun take(key: Int) {
            if (!dialog.isShowing) return
            dialog.dismiss()
            change(mapping.assign(target, key))
        }
        dialog.setOnKeyListener { _, key, event ->
            when {
                key in SYSTEM_KEYS || key == KeyEvent.KEYCODE_BACK && !PadInput.isFromPad(event) -> false
                else -> {
                    if (event.action == KeyEvent.ACTION_DOWN && event.repeatCount == 0 && key != KeyEvent.KEYCODE_UNKNOWN) take(key)
                    true
                }
            }
        }
        prompt.setOnGenericMotionListener { _, event ->
            val move = PadInput.isJoystickMove(event)
            if (move) PadInput.keysOf(event).firstOrNull()?.let(::take)
            move
        }
        dialog.show()
        prompt.requestFocus()
    }

    companion object {
        private val SYSTEM_KEYS = setOf(
            KeyEvent.KEYCODE_VOLUME_UP, KeyEvent.KEYCODE_VOLUME_DOWN, KeyEvent.KEYCODE_VOLUME_MUTE,
            KeyEvent.KEYCODE_POWER, KeyEvent.KEYCODE_HOME, KeyEvent.KEYCODE_APP_SWITCH
        )

        /** Asks for the console first. */
        fun choose(activity: AppCompatActivity) {
            val rows = ConsoleSystem.available.flatMap { system ->
                val controllers = when {
                    system != ConsoleSystem.WII -> listOf(null)
                    BuildConfig.HAS_3DS_AND_WII -> WiiController.entries
                    else -> listOf(WiiController.GAMECUBE)
                }
                controllers.map { wii ->
                    val name = if (wii == null) system.displayName else if (wii == WiiController.GAMECUBE) wii.label else "Wii: ${wii.label}"
                    SheetRow(R.drawable.ic_gamepad, name, tint = system.accentColorHex.toInt()) {
                        PadRemap(activity, system, wii ?: WiiController.NUNCHUK).show()
                    }
                }
            }
            ActionSheet.show(activity, "Controller buttons", rows, "Each console remembers its own.")
        }
    }
}
