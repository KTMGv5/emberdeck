package com.emberdeck.emu.model

import com.emberdeck.emu.BuildConfig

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
        accentColorHex = 0xFF7E57C2
    ),
    GBC(
        id = "gbc",
        displayName = "8-bit handheld (GB/GBC)",
        shortName = "GBC",
        extensions = listOf("gb", "gbc", "sgb"),
        cores = listOf(
            CoreSpec("sameboy", "SameBoy", supportsLink = true, note = "Most accurate, with link cable"),
            CoreSpec("mgba", "mGBA", note = "Fast"),
            CoreSpec("gambatte", "Gambatte", note = "Fast") // not in the Play version
        ),
        defaultHwGl = false,
        hasTouchPointer = false,
        hasAnalogStick = false,
        accentColorHex = 0xFF43A047
    ),
    GBA(
        id = "gba",
        displayName = "32-bit handheld (GBA)",
        shortName = "GBA",
        extensions = listOf("gba"),
        cores = listOf(
            CoreSpec("mgba", "mGBA", supportsLink = true, note = "Best compatibility, with link cable"),
            CoreSpec("gpsp", "gpSP", supportsLink = true, note = "Fast, with wireless adapter")
        ),
        defaultHwGl = false,
        hasTouchPointer = false,
        hasAnalogStick = false,
        accentColorHex = 0xFF5C6BC0
    ),
    NDS(
        id = "nds",
        displayName = "Dual-screen handheld (NDS)",
        shortName = "NDS",
        extensions = listOf("nds", "dsi", "ids"),
        cores = listOf(
            CoreSpec("melondsds", "melonDS DS", supportsHwGl = true, supportsLink = true, note = "Accurate, with local wireless")
        ),
        defaultHwGl = true,
        hasTouchPointer = true,
        hasAnalogStick = false,
        accentColorHex = 0xFF00ACC1
    ),
    N3DS(
        id = "3ds",
        displayName = "3D handheld (3DS)",
        shortName = "3DS",
        extensions = listOf("3ds", "3dsx", "cia", "cci", "cxi", "app"),
        cores = listOf(
            CoreSpec("azahar", "Azahar", supportsHwGl = true, note = "Actively developed Citra successor"),
            CoreSpec("citra", "Citra", supportsHwGl = true, note = "OpenGL ES 3.0 HW 3D")
        ),
        defaultHwGl = true,
        hasTouchPointer = true,
        hasAnalogStick = true,
        accentColorHex = 0xFFD81B60
    ),
    WII(
        id = "wii",
        displayName = if (BuildConfig.HAS_3DS_AND_WII) "Motion console (Wii/GC)" else "Disc console (GameCube)",
        shortName = if (BuildConfig.HAS_3DS_AND_WII) "Wii" else "GameCube",
        extensions = if (BuildConfig.HAS_3DS_AND_WII) listOf("wbfs", "rvz", "iso", "gcz", "wia", "wad", "dol", "elf") else listOf("rvz", "iso", "gcz", "wia"),
        cores = listOf(
            CoreSpec("dolphin", "Dolphin", supportsHwGl = true, note = "OpenGL ES 3.0 HW 3D")
        ),
        defaultHwGl = true,
        hasTouchPointer = true,
        hasAnalogStick = true,
        accentColorHex = 0xFF1E88E5
    );

    /** Dolphin's controllers have buttons that mean something else each. */
    val hasAb: Boolean get() = this != WII

    val defaultCore: CoreSpec get() = cores.first()

    /** Whether leaving a game can keep where it is. States of 3DS and Wii games can take over 100 MB. */
    val resumes: Boolean get() = this != N3DS && this != WII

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
        /** Those this version of the app plays. [WII] is also GameCube, and only that in the Play version. */
        val available: List<ConsoleSystem> = entries.filter { it != N3DS || BuildConfig.HAS_3DS_AND_WII }

        fun fromId(id: String?): ConsoleSystem? =
            entries.firstOrNull { it.id.equals(id, ignoreCase = true) }

        fun detectFromFileName(fileName: String): ConsoleSystem? {
            val ext = fileName.substringAfterLast('.', "").lowercase()
            if (ext.isEmpty()) return null
            return available.firstOrNull { ext in it.extensions }
        }
    }
}
