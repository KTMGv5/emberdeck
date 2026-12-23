package com.emberdeck.emu.ui

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.RadialGradient
import android.graphics.Rect
import android.graphics.RectF
import android.graphics.Shader
import androidx.core.content.ContextCompat
import androidx.core.graphics.get
import androidx.core.graphics.set
import com.emberdeck.emu.R
import com.emberdeck.emu.core.NativeEmulator

/** Small pictures of what each screen filter does to the running game. The real filters are in gl_renderer.cpp. */
object FilterPreview {
    private const val W = 64
    private const val H = 48
    private const val CELL = 5f

    /** A piece of the game's picture in the console's own pixels. GL thread. [scale]: how much finer the core draws. */
    fun sample(scale: Int, twoScreens: Boolean): Bitmap? {
        val data = NativeEmulator.nativeCaptureFrame() ?: return null
        val w = data[0]
        val h = data[1]
        val cutW = minOf(W * scale, w)
        val cutH = minOf(H * scale, h)
        val left = (w - cutW) / 2
        val top = ((h * if (twoScreens) 0.25f else 0.5f).toInt() - cutH / 2).coerceIn(0, h - cutH)
        val cut = Bitmap.createBitmap(data, 2 + top * w + left, w, cutW, cutH, Bitmap.Config.ARGB_8888)
        return Bitmap.createScaledBitmap(cut, W, H, true)
    }

    /** [sample], or the app's flame if the game shows only one colour just now. */
    fun orFlame(context: Context, sample: Bitmap?): Bitmap {
        if (sample != null) {
            val pixels = IntArray(W * H).also { sample.getPixels(it, 0, W, 0, 0, W, H) }
            if (pixels.any { it != pixels[0] }) return sample
        }
        return Bitmap.createBitmap(W, H, Bitmap.Config.ARGB_8888).also {
            it.eraseColor(ContextCompat.getColor(context, R.color.surface_high))
            ContextCompat.getDrawable(context, R.drawable.ic_flame)?.apply {
                setBounds(16, 3, 48, 45)
                draw(Canvas(it))
            }
        }
    }

    fun render(source: Bitmap, mode: Int): Bitmap {
        val w = W * CELL
        val h = H * CELL
        val out = Bitmap.createBitmap(w.toInt(), h.toInt(), Bitmap.Config.ARGB_8888)
        val canvas = Canvas(out)
        val picture = if (mode == NativeEmulator.SHADER_GAMEBOY) green(source) else source
        val smooth = mode == NativeEmulator.SHADER_LINEAR || mode == NativeEmulator.SHADER_CRT
        canvas.drawBitmap(picture, Rect(0, 0, W, H), RectF(0f, 0f, w, h), Paint().apply { isFilterBitmap = smooth })
        val dark = Paint().apply { color = Color.argb(115, 0, 0, 0) }
        when (mode) {
            NativeEmulator.SHADER_SCANLINES, NativeEmulator.SHADER_CRT ->
                for (y in 0 until H) canvas.drawRect(0f, y * CELL + 3, w, (y + 1) * CELL, dark)
            NativeEmulator.SHADER_LCD, NativeEmulator.SHADER_GAMEBOY -> {
                dark.alpha = 80
                for (y in 1 until H) canvas.drawRect(0f, y * CELL - 1, w, y * CELL, dark)
                for (x in 1 until W) canvas.drawRect(x * CELL - 1, 0f, x * CELL, h, dark)
            }
        }
        if (mode == NativeEmulator.SHADER_CRT) {
            val edge = RadialGradient(w / 2, h / 2, w * 0.62f, intArrayOf(0, 0, Color.argb(210, 0, 0, 0)), floatArrayOf(0f, 0.55f, 1f), Shader.TileMode.CLAMP)
            canvas.drawPaint(Paint().apply { shader = edge })
        }
        return out
    }

    private fun green(source: Bitmap): Bitmap {
        val shades = intArrayOf(0xFF0F380F.toInt(), 0xFF306130.toInt(), 0xFF8CAB0F.toInt(), 0xFF9CBD0F.toInt())
        val out = Bitmap.createBitmap(W, H, Bitmap.Config.ARGB_8888)
        for (y in 0 until H) for (x in 0 until W) {
            val c = source[x, y]
            val light = (Color.red(c) * 0.299f + Color.green(c) * 0.587f + Color.blue(c) * 0.114f) / 255
            out[x, y] = shades[(light * 3 + 0.5f).toInt().coerceIn(0, 3)]
        }
        return out
    }
}
