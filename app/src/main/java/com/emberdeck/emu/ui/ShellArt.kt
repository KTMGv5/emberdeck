package com.emberdeck.emu.ui

import android.graphics.Bitmap
import android.graphics.BitmapShader
import android.graphics.BlurMaskFilter
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RadialGradient
import android.graphics.RectF
import android.graphics.Shader
import com.emberdeck.emu.model.Skin
import kotlin.math.max
import kotlin.math.sin
import kotlin.random.Random

/** The console body behind the touch controls: what it is made of, and its edge along the picture. */
object ShellArt {
    private fun paint() = Paint(Paint.ANTI_ALIAS_FLAG or Paint.DITHER_FLAG)
    private fun white(a: Float) = Color.argb((a * 255).toInt(), 255, 255, 255)
    private fun black(a: Float) = Color.argb((a * 255).toInt(), 0, 0, 0)
    private fun Int.alpha(a: Float) = this and 0xFFFFFF or ((a * 255).toInt() shl 24)
    private fun lighter(c: Int, t: Float) = ControlArt.mix(c, Color.WHITE, t)
    private fun darker(c: Int, t: Float) = ControlArt.mix(c, Color.BLACK, t)

    /**
     * The part [part] of a [w] x [h] device, as a bitmap of that size. Patterns run on from one
     * part to the next. [unit] is the size of the controls and [corner] rounds the top.
     */
    fun render(skin: Skin, color: Int, w: Int, h: Int, part: RectF, unit: Float, corner: Float, line: Float): Bitmap {
        val bmp = Bitmap.createBitmap(part.width().toInt().coerceAtLeast(1), part.height().toInt().coerceAtLeast(1), Bitmap.Config.ARGB_8888)
        val upright = h > w
        val body = Path()
        if (upright) body.addRoundRect(RectF(part.left, part.top, part.right, part.bottom + corner * 2), corner, corner, Path.Direction.CW)
        else body.addRect(part, Path.Direction.CW)
        val all = if (upright) part else RectF(0f, 0f, w.toFloat(), h.toFloat())
        Canvas(bmp).apply {
            translate(-part.left, -part.top)
            // Fill the shape first: clipping alone leaves a jagged curve
            drawPath(body, paint().apply { this.color = color })
            save()
            clipPath(body)
            material(skin, color, all, part, unit, upright)
            light(all, upright)
            if (upright) {
                drawPath(body, paint().apply {
                    style = Paint.Style.STROKE
                    strokeWidth = line * 5f
                    shader = LinearGradient(0f, part.top, 0f, part.top + corner * 1.6f, white(edge(skin)), Color.TRANSPARENT, Shader.TileMode.CLAMP)
                })
            } else {
                innerEdge(part, onLeft = part.left <= 0f, line, edge(skin))
            }
            restore()
        }
        return bmp
    }

    private fun edge(skin: Skin) = when (skin) {
        Skin.CARBON, Skin.GALAXY, Skin.NEON -> 0.30f
        else -> 0.55f
    }

    private fun Canvas.light(all: RectF, upright: Boolean) {
        val x = all.centerX()
        drawRect(all, paint().apply {
            shader = LinearGradient(0f, all.top, 0f, all.bottom, intArrayOf(white(0.10f), Color.TRANSPARENT, black(0.18f)), null, Shader.TileMode.CLAMP)
        })
        drawRect(all, paint().apply {
            shader = RadialGradient(x, all.top, all.width() * (if (upright) 0.85f else 0.6f), white(0.13f), Color.TRANSPARENT, Shader.TileMode.CLAMP)
        })
    }

