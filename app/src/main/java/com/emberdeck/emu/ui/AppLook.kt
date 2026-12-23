package com.emberdeck.emu.ui

import android.app.Activity
import android.content.ComponentName
import android.content.Context
import android.content.pm.PackageManager
import android.graphics.Color
import androidx.annotation.AttrRes
import com.emberdeck.emu.R
import com.emberdeck.emu.core.EmuSettings
import com.google.android.material.color.MaterialColors

/** The app's own colors. */
enum class AppLook(val id: String, val label: String, val style: Int) {
    EMBER("ember", "Ember", R.style.Look_Ember),
    TIDE("tide", "Tide", R.style.Look_Tide),
    ARCADE("arcade", "Arcade", R.style.Look_Arcade),
    POCKET("pocket", "Pocket", R.style.Look_Pocket),
    BLACK("black", "Pure black", R.style.Look_Black),
    DAYLIGHT("daylight", "Daylight", R.style.Look_Daylight);

    companion object {
        fun current(context: Context) = EmuSettings(context).look.let { id -> entries.firstOrNull { it.id == id } ?: EMBER }

        /** Call before super.onCreate(). */
        fun applyTo(activity: Activity) = current(activity).also { activity.theme.applyStyle(it.style, true) }
    }
}

fun Context.lookColor(@AttrRes attr: Int) = MaterialColors.getColor(this, attr, Color.MAGENTA)

/**
 * The icons on the phone's home screen. Each is a launcher entry in the manifest, of which one is on.
 * Never remove or rename one: a player who picked it would no longer find the app.
 */
enum class AppIcon(private val entry: String, val label: String, val picture: Int) {
    EMBER("ui.MainActivity", "Ember", R.mipmap.ic_launcher),
    ICE("icon.Ice", "Blue flame", R.mipmap.ic_launcher_ice),
    GOLD("icon.Gold", "Gold", R.mipmap.ic_launcher_gold),
    NEON("icon.Neon", "Neon", R.mipmap.ic_launcher_neon),
    PIXEL("icon.Pixel", "Pixels", R.mipmap.ic_launcher_pixel),
    HANDHELD("icon.Handheld", "Handheld", R.mipmap.ic_launcher_handheld);

    private fun component(context: Context) = ComponentName(context.packageName, "com.emberdeck.emu.$entry")

    fun use(context: Context) {
        val pm = context.packageManager
        fun turn(icon: AppIcon, on: Boolean) = pm.setComponentEnabledSetting(
            icon.component(context),
            if (on) PackageManager.COMPONENT_ENABLED_STATE_ENABLED else PackageManager.COMPONENT_ENABLED_STATE_DISABLED,
            PackageManager.DONT_KILL_APP
        )
        // The new one first, so there is never a moment without any
        turn(this, true)
        for (other in entries) if (other != this) turn(other, false)
    }

    companion object {
        fun current(context: Context) = entries.firstOrNull {
            context.packageManager.getComponentEnabledSetting(it.component(context)) == PackageManager.COMPONENT_ENABLED_STATE_ENABLED
        } ?: EMBER
    }
}
