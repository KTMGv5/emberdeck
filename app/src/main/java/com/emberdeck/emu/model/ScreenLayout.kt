package com.emberdeck.emu.model

/** How the two 3DS screens are arranged. The cores spell the same choices differently. */
enum class ScreenLayout(val id: String, val label: String, private val azahar: String, private val citra: String) {
    STACKED("stacked", "Stacked", "default", "Default Top-Bottom Screen"),
    SIDE_BY_SIDE("side", "Side by side", "side_by_side", "Side by Side"),
    BIG_TOP("big_top", "Big top screen", "large_screen", "Large Screen, Small Screen");

    fun optionValue(coreId: String) = if (coreId == "citra") citra else azahar

    companion object {
        const val OPTION = "citra_layout_option"

        fun fromId(id: String?): ScreenLayout? = entries.firstOrNull { it.id == id }
    }
}
