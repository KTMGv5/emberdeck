package com.emberdeck.emu.ui

import android.graphics.Bitmap
import android.graphics.BlurMaskFilter
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RadialGradient
import android.graphics.RectF
import android.graphics.Shader
import android.graphics.Typeface
import com.emberdeck.emu.model.Finish
import kotlin.math.ceil
import kotlin.math.cos
import kotlin.math.min
import kotlin.math.sin

/**
 * Draws the moulded plastic look of the controls. Everything is rendered once per layout into
 * bitmaps at the screen's own resolution, so blurs and gradients cost nothing while playing.
 */
object ControlArt {
    /** Bitmaps reach this far past the control (times its smaller half-size) to fit the shadow. */
    private const val MARGIN = 0.42f

    private fun paint() = Paint(Paint.ANTI_ALIAS_FLAG or Paint.DITHER_FLAG)

    fun mix(a: Int, b: Int, t: Float) = Color.argb(
        (Color.alpha(a) + (Color.alpha(b) - Color.alpha(a)) * t).toInt(),
        (Color.red(a) + (Color.red(b) - Color.red(a)) * t).toInt(),
        (Color.green(a) + (Color.green(b) - Color.green(a)) * t).toInt(),
        (Color.blue(a) + (Color.blue(b) - Color.blue(a)) * t).toInt()
    )

    private fun lighter(c: Int, t: Float) = mix(c, Color.WHITE, t)
    private fun darker(c: Int, t: Float) = mix(c, Color.BLACK, t)
    private fun white(a: Float) = Color.argb((a * 255).toInt(), 255, 255, 255)
    private fun black(a: Float) = Color.argb((a * 255).toInt(), 0, 0, 0)

    private fun vertical(top: Float, bottom: Float, vararg colors: Int) =
        LinearGradient(0f, top, 0f, bottom, colors, null, Shader.TileMode.CLAMP)

    private fun bitmap(halfW: Float, halfH: Float, draw: Canvas.() -> Unit): Bitmap {
        val w = ceil(halfW * 2).toInt().coerceAtLeast(2)
        val h = ceil(halfH * 2).toInt().coerceAtLeast(2)
        val bmp = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
        Canvas(bmp).apply {
            translate(w / 2f, h / 2f)
            draw()
        }
        return bmp
    }

    /** A sunken seat in the shell around a control. */
    private fun Canvas.well(shape: Path, bounds: RectF, size: Float) {
        drawPath(shape, paint().apply { shader = vertical(bounds.top, bounds.bottom, black(0.42f), black(0.16f)) })
        drawPath(shape, paint().apply {
            style = Paint.Style.STROKE
            strokeWidth = size * 0.035f
            shader = vertical(bounds.top, bounds.bottom, black(0.30f), Color.TRANSPARENT, white(0.38f))
        })
    }

    private fun Canvas.shadow(shape: Path, size: Float) {
        save()
        translate(0f, size * 0.13f)
        drawPath(shape, paint().apply {
            color = black(0.50f)
            maskFilter = BlurMaskFilter(size * 0.13f, BlurMaskFilter.Blur.NORMAL)
        })
        restore()
    }

    /** The bright top edge and dark bottom edge of a moulded part. */
    private fun Canvas.bevel(shape: Path, bounds: RectF, size: Float, strength: Float) {
        save()
        clipPath(shape)
        drawPath(shape, paint().apply {
            style = Paint.Style.STROKE
            strokeWidth = size * 0.11f
            shader = vertical(bounds.top, bounds.bottom, white(0.62f * strength), white(0.06f * strength), black(0.30f))
        })
        restore()
    }

