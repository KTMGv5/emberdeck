package com.emberdeck.emu.ui

import android.view.View
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.updatePadding

/**
 * From Android 15 on, apps are drawn behind the system's bars, whether they like it or not. This
 * keeps what is in the view clear of them, of the camera and of the keyboard. Older versions do that
 * themselves and report nothing left to avoid.
 */
fun View.keepClearOfBars() {
    ViewCompat.setOnApplyWindowInsetsListener(this) { view, insets ->
        val bars = insets.getInsets(WindowInsetsCompat.Type.systemBars() or WindowInsetsCompat.Type.displayCutout() or WindowInsetsCompat.Type.ime())
        view.updatePadding(bars.left, bars.top, bars.right, bars.bottom)
        WindowInsetsCompat.CONSUMED
    }
}