    /** A dark seam where the body meets the picture, and the light catching the edge beside it. */
    private fun Canvas.innerEdge(part: RectF, onLeft: Boolean, line: Float, strength: Float) {
        val x = if (onLeft) part.right else part.left
        val inwards = if (onLeft) -1f else 1f
        fun strip(from: Float, to: Float, shader: Shader) =
            drawRect(minOf(x + inwards * from, x + inwards * to), part.top, maxOf(x + inwards * from, x + inwards * to), part.bottom, paint().apply { this.shader = shader })
        fun fade(from: Float, to: Float, a: Int, b: Int) = LinearGradient(x + inwards * from, 0f, x + inwards * to, 0f, a, b, Shader.TileMode.CLAMP)
        strip(0f, line * 16, fade(0f, line * 16, black(0.34f), Color.TRANSPARENT))
        strip(line * 2.5f, line * 4.5f, fade(line * 2.5f, line * 4.5f, white(strength), white(strength * 0.3f)))
        strip(0f, line * 2.5f, fade(0f, line * 2.5f, black(0.95f), black(0.75f)))
    }

    private fun Canvas.material(skin: Skin, color: Int, all: RectF, part: RectF, unit: Float, upright: Boolean) {
        when (skin) {
            Skin.CONSOLE, Skin.CUSTOM -> Unit
            Skin.CLEAR -> insides(color, all, unit, upright)
            Skin.GOLD -> gold(color, all, part, unit)
            Skin.CARBON -> weave(all, unit)
            Skin.NEON -> grid(all, unit, upright)
            Skin.GALAXY -> stars(all, unit)
            Skin.WALNUT -> wood(color, all, unit)
        }
    }

    /** A circuit board, seen through tinted plastic. */
    private fun Canvas.insides(color: Int, all: RectF, unit: Float, upright: Boolean) {
        val rnd = Random(7)
        val board = ControlArt.mix(Color.rgb(8, 46, 40), color, 0.30f)
        drawRect(all, paint().apply { this.color = board })
        val trace = paint().apply {
            style = Paint.Style.STROKE
            strokeWidth = unit * 0.035f
            strokeJoin = Paint.Join.ROUND
            this.color = lighter(board, 0.42f)
        }
        val via = paint().apply { this.color = Color.rgb(226, 190, 104) }
        val hole = paint().apply { this.color = darker(board, 0.55f) }
        val step = unit * 0.15f
        // Bundles of tracks that turn by 45 degrees, as on a real board
        repeat((all.width() * all.height() / (unit * unit) * 0.42f).toInt()) {
            var x = all.left + rnd.nextInt((all.width() / step).toInt()) * step
            var y = all.top + rnd.nextInt((all.height() / step).toInt()) * step
            val lanes = 2 + rnd.nextInt(4)
            val across = rnd.nextBoolean()
            val turn = if (rnd.nextBoolean()) 1f else -1f
            val a = unit * (0.5f + rnd.nextFloat() * 1.4f)
            val b = unit * (0.3f + rnd.nextFloat() * 0.6f)
            val c = unit * (0.4f + rnd.nextFloat() * 1.2f)
            repeat(lanes) {
                val p = Path()
                p.moveTo(x, y)
                val (ex, ey) = if (across) {
                    p.rLineTo(a, 0f); p.rLineTo(b, b * turn); p.rLineTo(c, 0f)
                    x + a + b + c to y + b * turn
                } else {
                    p.rLineTo(0f, a); p.rLineTo(b * turn, b); p.rLineTo(0f, c)
                    x + b * turn to y + a + b + c
                }
                drawPath(p, trace)
                for ((vx, vy) in listOf(x to y, ex to ey)) {
                    drawCircle(vx, vy, unit * 0.05f, via)
                    drawCircle(vx, vy, unit * 0.022f, hole)
                }
                if (across) y += step else x += step
            }
        }
        val pin = paint().apply { this.color = Color.rgb(196, 200, 206) }
        val mark = paint().apply { this.color = white(0.55f); textAlign = Paint.Align.CENTER; textSize = unit * 0.17f; letterSpacing = 0.1f }
        fun chip(cx: Float, cy: Float, hw: Float, hh: Float, name: String) {
            var px = cx - hw + unit * 0.1f
            while (px < cx + hw - unit * 0.05f) {
                drawRect(px, cy - hh - unit * 0.09f, px + unit * 0.06f, cy + hh + unit * 0.09f, pin)
                px += unit * 0.13f
            }
            drawRoundRect(RectF(cx - hw, cy - hh, cx + hw, cy + hh), unit * 0.05f, unit * 0.05f, paint().apply {
                shader = LinearGradient(0f, cy - hh, 0f, cy + hh, Color.rgb(52, 54, 60), Color.rgb(22, 23, 27), Shader.TileMode.CLAMP)
            })
            drawCircle(cx - hw + unit * 0.12f, cy + hh - unit * 0.12f, unit * 0.04f, paint().apply { this.color = black(0.6f) })
            if (name.isNotEmpty()) drawText(name, cx, cy + unit * 0.06f, mark)
        }
        fun can(cx: Float, cy: Float, r: Float) {
            drawCircle(cx, cy, r, paint().apply { shader = LinearGradient(cx - r, cy - r, cx + r, cy + r, Color.rgb(224, 227, 232), Color.rgb(120, 125, 134), Shader.TileMode.CLAMP) })
            drawArc(RectF(cx - r, cy - r, cx + r, cy + r), 200f, 110f, false, paint().apply { this.color = Color.rgb(40, 48, 84) })
        }
        if (upright) {
            chip(all.centerX(), all.top + all.height() * 0.30f, unit * 0.85f, unit * 0.55f, "EMBERDECK")
            chip(all.centerX(), all.top + all.height() * 0.62f, unit * 0.55f, unit * 0.30f, "RAM")
            can(all.left + all.width() * 0.10f, all.top + all.height() * 0.80f, unit * 0.24f)
            can(all.left + all.width() * 0.19f, all.top + all.height() * 0.83f, unit * 0.18f)
        } else {
            for (x in listOf(all.width() * 0.07f, all.width() * 0.93f)) {
                chip(x, all.height() * 0.255f, unit * 0.72f, unit * 0.32f, if (x < all.centerX()) "EMBERDECK" else "RAM")
                can(x, all.height() * 0.84f, unit * 0.2f)
            }
        }
        // The plastic itself: dark colors still have to let the light through
        drawRect(all, paint().apply { this.color = color.alpha(0.56f) })
        drawRect(all, paint().apply {
            shader = LinearGradient(all.left, all.top, all.left + all.width() * 0.75f, all.top + all.width() * 0.45f,
                intArrayOf(white(0.20f), white(0.02f), white(0.10f), Color.TRANSPARENT), floatArrayOf(0f, 0.38f, 0.40f, 1f), Shader.TileMode.CLAMP)
        })
    }

