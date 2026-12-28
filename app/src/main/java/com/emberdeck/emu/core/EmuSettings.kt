package com.emberdeck.emu.core

import android.content.Context
import com.emberdeck.emu.model.ConsoleSystem
import com.emberdeck.emu.model.PadMapping
import com.emberdeck.emu.model.DsLayout
import com.emberdeck.emu.model.DsServer
import com.emberdeck.emu.model.ScreenLayout
import com.emberdeck.emu.model.Skin
import com.emberdeck.emu.model.TouchLayout
import com.emberdeck.emu.model.WiiController
import org.json.JSONObject

/** Player preferences. The screen filter is remembered separately for each console. */
class EmuSettings(context: Context) {
    private val prefs = context.getSharedPreferences("emu_settings", Context.MODE_PRIVATE)

    var ambientGlow: Boolean
        get() = prefs.getBoolean("ambient", true)
        set(v) = prefs.edit().putBoolean("ambient", v).apply()

    var haptics: Boolean
        get() = prefs.getBoolean("haptics", true)
        set(v) = prefs.edit().putBoolean("haptics", v).apply()

    /** An [com.emberdeck.emu.ui.AppLook]. */
    var look: String
        get() = prefs.getString("look", null).orEmpty()
        set(v) = prefs.edit().putString("look", v).apply()

    var skin: Skin
        get() = Skin.fromId(prefs.getString("skin", null))
        set(v) = prefs.edit().putString("skin", v.id).apply()

    /** Body and button colors for [Skin.CUSTOM]. */
    var skinColors: Pair<Int, Int>
        get() = prefs.getInt("skin_body", Skin.MINE.first) to prefs.getInt("skin_buttons", Skin.MINE.second)
        set(v) = prefs.edit().putInt("skin_body", v.first).putInt("skin_buttons", v.second).apply()

    /** Whether the MIC button records with the phone's microphone. Without it, the button blows into the DS's. */
    var realMic: Boolean
        get() = prefs.getBoolean("real_mic", true)
        set(v) = prefs.edit().putBoolean("real_mic", v).apply()

    /** The address of the server that DS games go online with. */
    var dsServer: String
        get() = prefs.getString("ds_server", null) ?: DsServer.WIILINK.dns
        set(v) = prefs.edit().putString("ds_server", v).apply()

    fun getMotion(system: ConsoleSystem): Boolean = prefs.getBoolean("motion_${system.id}", true)

    fun setMotion(system: ConsoleSystem, on: Boolean) = prefs.edit().putBoolean("motion_${system.id}", on).apply()

    /** True the first time only. */
    fun firstMotion(): Boolean = !prefs.getBoolean("motion_told", false).also { prefs.edit().putBoolean("motion_told", true).apply() }

    /** The console body on both sides of the picture when sideways. */
    var grips: Boolean
        get() = prefs.getBoolean("grips", true)
        set(v) = prefs.edit().putBoolean("grips", v).apply()

    /** Whether the touch controls go away while a controller is connected. */
    var hideWithPad: Boolean
        get() = prefs.getBoolean("hide_with_pad", true)
        set(v) = prefs.edit().putBoolean("hide_with_pad", v).apply()

    /** How solid the touch controls are, in percent, or null for the usual: more over the picture than on the body. */
    var touchOpacity: Int?
        get() = prefs.getInt("touch_opacity", -1).takeIf { it >= 0 }
        set(v) = prefs.edit().putInt("touch_opacity", v ?: -1).apply()

    /** Whether controls jump to a grid while the player moves them. */
    var snapToGrid: Boolean
        get() = prefs.getBoolean("snap_grid", true)
        set(v) = prefs.edit().putBoolean("snap_grid", v).apply()

    /** One more button that presses A and B together. There is more room for it beside two buttons than four. */
    fun getAb(system: ConsoleSystem): Boolean =
        system.hasAb && prefs.getBoolean("ab_${system.id}", system == ConsoleSystem.NES || system == ConsoleSystem.GBC || system == ConsoleSystem.GBA)

    fun setAb(system: ConsoleSystem, on: Boolean) = prefs.edit().putBoolean("ab_${system.id}", on).apply()

    /** Whether the D-pad can press two directions at once in this game. The Pokemon games only know one. */
    fun getDiagonals(romId: String, title: String): Boolean =
        prefs.getBoolean("diagonals_$romId", !Regex("pok[eé]mon", RegexOption.IGNORE_CASE).containsMatchIn(title))

    fun setDiagonals(romId: String, on: Boolean) = prefs.edit().putBoolean("diagonals_$romId", on).apply()

