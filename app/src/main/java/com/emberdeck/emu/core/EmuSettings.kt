package com.emberdeck.emu.core

import android.content.Context
import com.emberdeck.emu.model.ConsoleSystem
import com.emberdeck.emu.model.PadMapping
import com.emberdeck.emu.model.DsLayout
import com.emberdeck.emu.model.DsServer
import com.emberdeck.emu.model.OwnSettings
import com.emberdeck.emu.model.ScreenLayout
import com.emberdeck.emu.model.Skin
import com.emberdeck.emu.model.TouchLayout
import com.emberdeck.emu.model.WiiController
import org.json.JSONObject

/**
 * Player preferences. Some, such as the screen filter, are remembered separately for each console, and
 * [game], the ID of one, can have its own of those.
 */
class EmuSettings(context: Context, private val game: String = "") {
    private val prefs = context.getSharedPreferences("emu_settings", Context.MODE_PRIVATE)

    private var own = if (game.isEmpty()) null else OwnSettings.load(prefs.getString("game_$game", null))

    /** Whether the settings that can differ are only for this game. Turning it off forgets what it had. */
    var onlyThisGame: Boolean
        get() = own != null
        set(on) {
            if (on == onlyThisGame || game.isEmpty()) return
            own = if (on) OwnSettings() else null
            saveOwn()
        }

    private fun saveOwn() = save("game_$game", own?.save())

    private fun boolean(key: String, usual: Boolean) = own?.get(key)?.toBooleanStrictOrNull() ?: prefs.getBoolean(key, usual)

    private fun int(key: String, usual: Int) = own?.get(key)?.toIntOrNull() ?: prefs.getInt(key, usual)

    private fun text(key: String) = own?.get(key) ?: prefs.getString(key, null)

    private fun put(key: String, value: Any) {
        own?.let {
            it[key] = value
            return saveOwn()
        }
        val edit = prefs.edit()
        when (value) {
            is Boolean -> edit.putBoolean(key, value)
            is Int -> edit.putInt(key, value)
            else -> edit.putString(key, "$value")
        }
        edit.apply()
    }

    /** The 3D detail that only this game has, or null if it follows the others. */
    fun getOwnDetail(system: ConsoleSystem): Int? = own?.get("detail_${system.id}")?.toIntOrNull()

    fun setOwnDetail(system: ConsoleSystem, detail: Int?) {
        val mine = own ?: OwnSettings()
        mine["detail_${system.id}"] = detail
        own = mine.takeIf { !it.isEmpty }
        saveOwn()
    }

    private fun optionPrefix(system: ConsoleSystem) = "opt_${system.id}_"

    /** What the player has chosen among the core's own options. */
    fun getCoreOptions(system: ConsoleSystem): Map<String, String> {
        val prefix = optionPrefix(system)
        val all = prefs.all.filterKeys { it.startsWith(prefix) }.mapValues { "${it.value}" }
        val mine = own?.keys.orEmpty().filter { it.startsWith(prefix) }.associateWith { own?.get(it).orEmpty() }
        return (all + mine).mapKeys { it.key.removePrefix(prefix) }
    }

    /** [usual]: what the core has if nobody chooses, which needn't be remembered. */
    fun setCoreOption(system: ConsoleSystem, key: String, value: String, usual: String) {
        val name = optionPrefix(system) + key
        val mine = own ?: return save(name, value.takeIf { it != usual })
        mine[name] = value.takeIf { it != (prefs.getString(name, null) ?: usual) }
        saveOwn()
    }

    /** Those of this game if it has any, else those of the console. */
    fun resetCoreOptions(system: ConsoleSystem) {
        val prefix = optionPrefix(system)
        val mine = own?.keys.orEmpty().filter { it.startsWith(prefix) }
        if (mine.isNotEmpty()) {
            for (key in mine) own?.set(key, null)
            return saveOwn()
        }
        val edit = prefs.edit()
        for (key in prefs.all.keys) if (key.startsWith(prefix)) edit.remove(key)
        edit.apply()
    }