    private fun Canvas.gold(color: Int, all: RectF, part: RectF, unit: Float) {
        val dark = darker(color, 0.34f)
        val pale = Color.rgb(255, 236, 170)
        drawRect(all, paint().apply {
            shader = LinearGradient(all.left, all.top, all.right, all.bottom,
                intArrayOf(dark, color, pale, color, dark, color, pale, color),
                floatArrayOf(0f, 0.14f, 0.27f, 0.42f, 0.60f, 0.74f, 0.86f, 1f), Shader.TileMode.CLAMP)
        })
        // Brushed: fine scratches in one direction
        val rnd = Random(3)
        val p = paint().apply { strokeWidth = max(1f, unit * 0.011f) }
        var y = part.top
        while (y < part.bottom) {
            p.color = if (rnd.nextBoolean()) white(rnd.nextFloat() * 0.17f) else black(rnd.nextFloat() * 0.13f)
            val x = part.left + rnd.nextFloat() * part.width() * 0.5f - part.width() * 0.25f
            drawLine(x, y, x + part.width() * (0.5f + rnd.nextFloat()), y, p)
            y += p.strokeWidth
        }
    }

    private fun Canvas.weave(all: RectF, unit: Float) {
        val s = max(4, (unit * 0.13f).toInt())
        val tile = Bitmap.createBitmap(s * 4, s * 4, Bitmap.Config.ARGB_8888)
        val up = intArrayOf(Color.rgb(24, 25, 29), Color.rgb(66, 69, 77), Color.rgb(24, 25, 29))
        val flat = intArrayOf(Color.rgb(15, 16, 18), Color.rgb(35, 37, 42), Color.rgb(15, 16, 18))
        Canvas(tile).apply {
            for (i in 0..3) for (j in 0..3) {
                val x = i * s.toFloat()
                val y = j * s.toFloat()
                // Two over, two under, moved by one in each row: a twill
                val over = (i + j) % 4 < 2
                drawRect(x, y, x + s, y + s, Paint().apply {
                    shader = if (over) LinearGradient(x, 0f, x + s, 0f, up, null, Shader.TileMode.CLAMP)
                    else LinearGradient(0f, y, 0f, y + s, flat, null, Shader.TileMode.CLAMP)
                })
            }
        }
        drawRect(all, paint().apply { shader = BitmapShader(tile, Shader.TileMode.REPEAT, Shader.TileMode.REPEAT) })
        // Clear coat
        drawRect(all, paint().apply {
            shader = LinearGradient(all.left, all.top, all.right, all.bottom,
                intArrayOf(white(0.20f), Color.TRANSPARENT, white(0.10f), black(0.25f)), floatArrayOf(0f, 0.35f, 0.62f, 1f), Shader.TileMode.CLAMP)
        })
    }

