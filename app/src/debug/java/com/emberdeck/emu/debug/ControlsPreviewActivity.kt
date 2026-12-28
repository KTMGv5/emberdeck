package com.emberdeck.emu.debug

import android.graphics.Bitmap
import android.graphics.Color
import android.os.Bundle
import androidx.appcompat.app.AppCompatActivity
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import com.emberdeck.emu.model.ConsoleSystem
import com.emberdeck.emu.model.Skin
import com.emberdeck.emu.model.WiiController
import com.emberdeck.emu.ui.VirtualControllerView

class ControlsPreviewActivity : AppCompatActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val view = VirtualControllerView(this)
        view.setBackgroundColor(Color.rgb(12, 14, 20))
        view.skin = Skin.fromId(intent.getStringExtra("skin"))
        val system = ConsoleSystem.fromId(intent.getStringExtra("system")) ?: ConsoleSystem.GBA
        view.setPicture(intent.getFloatExtra("aspect", system.pictureAspect), intent.getIntExtra("top", 200), 0, 0)
        view.demoPicture = Bitmap.createBitmap(2, 2, Bitmap.Config.ARGB_8888).apply { eraseColor(Color.rgb(96, 150, 120)) }
        view.configureForSystem(
            system,
            WiiController.fromId(intent.getStringExtra("wii")) ?: WiiController.NUNCHUK,
            ab = intent.getBooleanExtra("ab", true)
        )
        setContentView(view)
        WindowCompat.setDecorFitsSystemWindows(window, false)
        WindowCompat.getInsetsController(window, view).hide(WindowInsetsCompat.Type.systemBars())
    }
}
