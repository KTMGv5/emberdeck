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

/** How the two DS screens are arranged. */
enum class DsLayout(val id: String, val label: String, val optionValue: String) {
    STACKED("stacked", "Stacked", "top-bottom"),
    SIDE_BY_SIDE("side", "Side by side", "left-right"),
    BIG_TOP("big_top", "Big top screen", "largescreen-top"),
    BIG_TOUCH("big_touch", "Big touch screen", "largescreen-bottom");

    companion object {
        const val OPTION = "melonds_screen_layout1"

        fun fromId(id: String?): DsLayout = entries.firstOrNull { it.id == id } ?: STACKED
    }
}
