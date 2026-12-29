package com.emberdeck.emu.model

/** Something that can be changed about a core, as the core itself describes it. */
data class CoreOption(
    val key: String,
    val category: String,
    val name: String,
    val info: String,
    /** What it is unless the player chooses something else. */
    val usual: String,
    val now: String,
    /** Each with what to call it. */
    val values: List<Pair<String, String>>
) {
    fun label(value: String): String = values.firstOrNull { it.first == value }?.second ?: value

    companion object {
        /** Reads what NativeEmulator.nativeDescribeOptions returns. */
        fun parse(text: String): List<CoreOption> = text.split('\u001E').mapNotNull { line ->
            val f = line.split('\u001F').dropLast(1)
            if (f.size < 10) return@mapNotNull null // with only one value there is nothing to choose
            val (category, name) = place(f[1], f[2])
            CoreOption(f[0], category, name, f[3], f[4], f[5], f.drop(6).chunked(2).filter { it.size == 2 }.map { (value, label) -> value to plain(label) })
        }

        /** Some cores put the category into the name: "Graphics > Hacks > VI Skip", "Video - Palette". */
        private fun place(category: String, name: String): Pair<String, String> {
            val at = name.lastIndexOf(" > ")
            return when {
                at > 0 -> name.substring(0, at).split(" > ").joinToString(", ") to name.substring(at + 3)
                category.isNotEmpty() -> category to name
                " - " in name -> name.substringBefore(" - ") to name.substringAfter(" - ")
                else -> "General" to name
            }
        }

        private fun plain(label: String) = when (label.lowercase()) {
            "enabled", "on", "true", "yes" -> "On"
            "disabled", "off", "false", "no" -> "Off"
            else -> label
        }

        /** Without those that the app takes care of itself, and those that do nothing in it. */
        fun forPlayer(all: List<CoreOption>, system: ConsoleSystem, withWii: Boolean): List<CoreOption> {
            val ours = system.colorOptions(true).map { it.first } + listOfNotNull(system.detailOption?.first)
            return all.filter { o ->
                o.key !in ours && o.key !in HIDDEN && HIDDEN_STARTS.none { o.key.startsWith(it) } &&
                    (withWii || !"${o.key} ${o.category} ${o.name}".contains("wii", ignoreCase = true))
            }
        }

        private val HIDDEN = setOf(
            // DS: the menu has its own choices for the screens, the microphone and the server
            "melonds_render_mode", "melonds_touch_mode", "melonds_show_cursor", "melonds_cursor_timeout", "melonds_mic_input",
            "melonds_mic_input_active", "melonds_number_of_screen_layouts", "melonds_screen_gap", "melonds_hybrid_ratio",
            "melonds_hybrid_small_screen", "melonds_firmware_wfc_dns", "melonds_homebrew_sync_sdcard_to_host",
            "melonds_homebrew_sdcard", "melonds_homebrew_readonly", "melonds_direct_network_interface", "melonds_show_camera_state",
            "melonds_show_current_layout",
            // 3DS: the same, and where saves are
            "citra_graphics_api", "citra_layout_option", "citra_swap_screen", "citra_swap_screen_mode", "citra_large_screen_proportion",
            "citra_frontend_layout", "citra_input_type", "citra_enable_mouse_touchscreen", "citra_enable_touch_touchscreen",
            "citra_enable_touch_pointer_timeout", "citra_touch_touchscreen", "citra_use_virtual_sd", "citra_use_libretro_save_path",
            "citra_enable_motion", "citra_custom_textures", "citra_dump_textures",
            // GameCube and Wii: things of a computer, or that need files nobody can put there
            "dolphin_renderer", "dolphin_emulation_speed", "dolphin_debug_mode_enabled", "dolphin_vr_mode", "dolphin_cheats_import",
            "dolphin_cheats_enabled", "dolphin_libretro_vfs_enabled", "dolphin_default_mouse_bindings_enabled", "dolphin_save_load_settings",
            "dolphin_wiimote_continuous_scanning", "dolphin_bluetooth_passthrough", "dolphin_wiimote_default_device", "dolphin_ir_mode",
            "dolphin_ir_passthrough", "dolphin_enable_gamecube_mic", "dolphin_hotkey_activate_microphone", "dolphin_wii_logi_microphone_enable",
            "dolphin_mods_enabled", "dolphin_load_custom_textures", "dolphin_cache_custom_textures", "dolphin_enhance_hdr_output",
            "dolphin_call_back_audio_method", "dolphin_disc_based_games_boot_to_wii_menu",
            // N64: other renderers, which aren't built in
            "parallel-n64-gfxplugin", "parallel-n64-rspplugin", "parallel-n64-glide64-API", "parallel-n64-upscaling", "parallel-n64-dithering",
            "parallel-n64-alt-map", "parallel-n64-64dd-hardware", "parallel-n64-boot-device", "parallel-n64-sdcard",
            "parallel-n64-pak2", "parallel-n64-pak3", "parallel-n64-pak4",
            // Game Boy
            "mgba_sgb_borders", "gpsp_serial", "gpsp_turbo_period", "sameboy_border", "sameboy_link", "sameboy_screen_layout", "sameboy_audio_output",
            // The others: the menu's own, light guns, and buttons that aren't there
            "nestopia_zapper_device", "nestopia_show_crosshair", "nestopia_show_advanced_av_settings", "nestopia_turbo_pulse",
            "fceumm_show_adv_system_options", "fceumm_show_adv_sound_options", "fceumm_show_crosshair", "fceumm_mouse_sensitivity",
            "bsnes_sgb_bios", "bsnes_hide_sgb_border", "vb_right_analog_to_digital", "vb_vr",
            "pokemini_video_scale", "pokemini_lcdfilter", "pokemini_turbo_period"
        )
        private val HIDDEN_STARTS = listOf(
            "melonds_screen_layout", "melonds_secondary_screen", "melonds_joystick_cursor", "melonds_dsi_sdcard", "dolphin_log_", "dolphin_dsu_", "dolphin_wiispeak",
            "parallel-n64-gliden64", "parallel-n64-gln64", "parallel-n64-rice", "parallel-n64-angrylion", "parallel-n64-parallel-rdp",
            "parallel-n64-aleck64", "parallel-n64-mouse", "sameboy_model_", "sameboy_auto_sgb_model_", "sameboy_mono_palette_",
            "sameboy_color_correction_mode_", "sameboy_light_temperature_", "sameboy_high_pass_filter_mode_", "sameboy_audio_interference_",
            "sameboy_rumble_", "nestopia_arkanoid", "fceumm_zapper", "fceumm_arkanoid", "fceumm_turbo", "bsnes_touchscreen_lightgun"
        )
    }
}