    private fun Canvas.grid(all: RectF, unit: Float, upright: Boolean) {
        val cx = all.centerX()
        val horizon = if (upright) all.top - unit * 0.6f else all.centerY()
        val pink = Color.rgb(255, 61, 154)
        drawRect(all, paint().apply {
            shader = LinearGradient(0f, all.top, 0f, all.bottom, intArrayOf(Color.rgb(42, 12, 74), Color.rgb(18, 8, 38), Color.rgb(62, 10, 66)), null, Shader.TileMode.CLAMP)
        })
        val glow = paint().apply {
            style = Paint.Style.STROKE
            strokeWidth = unit * 0.09f
            color = pink.alpha(0.20f)
            maskFilter = BlurMaskFilter(unit * 0.07f, BlurMaskFilter.Blur.NORMAL)
        }
        val sharp = paint().apply { style = Paint.Style.STROKE; strokeWidth = max(1f, unit * 0.018f); color = pink.alpha(0.62f) }
        val lines = Path()
        val far = all.width() + all.height()
        for (i in -14..14) {
            lines.moveTo(cx + i * unit * 0.22f, horizon)
            lines.lineTo(cx + i * unit * 0.22f + i * far * 0.16f, horizon + far)
            if (!upright) {
                lines.moveTo(cx + i * unit * 0.22f, horizon)
                lines.lineTo(cx + i * unit * 0.22f + i * far * 0.16f, horizon - far)
            }
        }
        var d = unit * 0.32f
        while (horizon + d < all.bottom + unit) {
            lines.moveTo(all.left, horizon + d); lines.lineTo(all.right, horizon + d)
            if (!upright) { lines.moveTo(all.left, horizon - d); lines.lineTo(all.right, horizon - d) }
            d *= 1.32f
        }
        drawPath(lines, glow)
        drawPath(lines, sharp)
    }