    /** Clear tinted plastic: light gathers at the bottom and shines off the top. */
    private fun Canvas.jelly(shape: Path, b: RectF, color: Int, pressed: Boolean) {
        val c = if (pressed) darker(color, 0.25f) else color
        drawPath(shape, paint().apply { shader = vertical(b.top, b.bottom, see(darker(c, 0.25f), 0.90f), see(c, 0.78f), see(lighter(c, 0.45f), 0.80f)) })
        save()
        clipPath(shape)
        val r = min(b.width(), b.height()) / 2
        val wide = b.width() / 2 - r * 0.34f
        drawOval(RectF(b.centerX() - wide, b.top + r * 0.10f, b.centerX() + wide, b.top + r * 0.80f), paint().apply {
            shader = vertical(b.top + r * 0.10f, b.top + r * 0.80f, white(if (pressed) 0.30f else 0.62f), white(0.02f))
        })
        restore()
    }

    /** A metal ring around the edge. */
    private fun Canvas.rim(shape: Path, b: RectF, size: Float, color: Int) {
        drawPath(shape, paint().apply {
            style = Paint.Style.STROKE
            strokeWidth = size * 0.085f
            shader = LinearGradient(b.left, b.top, b.right, b.bottom,
                intArrayOf(lighter(color, 0.45f), darker(color, 0.38f), lighter(color, 0.25f), darker(color, 0.45f)), null, Shader.TileMode.CLAMP)
        })
    }

    /** A lit tube along the edge of a dark part. Pressed, all of it lights up. */
    private fun Canvas.glow(shape: Path, size: Float, color: Int, pressed: Boolean) {
        drawPath(shape, paint().apply {
            this.color = see(color, if (pressed) 0.75f else 0.55f)
            style = Paint.Style.STROKE
            strokeWidth = size * 0.24f
            maskFilter = BlurMaskFilter(size * 0.17f, BlurMaskFilter.Blur.NORMAL)
        })
        drawPath(shape, paint().apply { this.color = if (pressed) mix(DARK, color, 0.62f) else see(mix(DARK, color, 0.10f), 0.93f) })
        drawPath(shape, paint().apply { this.color = color; style = Paint.Style.STROKE; strokeWidth = size * 0.085f })
        drawPath(shape, paint().apply { this.color = lighter(color, 0.75f); style = Paint.Style.STROKE; strokeWidth = size * 0.028f })
    }

    private fun see(c: Int, a: Float) = c and 0xFFFFFF or ((a * 255).toInt() shl 24)
    private val DARK = Color.rgb(16, 8, 30)

    private fun Canvas.engraved(text: String, textSize: Float, color: Int) {
        val p = paint().apply {
            this.textSize = textSize
            textAlign = Paint.Align.CENTER
            typeface = Typeface.create("sans-serif-medium", Typeface.BOLD)
        }
        val y = -(p.descent() + p.ascent()) / 2f
        val light = Color.luminance(color) > 0.5f
        p.color = if (light) black(0.35f) else white(0.45f)
        drawText(text, 0f, y + textSize * (if (light) -0.035f else 0.045f), p)
        p.color = color
        drawText(text, 0f, y, p)
    }

    private fun house(s: Float) = Path().apply {
        moveTo(0f, -s)
        lineTo(s * 1.05f, -s * 0.05f)
        lineTo(s * 0.70f, -s * 0.05f)
        lineTo(s * 0.70f, s * 0.80f)
        lineTo(s * 0.22f, s * 0.80f)
        lineTo(s * 0.22f, s * 0.22f)
        lineTo(-s * 0.22f, s * 0.22f)
        lineTo(-s * 0.22f, s * 0.80f)
        lineTo(-s * 0.70f, s * 0.80f)
        lineTo(-s * 0.70f, -s * 0.05f)
        lineTo(-s * 1.05f, -s * 0.05f)
        close()
    }

    const val HOME = "⌂"
    const val MENU = "☰"

    /** Three bars, one above the other. */
    private fun bars(half: Float) = Path().apply {
        val thick = half * 0.17f
        for (y in listOf(-0.62f, 0f, 0.62f)) addRoundRect(RectF(-half, y * half - thick, half, y * half + thick), thick, thick, Path.Direction.CW)
    }

