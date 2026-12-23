package com.emberdeck.emu.debug

import android.graphics.Color
import android.os.Bundle
import androidx.appcompat.app.AppCompatActivity
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import com.emberdeck.emu.model.ConsoleSystem
import com.emberdeck.emu.model.WiiController
import com.emberdeck.emu.ui.VirtualControllerView

class ControlsPreviewActivity : AppCompatActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val view = VirtualControllerView(this)
        view.setBackgroundColor(Color.rgb(12, 14, 20))
        view.configureForSystem(
            ConsoleSystem.fromId(intent.getStringExtra("system")) ?: ConsoleSystem.GBA,
            WiiController.fromId(intent.getStringExtra("wii")) ?: WiiController.NUNCHUK
        )
        setContentView(view)
        WindowCompat.setDecorFitsSystemWindows(window, false)
        WindowCompat.getInsetsController(window, view).hide(WindowInsetsCompat.Type.systemBars())
    }
}