    private fun Canvas.stars(all: RectF, unit: Float) {
        val rnd = Random(21)
        drawRect(all, paint().apply {
            shader = LinearGradient(all.left, all.top, all.right, all.bottom, intArrayOf(Color.rgb(30, 18, 78), Color.rgb(10, 8, 34), Color.rgb(16, 26, 72)), null, Shader.TileMode.CLAMP)
        })
        val clouds = listOf(Color.rgb(214, 70, 178), Color.rgb(70, 96, 240), Color.rgb(36, 178, 196), Color.rgb(150, 70, 230))
        val size = max(all.width(), all.height())
        repeat(9) {
            val x = all.left + rnd.nextFloat() * all.width()
            val y = all.top + rnd.nextFloat() * all.height()
            val r = size * (0.14f + rnd.nextFloat() * 0.18f)
            drawCircle(x, y, r, paint().apply { shader = RadialGradient(x, y, r, clouds[it % clouds.size].alpha(0.42f), Color.TRANSPARENT, Shader.TileMode.CLAMP) })
        }
        val p = paint()
        repeat((all.width() * all.height() / (unit * unit) * 3.2f).toInt()) {
            p.color = white(0.25f + rnd.nextFloat() * 0.7f)
            drawCircle(all.left + rnd.nextFloat() * all.width(), all.top + rnd.nextFloat() * all.height(), unit * (0.006f + rnd.nextFloat() * rnd.nextFloat() * 0.024f), p)
        }
        repeat(14) {
            val x = all.left + rnd.nextFloat() * all.width()
            val y = all.top + rnd.nextFloat() * all.height()
            val r = unit * (0.08f + rnd.nextFloat() * 0.12f)
            drawCircle(x, y, r * 1.4f, paint().apply { shader = RadialGradient(x, y, r * 1.4f, white(0.45f), Color.TRANSPARENT, Shader.TileMode.CLAMP) })
            drawPath(Path().apply {
                moveTo(x, y - r); quadTo(x, y, x + r, y); quadTo(x, y, x, y + r); quadTo(x, y, x - r, y); quadTo(x, y, x, y - r); close()
            }, paint().apply { color = Color.WHITE })
        }
    }

    private fun Canvas.wood(color: Int, all: RectF, unit: Float) {
        val rnd = Random(12)
        val plank = unit * 2.3f
        var top = all.top
        while (top < all.bottom) {
            val tone = if (rnd.nextBoolean()) lighter(color, rnd.nextFloat() * 0.09f) else darker(color, rnd.nextFloat() * 0.16f)
            save()
            clipRect(all.left, top, all.right, top + plank)
            drawColor(tone)
            // The grain bends around a knot
            val knot = all.left + rnd.nextFloat() * all.width()
            val bend = unit * (0.15f + rnd.nextFloat() * 0.35f)
            val phase = rnd.nextFloat() * 6f
            val p = paint().apply { style = Paint.Style.STROKE }
            var y = top - unit * 0.5f
            while (y < top + plank + unit * 0.5f) {
                p.strokeWidth = unit * (0.008f + rnd.nextFloat() * 0.03f)
                p.color = if (rnd.nextInt(5) == 0) Color.rgb(214, 150, 92).alpha(0.22f) else Color.rgb(38, 18, 7).alpha(0.14f + rnd.nextFloat() * 0.30f)
                val from = (y - top - plank / 2) / plank
                val path = Path()
                var x = all.left
                while (x <= all.right + unit * 0.4f) {
                    val near = 1f / (1f + (x - knot) * (x - knot) / (unit * unit * 1.6f))
                    val at = y + sin(x / unit * 0.55f + phase) * unit * 0.07f + near * bend * (if (from < 0) -1f else 1f)
                    if (x == all.left) path.moveTo(x, at) else path.lineTo(x, at)
                    x += unit * 0.25f
                }
                drawPath(path, p)
                y += unit * (0.035f + rnd.nextFloat() * 0.06f)
            }
            restore()
            drawRect(all.left, top, all.right, top + unit * 0.035f, paint().apply { this.color = black(0.55f) })
            drawRect(all.left, top + unit * 0.035f, all.right, top + unit * 0.06f, paint().apply { this.color = white(0.16f) })
            top += plank
        }
    }

    /** Slots for a speaker, pressed into the body. */
    fun Canvas.speaker(cx: Float, cy: Float, unit: Float) {
        for (i in -2..2) {
            save()
            translate(cx + i * unit * 0.21f, cy)
            rotate(24f)
            val slot = RectF(-unit * 0.045f, -unit * 0.36f, unit * 0.045f, unit * 0.36f)
            drawRoundRect(slot, unit * 0.05f, unit * 0.05f, paint().apply { color = black(0.55f) })
            drawRoundRect(slot, unit * 0.05f, unit * 0.05f, paint().apply {
                style = Paint.Style.STROKE
                strokeWidth = unit * 0.018f
                shader = LinearGradient(0f, slot.top, 0f, slot.bottom, black(0.3f), white(0.35f), Shader.TileMode.CLAMP)
            })
            restore()
        }
    }
}
