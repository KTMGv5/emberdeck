package com.emberdeck.emu.ui

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.RectF
import com.emberdeck.emu.model.ConsoleSystem
import com.emberdeck.emu.model.Palette
import com.emberdeck.emu.model.Skin

/** A small picture of each skin: a piece of the body with a D-pad and two buttons on it. */
object SkinPreview {
    fun render(context: Context, skin: Skin, mine: Pair<Int, Int>, system: ConsoleSystem = ConsoleSystem.GBC): Bitmap {
        val dp = context.resources.displayMetrics.density
        val w = (104 * dp).toInt()
        val h = (78 * dp).toInt()
        // Two consoles whose colors show the skins well
        val console = if (system == ConsoleSystem.NES) Palette(rgb(0xCFCBC4), rgb(0x232326), rgb(0x2C2C30), -1, rgb(0x9E1B22))
        else Palette(rgb(0x6A4DAE), rgb(0x222126), rgb(0x2B2930), -1, rgb(0xE6DCFF))
        val look = skin.palette(console, mine)
        val unit = h * 0.27f
        // Wider than tall, but shown like an upright one: patterns are made for the whole body
        val art = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
        Canvas(art).apply {
            val tall = (w * 1.3f).toInt()
            drawBitmap(ShellArt.render(skin, look.shell, w, tall + 1, RectF(0f, 0f, w.toFloat(), tall.toFloat()), unit, 0f, 0f), 0f, 0f, null)
            fun put(b: Bitmap, x: Float, y: Float) = drawBitmap(b, x - b.width / 2f, y - b.height / 2f, null)
            put(ControlArt.dish(unit * 1.2f, 0.20f), w * 0.29f, h * 0.5f)
            put(ControlArt.dpad(unit, look.dpad, skin.finish, skin.accent), w * 0.29f, h * 0.5f)
            for ((i, label) in listOf("B", "A").withIndex()) {
                val original = if (system == ConsoleSystem.NES) rgb(0xC3262E) else rgb(0x27252D)
                val face = skin.face(original, i, mine)
                put(ControlArt.button(unit * 0.62f, unit * 0.62f, face, skin.ink(rgb(0xF3E9FF), face), label, unit * 0.58f, false, skin.finish, skin.accent),
                    w * (0.64f + i * 0.20f), h * (0.62f - i * 0.24f))
            }
        }
        return art
    }

    private fun rgb(hex: Int) = 0xFF000000.toInt() or hex
}