    /** How many times as fast games run during fast forward. 0 is as fast as the phone can. */
    fun getFastSpeed(system: ConsoleSystem): Float = text("fast_${system.id}")?.toFloatOrNull() ?: 2f

    fun setFastSpeed(system: ConsoleSystem, speed: Float) = put("fast_${system.id}", speed.toString())

    /** Whether the speed of the game is shown over it. */
    var showPace: Boolean
        get() = prefs.getBoolean("show_pace", false)
        set(v) = prefs.edit().putBoolean("show_pace", v).apply()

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

    /** The room that 3DS games were last linked in, and the player's name there. */
    var roomAddress: String
        get() = prefs.getString("room_address", null).orEmpty()
        set(v) = prefs.edit().putString("room_address", v).apply()

    var roomName: String
        get() = prefs.getString("room_name", null) ?: "Player ${(100..999).random()}".also { roomName = it }
        set(v) = prefs.edit().putString("room_name", v).apply()

    fun getMotion(system: ConsoleSystem): Boolean = boolean("motion_${system.id}", true)

    fun setMotion(system: ConsoleSystem, on: Boolean) = put("motion_${system.id}", on)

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
        system.hasAb && boolean("ab_${system.id}", system == ConsoleSystem.NES || system == ConsoleSystem.GBC || system == ConsoleSystem.GBA)

    fun setAb(system: ConsoleSystem, on: Boolean) = put("ab_${system.id}", on)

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
        int("shader_${system.id}", defaultShader(system))

    fun setShader(system: ConsoleSystem, mode: Int) =
        put("shader_${system.id}", mode)

    fun getScreenLayout(portrait: Boolean): ScreenLayout =
        ScreenLayout.fromId(text("3ds_layout_$portrait"))
            ?: if (portrait) ScreenLayout.STACKED else ScreenLayout.SIDE_BY_SIDE

    fun setScreenLayout(portrait: Boolean, layout: ScreenLayout) =
        put("3ds_layout_$portrait", layout.id)

    fun getDsLayout(portrait: Boolean): DsLayout = DsLayout.fromId(text("nds_layout_$portrait"))

    fun setDsLayout(portrait: Boolean, layout: DsLayout) =
        put("nds_layout_$portrait", layout.id)

    /** Colours as on the handheld's own screen rather than vivid ones. */
    fun getRealColors(system: ConsoleSystem): Boolean =
        boolean("real_colors_${system.id}", system == ConsoleSystem.GBC)

    fun setRealColors(system: ConsoleSystem, on: Boolean) =
        put("real_colors_${system.id}", on)

    /** The core picked by the player for one game. */
    fun getCore(romId: String): String? = prefs.getString("core_$romId", null)

    fun setCore(romId: String, coreId: String) = prefs.edit().putString("core_$romId", coreId).apply()

    fun getDetail(system: ConsoleSystem): Int =
        int("detail_${system.id}", system.detailOption?.second ?: 1)

    fun setDetail(system: ConsoleSystem, detail: Int) =
        put("detail_${system.id}", detail)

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
            val now = keyNow(key, ids) ?: continue
            when (val value = saved.get(key)) {
                is Boolean -> edit.putBoolean(now, value)
                is Int -> edit.putInt(now, value)
                is String -> edit.putString(now, value)
            }
        }
        edit.apply()
    }

    companion object {
        private val PER_GAME = listOf("core_", "wii_controller_", "diagonals_", "game_")

        /** What a setting of a backup is called here, or null if it is for a game that isn't. */
        fun keyNow(key: String, ids: Map<String, String>): String? {
            val prefix = PER_GAME.firstOrNull { key.startsWith(it) } ?: return key
            return ids[key.removePrefix(prefix)]?.let { prefix + it }
        }

        fun defaultShader(system: ConsoleSystem): Int = when (system) {
            ConsoleSystem.NES, ConsoleSystem.SNES -> NativeEmulator.SHADER_CRT
            ConsoleSystem.GBC, ConsoleSystem.GBA, ConsoleSystem.MINI -> NativeEmulator.SHADER_LCD
            else -> NativeEmulator.SHADER_NEAREST
        }
    }
}
