package com.emberdeck.emu.model

data class CoreSpec(
    val id: String,
    val displayName: String,
    val supportsHwGl: Boolean = false,
    val supportsLink: Boolean = false,
    val note: String = ""
) {
    val fileName: String get() = "${id}_libretro_android.so"
}

enum class ConsoleSystem(
    val id: String,
    val displayName: String,
    val shortName: String,
    val extensions: List<String>,
    val cores: List<CoreSpec>,
    val defaultHwGl: Boolean,
    val hasTouchPointer: Boolean,
    val hasAnalogStick: Boolean,
    val linkModeLabel: String,
    val accentColorHex: Long
) {
    NES(
        id = "nes",
        displayName = "8-bit console (NES)",
        shortName = "NES",
        extensions = listOf("nes", "fds", "unf", "unif"),
        cores = listOf(
            CoreSpec("nestopia", "Nestopia UE", note = "Most accurate"),
            CoreSpec("fceumm", "FCEUmm", note = "Fast")
        ),
        defaultHwGl = false,
        hasTouchPointer = false,
        hasAnalogStick = false,
        linkModeLabel = "Local Netplay (Wi-Fi)",
        accentColorHex = 0xFFE53935
    ),
    SNES(
        id = "snes",
        displayName = "16-bit console (SNES)",
        shortName = "SNES",
        extensions = listOf("sfc", "smc", "fig", "swc"),
        cores = listOf(
            CoreSpec("bsnes", "bsnes", note = "Most accurate"),
            CoreSpec("snes9x", "Snes9x", note = "Fast") // not in the Play version
        ),
        defaultHwGl = false,
        hasTouchPointer = false,
        hasAnalogStick = false,
        linkModeLabel = "Local Netplay (Wi-Fi)",
        accentColorHex = 0xFF7E57C2
    ),
    GBC(
        id = "gbc",
        displayName = "8-bit handheld (GB/GBC)",
        shortName = "GBC",
        extensions = listOf("gb", "gbc", "sgb"),
        cores = listOf(
            CoreSpec("sameboy", "SameBoy", note = "Most accurate"),
            CoreSpec("mgba", "mGBA", note = "Fast"),
            CoreSpec("gambatte", "Gambatte", note = "Fast") // not in the Play version
        ),
        defaultHwGl = false,
        hasTouchPointer = false,
        hasAnalogStick = false,
        linkModeLabel = "Link Cable (Wi-Fi / BT)",
        accentColorHex = 0xFF43A047
    ),
    GBA(
        id = "gba",
        displayName = "32-bit handheld (GBA)",
        shortName = "GBA",
        extensions = listOf("gba"),
        cores = listOf(
            CoreSpec("mgba", "mGBA", note = "Best compatibility"),
            CoreSpec("gpsp", "gpSP", supportsLink = true, note = "Fast + Wireless Link / Trade")
        ),
        defaultHwGl = false,
        hasTouchPointer = false,
        hasAnalogStick = false,
        linkModeLabel = "GBA Local Link (Wi-Fi / BT)",
        accentColorHex = 0xFF5C6BC0
    ),
    NDS(
        id = "nds",
        displayName = "Dual-screen handheld (NDS)",
        shortName = "NDS",
        extensions = listOf("nds", "dsi", "ids"),
        cores = listOf(
            CoreSpec("melondsds", "melonDS DS", supportsHwGl = true, supportsLink = true, note = "Accurate, with local trade")
        ),
        defaultHwGl = true,
        hasTouchPointer = true,
        hasAnalogStick = false,
        linkModeLabel = "DS Local Trade (BT / Wi-Fi)",
        accentColorHex = 0xFF00ACC1
    ),
    N3DS(
        id = "3ds",
        displayName = "3D handheld (3DS)",
        shortName = "3DS",
        extensions = listOf("3ds", "3dsx", "cia", "cci", "cxi", "app"),
        cores = listOf(
            CoreSpec("azahar", "Azahar", supportsHwGl = true, supportsLink = true, note = "Actively developed Citra successor"),
            CoreSpec("citra", "Citra", supportsHwGl = true, supportsLink = true, note = "OpenGL ES 3.0 HW 3D")
        ),
        defaultHwGl = true,
        hasTouchPointer = true,
        hasAnalogStick = true,
        linkModeLabel = "3DS Local Room (Wi-Fi / BT)",
        accentColorHex = 0xFFD81B60
    ),
    WII(
        id = "wii",
        displayName = "Motion console (Wii/GC)",
        shortName = "Wii",
        extensions = listOf("wbfs", "rvz", "iso", "gcz", "wia", "wad", "dol", "elf"),
        cores = listOf(
            CoreSpec("dolphin", "Dolphin", supportsHwGl = true, note = "OpenGL ES 3.0 HW 3D")
        ),
        defaultHwGl = true,
        hasTouchPointer = true,
        hasAnalogStick = true,
        linkModeLabel = "Wi-Fi LAN (Core Support)",
        accentColorHex = 0xFF1E88E5
    );

    val defaultCore: CoreSpec get() = cores.first()

    /** The first core each system had. Its save states carry no core name. */
    val originalCoreId: String
        get() = when (this) {
            NES -> "fceumm"
            SNES -> "snes9x"
            GBC -> "gambatte"
            GBA -> "gpsp"
            N3DS -> "citra"
            else -> defaultCore.id
        }

    /** Core options that switch between vivid colours and those of the handheld's own screen. */
    fun colorOptions(realScreen: Boolean): List<Pair<String, String>> = when (this) {
        GBC -> listOf(
            "sameboy_color_correction_mode" to if (realScreen) "emulate hardware" else "off",
            "gambatte_gbc_color_correction" to if (realScreen) "GBC only" else "disabled",
            "mgba_color_correction" to if (realScreen) "GBC" else "OFF"
        )
        GBA -> listOf(
            "mgba_color_correction" to if (realScreen) "GBA" else "OFF",
            "gpsp_color_correction" to if (realScreen) "enabled" else "disabled"
        )
        else -> emptyList()
    }

    /** The shape of the picture until the game says so itself. */
    val pictureAspect: Float
        get() = when (this) {
            GBC -> 10f / 9
            GBA -> 3f / 2
            NDS -> 2f / 3
            N3DS -> 5f / 6
            else -> 4f / 3
        }

    /** The core option for how finely 3D is drawn, and its starting value. */
    val detailOption: Pair<String, Int>?
        get() = when (this) {
            NDS -> "melonds_opengl_resolution" to 3
            N3DS -> "citra_resolution_factor" to 3
            WII -> "dolphin_efb_scale" to 2
            else -> null
        }

    companion object {
        fun fromId(id: String?): ConsoleSystem? =
            entries.firstOrNull { it.id.equals(id, ignoreCase = true) }

        fun detectFromFileName(fileName: String): ConsoleSystem? {
            val ext = fileName.substringAfterLast('.', "").lowercase()
            if (ext.isEmpty()) return null
            return entries.firstOrNull { ext in it.extensions }
        }
    }
}