    /** A round or capsule button. */
    fun button(hw: Float, hh: Float, color: Int, labelColor: Int, label: String, textSize: Float, pressed: Boolean, finish: Finish = Finish.PLASTIC, accent: Int = 0): Bitmap {
        val size = min(hw, hh)
        val pad = size * MARGIN
        return bitmap(hw + pad, hh + pad) {
            val grow = size * 0.09f
            val seat = RectF(-hw - grow, -hh - grow, hw + grow, hh + grow)
            well(Path().apply { addRoundRect(seat, size + grow, size + grow, Path.Direction.CW) }, seat, size)

            val r = RectF(-hw, -hh, hw, hh)
            val cap = Path().apply { addRoundRect(r, size, size, Path.Direction.CW) }
            if (pressed) {
                translate(0f, size * 0.035f)
                scale(0.955f, 0.955f)
            } else {
                shadow(cap, size)
            }
            when (finish) {
                Finish.JELLY -> {
                    jelly(cap, r, color, pressed)
                    bevel(cap, r, size, 0.8f)
                }
                Finish.GLOW -> glow(cap, size, color, pressed)
                else -> {
                    val base = if (pressed) darker(color, 0.16f) else color
                    drawPath(cap, paint().apply { shader = vertical(-hh, hh, lighter(base, 0.20f), base, darker(base, 0.18f)) })
                    // Slightly hollow top, where the thumb sits
                    val inset = size * 0.17f
                    val dish = RectF(-hw + inset, -hh + inset, hw - inset, hh - inset)
                    drawRoundRect(dish, size - inset, size - inset, paint().apply {
                        shader = vertical(dish.top, dish.bottom, darker(base, 0.10f), lighter(base, 0.10f))
                    })
                    bevel(cap, r, size, if (pressed) 0.45f else 1f)
                    if (finish == Finish.RIMMED) rim(cap, r, size, accent)
                }
            }
            val ink = if (finish == Finish.GLOW && pressed) Color.WHITE else labelColor
            if (label == HOME) drawPath(house(textSize * 0.52f), paint().apply { this.color = ink })
            else if (label == MENU) drawPath(bars(textSize * 0.55f), paint().apply { this.color = ink })
            else if (label.isNotEmpty()) engraved(label, textSize, ink)
        }
    }

    private fun cross(reach: Float, half: Float, corner: Float) = Path().apply {
        val inner = corner * 0.35f
        moveTo(-half + corner, -reach)
        lineTo(half - corner, -reach); quadTo(half, -reach, half, -reach + corner)
        lineTo(half, -half - inner); quadTo(half, -half, half + inner, -half)
        lineTo(reach - corner, -half); quadTo(reach, -half, reach, -half + corner)
        lineTo(reach, half - corner); quadTo(reach, half, reach - corner, half)
        lineTo(half + inner, half); quadTo(half, half, half, half + inner)
        lineTo(half, reach - corner); quadTo(half, reach, half - corner, reach)
        lineTo(-half + corner, reach); quadTo(-half, reach, -half, reach - corner)
        lineTo(-half, half + inner); quadTo(-half, half, -half - inner, half)
        lineTo(-reach + corner, half); quadTo(-reach, half, -reach, half - corner)
        lineTo(-reach, -half + corner); quadTo(-reach, -half, -reach + corner, -half)
        lineTo(-half - inner, -half); quadTo(-half, -half, -half, -half - inner)
        lineTo(-half, -reach + corner); quadTo(-half, -reach, -half + corner, -reach)
        close()
    }

    /** The round hollow a D-pad or stick sits in. */
    fun dish(radius: Float, dark: Float): Bitmap = bitmap(radius * 1.06f, radius * 1.06f) {
        val b = RectF(-radius, -radius, radius, radius)
        drawCircle(0f, 0f, radius, paint().apply { shader = vertical(-radius, radius, black(dark), black(dark * 0.35f)) })
        drawOval(b, paint().apply {
            style = Paint.Style.STROKE
            strokeWidth = radius * 0.022f
            shader = vertical(-radius, radius, black(dark), Color.TRANSPARENT, white(0.45f))
        })
    }

