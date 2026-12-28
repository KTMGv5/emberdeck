package com.emberdeck.emu.ui

import android.app.Activity
import android.app.Presentation
import android.content.Context
import android.content.Intent
import android.graphics.Color
import android.hardware.display.DisplayManager
import android.os.Bundle
import android.provider.Settings
import android.view.Display
import android.view.SurfaceHolder
import android.view.SurfaceView
import android.view.ViewGroup.LayoutParams.MATCH_PARENT
import android.view.WindowManager
import android.widget.FrameLayout

/**
 * Shows only the game on a TV or monitor that Android treats as a second screen: by cable, or over
 * the air if it can do more than mirror. The phone then is the controller. A Chromecast only mirrors.
 */
class TvOutput(private val activity: Activity, private val game: EmulatorGLSurfaceView, private val onChanged: (String?) -> Unit) {
    private val manager = activity.getSystemService(DisplayManager::class.java)
    private var screen: Screen? = null

    /** What the TV calls itself, while the game is on it. */
    val name: String? get() = screen?.display?.name

    private val listener = object : DisplayManager.DisplayListener {
        override fun onDisplayAdded(id: Int) = update()
        override fun onDisplayRemoved(id: Int) = update()
        override fun onDisplayChanged(id: Int) = Unit
    }

    fun start() {
        manager.registerDisplayListener(listener, null)
        update()
    }

    fun stop() {
        manager.unregisterDisplayListener(listener)
        show(null)
    }

    private fun update() = show(manager.getDisplays(DisplayManager.DISPLAY_CATEGORY_PRESENTATION).firstOrNull())

    private fun show(display: Display?) {
        if (display?.displayId == screen?.display?.displayId) return
        screen?.dismiss()
        screen = display?.let {
            // It can be unplugged at any moment
            runCatching { Screen(activity, it).apply { show() } }.getOrNull()
        }
        onChanged(name)
    }

    private inner class Screen(context: Context, display: Display) : Presentation(context, display), SurfaceHolder.Callback {
        override fun onCreate(savedInstanceState: Bundle?) {
            super.onCreate(savedInstanceState)
            window?.addFlags(WindowManager.LayoutParams.FLAG_FULLSCREEN or WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
            setContentView(FrameLayout(context).apply {
                setBackgroundColor(Color.BLACK)
                addView(SurfaceView(context).apply { holder.addCallback(this@Screen) }, MATCH_PARENT, MATCH_PARENT)
            })
        }

        override fun surfaceCreated(holder: SurfaceHolder) = Unit
        override fun surfaceChanged(holder: SurfaceHolder, format: Int, width: Int, height: Int) = game.showOnTv(holder.surface, width, height)
        override fun surfaceDestroyed(holder: SurfaceHolder) = game.showOnTv(null, 0, 0)
    }

    companion object {
        /** Opens Android's own list of TVs to mirror the phone to. False if this phone has none. */
        fun chooseMirror(activity: Activity): Boolean =
            listOf(Settings.ACTION_CAST_SETTINGS, "android.settings.WIFI_DISPLAY_SETTINGS").any {
                runCatching { activity.startActivity(Intent(it)) }.isSuccess
            }
    }
}
