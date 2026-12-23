package com.emberdeck.emu.core

import android.content.Context
import com.emberdeck.emu.model.ConsoleSystem
import com.emberdeck.emu.model.ScreenLayout
import com.emberdeck.emu.model.Skin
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

    /** The console body on both sides of the picture when sideways. */
    var grips: Boolean
        get() = prefs.getBoolean("grips", true)
        set(v) = prefs.edit().putBoolean("grips", v).apply()

    fun getShader(system: ConsoleSystem): Int =
        prefs.getInt("shader_${system.id}", defaultShader(system))

    fun setShader(system: ConsoleSystem, mode: Int) =
        prefs.edit().putInt("shader_${system.id}", mode).apply()

    fun getScreenLayout(portrait: Boolean): ScreenLayout =
        ScreenLayout.fromId(prefs.getString("3ds_layout_$portrait", null))
            ?: if (portrait) ScreenLayout.STACKED else ScreenLayout.SIDE_BY_SIDE

    fun setScreenLayout(portrait: Boolean, layout: ScreenLayout) =
        prefs.edit().putString("3ds_layout_$portrait", layout.id).apply()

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
        private val PER_GAME = listOf("core_", "wii_controller_")

        fun defaultShader(system: ConsoleSystem): Int = when (system) {
            ConsoleSystem.NES, ConsoleSystem.SNES -> NativeEmulator.SHADER_CRT
            ConsoleSystem.GBC, ConsoleSystem.GBA -> NativeEmulator.SHADER_LCD
            else -> NativeEmulator.SHADER_NEAREST
        }
    }
}