    /** Each Wii controller has buttons of its own, so they are remembered apart. */
    private fun controls(system: ConsoleSystem, wii: WiiController) =
        if (system == ConsoleSystem.WII) "${system.id}_${wii.id}" else system.id

    fun getPadMapping(system: ConsoleSystem, wii: WiiController): PadMapping =
        PadMapping.load(prefs.getString("pad_${controls(system, wii)}", null))

    fun setPadMapping(system: ConsoleSystem, wii: WiiController, mapping: PadMapping) =
        save("pad_${controls(system, wii)}", mapping.save().takeIf { mapping != PadMapping.DEFAULT })

    fun getTouchLayout(system: ConsoleSystem, wii: WiiController, portrait: Boolean): TouchLayout =
        TouchLayout.load(prefs.getString("touch_${controls(system, wii)}_$portrait", null))

    fun setTouchLayout(system: ConsoleSystem, wii: WiiController, portrait: Boolean, layout: TouchLayout) =
        save("touch_${controls(system, wii)}_$portrait", layout.save().takeIf { !layout.isDefault })

    private fun save(key: String, value: String?) = prefs.edit().putString(key, value).apply()

    fun getShader(system: ConsoleSystem): Int =
        prefs.getInt("shader_${system.id}", defaultShader(system))

    fun setShader(system: ConsoleSystem, mode: Int) =
        prefs.edit().putInt("shader_${system.id}", mode).apply()

    fun getScreenLayout(portrait: Boolean): ScreenLayout =
        ScreenLayout.fromId(prefs.getString("3ds_layout_$portrait", null))
            ?: if (portrait) ScreenLayout.STACKED else ScreenLayout.SIDE_BY_SIDE

    fun setScreenLayout(portrait: Boolean, layout: ScreenLayout) =
        prefs.edit().putString("3ds_layout_$portrait", layout.id).apply()

    fun getDsLayout(portrait: Boolean): DsLayout = DsLayout.fromId(prefs.getString("nds_layout_$portrait", null))

    fun setDsLayout(portrait: Boolean, layout: DsLayout) =
        prefs.edit().putString("nds_layout_$portrait", layout.id).apply()

    /** Colours as on the handheld's own screen rather than vivid ones. */
    fun getRealColors(system: ConsoleSystem): Boolean =
        prefs.getBoolean("real_colors_${system.id}", system == ConsoleSystem.GBC)

    fun setRealColors(system: ConsoleSystem, on: Boolean) =
        prefs.edit().putBoolean("real_colors_${system.id}", on).apply()

    /** The core picked by the player for one game. */
    fun getCore(romId: String): String? = prefs.getString("core_$romId", null)

    fun setCore(romId: String, coreId: String) = prefs.edit().putString("core_$romId", coreId).apply()

    fun getDetail(system: ConsoleSystem): Int =
        prefs.getInt("detail_${system.id}", system.detailOption?.second ?: 1)

    fun setDetail(system: ConsoleSystem, detail: Int) =
        prefs.edit().putInt("detail_${system.id}", detail).apply()

    /** The controller picked by the player for one game, or null to use the detected one. */
    fun getWiiController(romId: String): WiiController? =
        WiiController.fromId(prefs.getString("wii_controller_$romId", null))

    fun setWiiController(romId: String, controller: WiiController) =
        prefs.edit().putString("wii_controller_$romId", controller.id).apply()

    fun export(): String = JSONObject(prefs.all).toString(2)

    /** [ids]: which id each game of the backup has now, as some settings are for one game. */
    fun restore(backup: String, ids: Map<String, String>) {
        val saved = JSONObject(backup)
        val edit = prefs.edit()
        for (key in saved.keys()) {
            val prefix = PER_GAME.firstOrNull { key.startsWith(it) }
            val now = if (prefix == null) key else prefix + (ids[key.removePrefix(prefix)] ?: continue)
            when (val value = saved.get(key)) {
                is Boolean -> edit.putBoolean(now, value)
                is Int -> edit.putInt(now, value)
                is String -> edit.putString(now, value)
            }
        }
        edit.apply()
    }

    companion object {
        private val PER_GAME = listOf("core_", "wii_controller_", "diagonals_")

        fun defaultShader(system: ConsoleSystem): Int = when (system) {
            ConsoleSystem.NES, ConsoleSystem.SNES -> NativeEmulator.SHADER_CRT
            ConsoleSystem.GBC, ConsoleSystem.GBA, ConsoleSystem.MINI -> NativeEmulator.SHADER_LCD
            else -> NativeEmulator.SHADER_NEAREST
        }
    }
}
