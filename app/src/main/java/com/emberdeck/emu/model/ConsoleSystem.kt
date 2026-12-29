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
    N64(
        id = "n64",
        displayName = "64-bit console (N64)",
        shortName = "N64",
        extensions = listOf("z64", "n64", "v64"),
        cores = listOf(
            CoreSpec("parallel_n64", "ParaLLEl N64", supportsHwGl = true, note = "3D with Glide64")
        ),
        defaultHwGl = true,
        hasTouchPointer = false,
        hasAnalogStick = true,
        accentColorHex = 0xFF00897B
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
    ),
    VB(
        id = "vb",
        displayName = "3D table console (Virtual Boy)",
        shortName = "Virtual Boy",
        extensions = listOf("vb", "vboy"),
        cores = listOf(CoreSpec("beetle_vb", "Beetle VB", note = "Accurate")),
        defaultHwGl = false,
        hasTouchPointer = false,
        hasAnalogStick = false,
        accentColorHex = 0xFFC62828
    ),
    MINI(
        id = "pokemini",
        displayName = "Tiny handheld (Pokémon Mini)",
        shortName = "Pokémon Mini",
        extensions = listOf("min"),
        cores = listOf(CoreSpec("pokemini", "PokeMini", note = "Needs no BIOS")),
        defaultHwGl = false,
        hasTouchPointer = false,
        hasAnalogStick = false,
        accentColorHex = 0xFFF9A825
    ),
    GW(
        id = "gw",
        displayName = "LCD handhelds (Game & Watch)",
        shortName = "Game & Watch",
        extensions = listOf("mgw"),
        cores = listOf(CoreSpec("gw", "GW", note = "Plays simulators in MGW files")),
        defaultHwGl = false,
        hasTouchPointer = true, // the buttons in the picture work
        hasAnalogStick = false,
        accentColorHex = 0xFF8D6E63
    );

    /** The cores of N64, Wii and Game & Watch give the buttons called A and B here another meaning. */
    val hasAb: Boolean get() = this != WII && this != N64 && this != GW

    /** Game & Watch simulators can't be stopped and put back in the middle of a game. */
    val hasStates: Boolean get() = this != GW

    val defaultCore: CoreSpec get() = cores.first()

    /** Whether leaving a game can keep where it is. States of 3DS and Wii games can take over 100 MB. */
    val resumes: Boolean get() = hasStates && this != N3DS && this != WII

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

    /** For the consoles that fold. */
    val fold: Fold?
        get() = when (this) {
            NDS -> Fold.DS
            N3DS -> Fold.N3DS
            else -> null
        }

    /** The shape of the picture until the game says so itself. */
    val pictureAspect: Float
        get() = when (this) {
            GBC -> 10f / 9
            GBA -> 3f / 2
            NDS, N3DS -> fold!!.aspect
            VB -> 12f / 7
            MINI -> 3f / 2
            else -> 4f / 3
        }

    /** The core option for how finely 3D is drawn, and its starting value. */
    val detailOption: Pair<String, Int>?
        get() = when (this) {
            NDS -> "melonds_opengl_resolution" to 3
            N3DS -> "citra_resolution_factor" to 3
            WII -> "dolphin_efb_scale" to 2
            N64 -> "parallel-n64-screensize" to 3
            else -> null
        }

    /** How many times the original the player can choose. 6× is too slow for DS games even on a Snapdragon 8 Elite. */
    val details: List<Int> get() = if (this == N3DS) listOf(1, 2, 3, 4, 6) else listOf(1, 2, 3, 4)

    /** What the core calls it. */
    fun detailValue(detail: Int): String = if (this == N64) "${320 * detail}x${240 * detail}" else "$detail"

    companion object {
        fun detailName(detail: Int) = if (detail == 1) "Original" else "${detail}×"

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