    fun dpad(reach: Float, color: Int, finish: Finish = Finish.PLASTIC, accent: Int = 0): Bitmap = bitmap(reach * 1.25f, reach * 1.25f) {
        val half = reach * 0.335f
        val shape = cross(reach, half, reach * 0.10f)
        val b = RectF(-reach, -reach, reach, reach)
        shadow(shape, reach * 0.62f)
        when (finish) {
            Finish.JELLY -> {
                drawPath(shape, paint().apply { shader = vertical(-reach, reach, see(lighter(color, 0.15f), 0.88f), see(color, 0.76f), see(lighter(color, 0.35f), 0.80f)) })
                bevel(shape, b, reach * 0.42f, 1f)
            }
            Finish.GLOW -> glow(shape, reach * 0.55f, color, false)
            else -> {
                drawPath(shape, paint().apply { shader = vertical(-reach, reach, lighter(color, 0.17f), color, darker(color, 0.20f)) })
                bevel(shape, b, reach * 0.42f, 0.8f)
                if (finish == Finish.RIMMED) rim(shape, b, reach * 0.50f, accent)
            }
        }
        // Hollow in the middle
        drawCircle(0f, 0f, half * 0.68f, paint().apply {
            shader = if (finish == Finish.GLOW) vertical(-half, half, see(color, 0.05f), see(color, 0.35f))
            else vertical(-half * 0.68f, half * 0.68f, darker(color, 0.28f), lighter(color, 0.13f))
        })
        // Raised arrows
        val s = reach * 0.115f
        val arrow = Path().apply {
            moveTo(0f, -s); lineTo(s, s * 0.7f); lineTo(-s, s * 0.7f); close()
        }
        val mark = when {
            finish == Finish.GLOW -> color
            finish == Finish.RIMMED -> accent
            Color.luminance(color) > 0.35f -> black(0.26f)
            else -> white(0.24f)
        }
        for (i in 0..3) {
            save()
            rotate(90f * i)
            translate(0f, -reach * 0.69f)
            drawPath(arrow, paint().apply { this.color = mark })
            restore()
        }
    }

    fun stick(radius: Float, color: Int, labelColor: Int, label: String, finish: Finish = Finish.PLASTIC, accent: Int = 0): Bitmap = bitmap(radius * 1.45f, radius * 1.45f) {
        val disc = Path().apply { addCircle(0f, 0f, radius, Path.Direction.CW) }
        shadow(disc, radius * 1.1f)
        val edge = RectF(-radius, -radius, radius, radius)
        if (finish == Finish.GLOW) {
            glow(disc, radius * 0.8f, color, false)
            drawCircle(0f, 0f, radius * 0.62f, paint().apply { style = Paint.Style.STROKE; strokeWidth = radius * 0.05f; this.color = see(color, 0.55f) })
            if (label.isNotEmpty()) engraved(label, radius * 0.62f, color)
            return@bitmap
        }
        drawPath(disc, paint().apply { shader = vertical(-radius, radius, lighter(color, 0.24f), color, darker(color, 0.26f)) })
        bevel(disc, edge, radius * 0.8f, 1f)
        if (finish == Finish.RIMMED) rim(disc, edge, radius * 0.8f, accent)
        // Grip notches around the rim
        val notch = paint().apply { this.color = black(0.13f); strokeWidth = radius * 0.028f; strokeCap = Paint.Cap.ROUND }
        for (i in 0 until 40) {
            val a = i * Math.PI.toFloat() * 2f / 40f
            drawLine(cos(a) * radius * 0.83f, sin(a) * radius * 0.83f, cos(a) * radius * 0.92f, sin(a) * radius * 0.92f, notch)
        }
        val r = radius * 0.74f
        drawCircle(0f, 0f, r, paint().apply { shader = vertical(-r, r, darker(color, 0.22f), lighter(color, 0.14f)) })
        drawCircle(0f, 0f, r, paint().apply {
            shader = RadialGradient(0f, r * 0.5f, r * 1.2f, white(0.16f), Color.TRANSPARENT, Shader.TileMode.CLAMP)
        })
        if (label.isNotEmpty()) engraved(label, radius * 0.62f, labelColor)
    }
}
