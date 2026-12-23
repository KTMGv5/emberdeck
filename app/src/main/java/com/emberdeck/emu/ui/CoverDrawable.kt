package com.emberdeck.emu.ui

import android.graphics.Canvas
import android.graphics.Color
import android.graphics.ColorFilter
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.PixelFormat
import android.graphics.Shader
import android.graphics.drawable.Drawable
import com.emberdeck.emu.library.RomEntry
import kotlin.math.min
import kotlin.random.Random

/**
 * Cover art for games that have no screenshot yet: a symmetric pixel sprite on a
 * console-coloured gradient. Seeded by the title, so each game keeps its own sprite.
 */
class CoverDrawable(rom: RomEntry) : Drawable() {
    private val hsv = FloatArray(3)
    private val seed = rom.title.hashCode()
    private val top: Int
    private val bottom: Int
    private val sprite: Int
    private val spriteLight: Int
    private val cells = IntArray(SIZE * SIZE)
    private val background = Paint()
    private val paint = Paint()

    init {
        val rnd = Random(seed)
        Color.colorToHSV(rom.system.accentColorHex.toInt(), hsv)
        val hue = (hsv[0] + rnd.nextInt(-22, 23) + 360f) % 360f
        top = Color.HSVToColor(floatArrayOf(hue, 0.72f, 0.62f))
        bottom = Color.HSVToColor(floatArrayOf((hue + 35f) % 360f, 0.85f, 0.20f))
        sprite = Color.HSVToColor(floatArrayOf((hue + 25f) % 360f, 0.35f, 0.98f))
        spriteLight = Color.HSVToColor(floatArrayOf((hue + 180f) % 360f, 0.45f, 1f))
        val half = (SIZE + 1) / 2
        for (y in 0 until SIZE) for (x in 0 until half) {
            // Denser toward the middle so sprites read as a body rather than noise
            val density = 0.30f + 0.45f * x / (half - 1)
            val v = if (rnd.nextFloat() < density) (if (rnd.nextInt(5) == 0) 2 else 1) else 0
            cells[y * SIZE + x] = v
            cells[y * SIZE + SIZE - 1 - x] = v
        }
    }

    override fun draw(canvas: Canvas) {
        val b = bounds
        if (b.isEmpty) return
        background.shader = LinearGradient(
            b.left.toFloat(), b.top.toFloat(), b.right.toFloat(), b.bottom.toFloat(),
            top, bottom, Shader.TileMode.CLAMP
        )
        canvas.drawRect(b, background)
        val cell = (min(b.width(), b.height()) * 0.62f / SIZE).toInt().coerceAtLeast(1)
        val ox = b.centerX() - cell * SIZE / 2
        val oy = b.centerY() - cell * SIZE / 2
        for (pass in 0..1) {
            val shift = if (pass == 0) cell / 2 else 0
            for (i in cells.indices) {
                if (cells[i] == 0) continue
                paint.color = when {
                    pass == 0 -> 0x55000000
                    cells[i] == 2 -> spriteLight
                    else -> sprite
                }
                val x = (ox + i % SIZE * cell + shift).toFloat()
                val y = (oy + i / SIZE * cell + shift).toFloat()
                canvas.drawRect(x, y, x + cell, y + cell, paint)
            }
        }
    }

    override fun setAlpha(alpha: Int) = Unit
    override fun setColorFilter(colorFilter: ColorFilter?) = Unit
    @Deprecated("Deprecated in Java")
    override fun getOpacity(): Int = PixelFormat.OPAQUE

    private companion object {
        const val SIZE = 9
    }
}
