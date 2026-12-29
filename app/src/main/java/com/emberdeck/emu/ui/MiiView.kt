package com.emberdeck.emu.ui

import android.content.Context
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Path
import android.view.View
import com.emberdeck.emu.model.Mii
import com.emberdeck.emu.model.MiiArt

/** Draws a [Mii], as large as fits. Without [body] the head takes all the room. */
class MiiView(context: Context, private val body: Boolean) : View(context) {
    private val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        strokeCap = Paint.Cap.ROUND
        strokeJoin = Paint.Join.ROUND
    }
    private var shapes: List<Triple<Path, Int, Float>> = emptyList()

    fun show(mii: Mii) {
        shapes = MiiArt.draw(mii).map { shape ->
            val path = Path()
            for (i in shape.points.indices step 2) {
                if (i == 0) path.moveTo(shape.points[0], shape.points[1]) else path.lineTo(shape.points[i], shape.points[i + 1])
            }
            if (shape.width == 0f) path.close()
            Triple(path, shape.color, shape.width)
        }
        invalidate()
    }

    override fun onDraw(canvas: Canvas) {
        val high = (if (body) MiiArt.HEIGHT else MiiArt.HEAD) + ABOVE
        val scale = minOf(width / MiiArt.WIDTH, height / high)
        canvas.clipRect(0, 0, width, height)
        canvas.translate((width - MiiArt.WIDTH * scale) / 2, (height - high * scale) / 2)
        canvas.scale(scale, scale)
        canvas.translate(0f, ABOVE)
        for ((path, color, line) in shapes) {
            paint.color = color
            paint.style = if (line == 0f) Paint.Style.FILL else Paint.Style.STROKE
            paint.strokeWidth = line
            canvas.drawPath(path, paint)
        }
    }

    private companion object {
        /** Room for hair that stands up. */
        const val ABOVE = 8f
    }
}
