package com.emberdeck.emu.ui

import android.graphics.Bitmap
import android.graphics.BitmapShader
import android.graphics.BlurMaskFilter
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.Path
import android.graphics.PorterDuff
import android.graphics.PorterDuffXfermode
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

    /** A pane of [glass] with a [hole] in it, where the picture shows. */
    class Pane(val hole: RectF, val glass: RectF)

    /** One pane, or two on a console that folds between them, and what is printed below the picture. */
    class Screen(val panes: List<Pane>, val strip: Float, val name: String) {
        val folds get() = panes.size > 1
    }

    /**
     * A whole [w] x [h] device, with a hole where the picture shows. [unit] is the size of the
     * controls, which are on the [deck].
     */
    fun render(skin: Skin, color: Int, w: Int, h: Int, unit: Float, line: Float, screen: Screen? = null, deck: RectF = RectF(0f, 0f, w.toFloat(), h.toFloat())): Bitmap {
        val bmp = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
        val upright = h > w
        val all = RectF(0f, 0f, w.toFloat(), h.toFloat())
        Canvas(bmp).apply {
            drawColor(color)
            material(skin, color, all, unit, upright, deck, screen)
            light(all, upright)
            if (line > 0) {
                if (upright && screen?.folds != true && (skin == Skin.CONSOLE || skin == Skin.CUSTOM || skin == Skin.GOLD || skin == Skin.CARBON)) seam(deck.top, all, line, edge(skin))
                rounded(all, line, edge(skin))
            }
            if (screen != null && screen.folds) {
                hinge(screen, all, unit, line, upright)
                if (upright) lidSpeakers(screen.panes[0].glass, all, unit)
            }
            for (pane in screen?.panes.orEmpty()) glass(skin, screen!!, pane, line, w * 0.028f, edge(skin), upright)
        }
        return bmp
    }

    /** Where the two halves of the body meet. */
    private fun Canvas.seam(y: Float, all: RectF, line: Float, strength: Float) {
        drawRect(all.left, y, all.right, y + line * 1.6f, paint().apply { color = black(0.42f) })
        drawRect(all.left, y + line * 1.6f, all.right, y + line * 2.6f, paint().apply { color = white(strength * 0.5f) })
    }

    /** Where the lid with the top screen meets the half with the controls. It is made of the body's own material. */
    private fun Canvas.hinge(screen: Screen, all: RectF, unit: Float, line: Float, upright: Boolean) {
        val (top, bottom) = screen.panes.map { it.glass }
        val middle = (top.bottom + bottom.top) / 2
        val half = (bottom.top - top.bottom) / 2 - line * 3
        if (half < line) return // no room for it in a very small window
        // Sideways the controls are beside it, so it's only as wide as the screens
        val area = if (upright) RectF(all.left, middle - half, all.right, middle + half) else RectF(top.left, middle - half, top.right, middle + half)
        // Both halves curve down into the fold
        val slope = half * 1.3f
        val corner = half * 0.9f
        if (upright) for (way in listOf(-1f, 1f)) {
            val edge = middle + way * half
            val far = edge + way * slope
            // with rounded corners
            for ((x, inwards) in listOf(area.left to 1f, area.right to -1f)) drawPath(Path().apply {
                moveTo(x, edge)
                lineTo(x, edge + way * corner)
                quadTo(x, edge, x + inwards * corner, edge)
                close()
            }, paint().apply { color = black(0.85f) })
            drawRect(area.left + corner, minOf(edge, edge + way * line * 1.5f), area.right - corner, maxOf(edge, edge + way * line * 1.5f), paint().apply { color = white(0.30f) })
            drawRect(area.left, minOf(edge, far), area.right, maxOf(edge, far), paint().apply { shader = LinearGradient(0f, edge, 0f, far, black(0.38f), Color.TRANSPARENT, Shader.TileMode.CLAMP) })
        }
        drawRect(area, paint().apply { color = black(0.72f) })
        // Three barrels: the outer two belong to the lid, the long one to the other half
        val end = area.width() * 0.17f
        val slit = line * 1.6f
        val inset = line * 1.2f
        for ((from, to) in listOf(area.left to area.left + end, area.left + end + slit to area.right - end - slit, area.right - end to area.right)) {
            val barrel = RectF(from, area.top + inset, to, area.bottom - inset)
            val round = if (upright) line * 2 else line * 3
            drawRoundRect(barrel, round, round, paint().apply {
                shader = LinearGradient(0f, barrel.top, 0f, barrel.bottom, intArrayOf(white(0.16f), white(0.52f), white(0.24f), black(0.10f), black(0.45f)), floatArrayOf(0f, 0.22f, 0.45f, 0.72f, 1f), Shader.TileMode.CLAMP)
            })
        }
        // The microphone. The lights at the end are drawn live, see [lamp].
        drawCircle(area.centerX(), middle, line * 1.5f, paint().apply { color = black(0.7f) })
    }

    /** Where the lights in the hinge are, or nothing if there is no hinge or no room. */
    fun lamps(screen: Screen, all: RectF, line: Float, upright: Boolean): List<RectF> {
        if (!screen.folds) return emptyList()
        val (top, bottom) = screen.panes.map { it.glass }
        val middle = (top.bottom + bottom.top) / 2
        if ((bottom.top - top.bottom) / 2 - line * 3 < line * 2) return emptyList()
        val (left, right) = if (upright) all.left to all.right else top.left to top.right
        val end = (right - left) * 0.17f
        return List(3) { i ->
            val x = right - end * (0.74f - i * 0.25f)
            RectF(x - line * 3, middle - line * 1.4f, x + line * 3, middle + line * 1.4f)
        }
    }

    /** One light, which is dark if [led] is 0. */
    fun Canvas.lamp(spot: RectF, led: Int) {
        drawRoundRect(spot, spot.height() / 2, spot.height() / 2, paint().apply { color = black(0.55f) })
        if (led == 0) return
        val x = spot.centerX()
        val y = spot.centerY()
        val glow = spot.height() * 2.2f
        drawCircle(x, y, glow, paint().apply { shader = RadialGradient(x, y, glow, led.alpha(Color.alpha(led) / 255f * 0.5f), Color.TRANSPARENT, Shader.TileMode.CLAMP) })
        drawRoundRect(spot, spot.height() / 2, spot.height() / 2, paint().apply { color = led })
    }

    /** Small holes on both sides of the top screen, if there is room. */
    private fun Canvas.lidSpeakers(glass: RectF, all: RectF, unit: Float) {
        val step = unit * 0.20f
        if (glass.left - all.left < step * 3.4f) return
        for (x in listOf((all.left + glass.left) / 2, (glass.right + all.right) / 2)) for (row in -2..2) {
            val across = if (row % 2 == 0) listOf(-0.5f, 0.5f) else listOf(-1f, 0f, 1f)
            for (i in across) {
                val cx = x + i * step
                val cy = glass.centerY() + row * step * 0.87f
                drawCircle(cx, cy + unit * 0.012f, unit * 0.056f, paint().apply { color = white(0.28f) })
                drawCircle(cx, cy, unit * 0.05f, paint().apply { color = black(0.72f) })
            }
        }
    }

    /** The body curves away at the edges of the phone. */
    private fun Canvas.rounded(all: RectF, line: Float, strength: Float) {
        val d = line * 13
        fun side(x0: Float, y0: Float, x1: Float, y1: Float, dark: Float, area: RectF) =
            drawRect(area, paint().apply { shader = LinearGradient(x0, y0, x1, y1, black(dark), Color.TRANSPARENT, Shader.TileMode.CLAMP) })
        side(0f, 0f, d, 0f, 0.38f, RectF(0f, 0f, d, all.bottom))
        side(all.right, 0f, all.right - d, 0f, 0.38f, RectF(all.right - d, 0f, all.right, all.bottom))
        side(0f, all.bottom, 0f, all.bottom - d * 1.4f, 0.45f, RectF(0f, all.bottom - d * 1.4f, all.right, all.bottom))
        drawRect(0f, 0f, all.right, d, paint().apply { shader = LinearGradient(0f, 0f, 0f, d, white(strength * 0.6f), Color.TRANSPARENT, Shader.TileMode.CLAMP) })
    }

    private fun Canvas.glass(skin: Skin, screen: Screen, pane: Pane, line: Float, corner: Float, strength: Float, upright: Boolean) {
        val g = pane.glass
        // One corner rounder than the others, like on the first handhelds
        val big = if (upright && screen.strip > 0) corner * 2.2f else corner
        fun shape(out: Float) = Path().apply {
            val r = corner + out
            addRoundRect(RectF(g.left - out, g.top - out, g.right + out, g.bottom + out), floatArrayOf(r, r, r, r, big + out, big + out, r, r), Path.Direction.CW)
        }
        // It lies a little deeper than the body
        drawPath(shape(line * 2.4f), paint().apply { shader = LinearGradient(0f, g.top, 0f, g.bottom, black(0.62f), white(strength * 0.8f), Shader.TileMode.CLAMP) })
        val tint = when (skin) {
            Skin.WALNUT -> Color.rgb(28, 18, 13)
            Skin.GOLD -> Color.rgb(26, 20, 12)
            Skin.BLUEPRINT -> Color.rgb(9, 26, 62)
            Skin.NEON, Skin.GALAXY, Skin.ARCADE -> Color.rgb(12, 8, 26)
            else -> Color.rgb(19, 20, 24)
        }
        save()
        clipPath(shape(0f))
        drawColor(tint)
        drawRect(g, paint().apply {
            shader = LinearGradient(g.left, g.top, g.right, g.top + g.width() * 0.7f, intArrayOf(white(0.13f), white(0.02f), white(0.07f), Color.TRANSPARENT), floatArrayOf(0f, 0.35f, 0.37f, 1f), Shader.TileMode.CLAMP)
        })
        restore()
        val hole = pane.hole
        if (screen.strip > 0) {
            val size = screen.strip * 0.52f
            val y = (hole.bottom + g.bottom) / 2 + size * 0.36f
            val print = paint().apply {
                textSize = size
                textAlign = Paint.Align.CENTER
                typeface = android.graphics.Typeface.create("sans-serif-medium", android.graphics.Typeface.BOLD_ITALIC)
                letterSpacing = 0.22f
                color = when (skin) {
                    Skin.NEON -> Color.rgb(53, 230, 255)
                    Skin.ARCADE -> Color.rgb(255, 225, 74)
                    Skin.GOLD, Skin.WALNUT -> Color.rgb(232, 190, 104)
                    else -> white(0.62f)
                }
            }
            val room = hole.width() * 0.72f
            var name = screen.name.uppercase()
            if (print.measureText(name) > room) {
                while (name.length > 3 && print.measureText("$name…") > room) name = name.dropLast(1).trimEnd()
                name += "…"
            }
            if (skin == Skin.ARCADE || skin == Skin.NEON) print.setShadowLayer(size * 0.5f, 0f, 0f, print.color)
            drawText(name, hole.centerX(), y, print)
            val led = Color.rgb(255, 72, 58)
            val x = hole.left + size
            val at = (hole.bottom + g.bottom) / 2
            drawCircle(x, at, size, paint().apply { shader = RadialGradient(x, at, size, led.alpha(0.55f), Color.TRANSPARENT, Shader.TileMode.CLAMP) })
            drawCircle(x, at, size * 0.28f, paint().apply { color = led })
        }
        drawRect(RectF(hole).apply { inset(-line, -line) }, paint().apply { color = Color.BLACK })
        drawRect(hole, Paint().apply { xfermode = PorterDuffXfermode(PorterDuff.Mode.CLEAR) })
    }

    private fun edge(skin: Skin) = when (skin) {
        Skin.CARBON, Skin.GALAXY, Skin.NEON, Skin.ARCADE, Skin.BLUEPRINT -> 0.30f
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

    private fun Canvas.material(skin: Skin, color: Int, all: RectF, unit: Float, upright: Boolean, deck: RectF, screen: Screen?) {
        when (skin) {
            Skin.CONSOLE, Skin.CUSTOM -> Unit
            Skin.CLEAR -> insides(color, all, unit, upright, deck)
            Skin.GOLD -> gold(color, all, all, unit)
            Skin.CARBON -> weave(all, unit)
            Skin.NEON -> grid(all, unit, if (screen == null && upright) all.top - unit * 0.6f else screen?.panes?.let { (it.first().hole.top + it.last().hole.bottom) / 2 } ?: all.centerY())
            Skin.GALAXY -> stars(all, unit)
            Skin.WALNUT -> wood(color, all, unit)
            Skin.ARCADE -> arcade(all, unit, screen)
            Skin.COCKPIT -> cockpit(color, all, unit, upright, deck, screen)
            Skin.BLUEPRINT -> blueprint(color, all, unit, deck, screen)
        }
    }

    /** The side art of a cabinet, with light bulbs around the screen. */
    private fun Canvas.arcade(all: RectF, unit: Float, screen: Screen?) {
        drawRect(all, paint().apply { shader = LinearGradient(0f, all.top, 0f, all.bottom, intArrayOf(Color.rgb(58, 22, 104), Color.rgb(24, 14, 58), Color.rgb(12, 8, 34)), null, Shader.TileMode.CLAMP) })
        val bands = listOf(Color.rgb(242, 59, 69), Color.rgb(255, 122, 46), Color.rgb(255, 203, 46), Color.rgb(38, 190, 184))
        val size = max(all.width(), all.height())
        val wide = size * 0.034f
        for ((i, band) in bands.withIndex()) {
            val o = i * wide * 1.02f
            val p = Path().apply {
                moveTo(all.left - wide, all.bottom - size * 0.05f - o)
                cubicTo(all.left + all.width() * 0.45f, all.bottom - size * 0.03f - o, all.left + all.width() * 0.40f, all.bottom - size * 0.40f - o, all.right + wide, all.bottom - size * 0.47f - o)
            }
            drawPath(p, paint().apply { style = Paint.Style.STROKE; strokeWidth = wide; color = band.alpha(0.88f) })
        }
        val rnd = Random(5)
        val spark = paint()
        repeat(46) {
            spark.color = (if (it % 3 == 0) bands[2] else Color.WHITE).alpha(0.25f + rnd.nextFloat() * 0.5f)
            val x = rnd.nextFloat() * all.width()
            val y = rnd.nextFloat() * all.height()
            val s = unit * (0.02f + rnd.nextFloat() * 0.04f)
            drawRect(x - s, y - s, x + s, y + s, spark)
        }
        for (pane in screen?.panes.orEmpty()) bulbs(pane.glass, unit)
    }

    private fun Canvas.bulbs(g: RectF, unit: Float) {
        val out = unit * 0.13f
        val ring = RectF(g).apply { inset(-out, -out) }
        val path = android.graphics.PathMeasure(Path().apply { addRoundRect(ring, out * 2, out * 2, Path.Direction.CW) }, false)
        val n = (path.length / (unit * 0.42f)).toInt() / 2 * 2
        val at = FloatArray(2)
        for (i in 0 until n) {
            path.getPosTan(path.length * i / n, at, null)
            val lit = i % 2 == 0
            val r = unit * 0.062f
            if (lit) drawCircle(at[0], at[1], r * 3f, paint().apply { shader = RadialGradient(at[0], at[1], r * 3f, Color.rgb(255, 214, 110).alpha(0.65f), Color.TRANSPARENT, Shader.TileMode.CLAMP) })
            drawCircle(at[0], at[1], r, paint().apply { color = if (lit) Color.rgb(255, 246, 214) else Color.rgb(150, 92, 34) })
        }
    }

    /** Riveted metal plates, warning stripes and a few instruments. */
    private fun Canvas.cockpit(color: Int, all: RectF, unit: Float, upright: Boolean, deck: RectF, screen: Screen?) {
        val rnd = Random(17)
        val seam = paint().apply { style = Paint.Style.STROKE; strokeWidth = unit * 0.03f; this.color = black(0.5f) }
        val shine = paint().apply { style = Paint.Style.STROKE; strokeWidth = unit * 0.014f; this.color = white(0.22f) }
        val rivet = paint().apply { this.color = darker(color, 0.45f) }
        val glint = paint().apply { this.color = white(0.5f) }
        var y = all.top
        while (y < all.bottom) {
            val tall = unit * (1.5f + rnd.nextFloat() * 0.9f)
            var x = all.left - unit * rnd.nextFloat()
            while (x < all.right) {
                val wide = unit * (1.8f + rnd.nextFloat() * 2.2f)
                val plate = RectF(x, y, x + wide, y + tall)
                val tone = if (rnd.nextBoolean()) lighter(color, rnd.nextFloat() * 0.10f) else darker(color, rnd.nextFloat() * 0.20f)
                drawRect(plate, paint().apply { shader = LinearGradient(0f, y, 0f, y + tall, lighter(tone, 0.07f), darker(tone, 0.12f), Shader.TileMode.CLAMP) })
                drawRect(plate, seam)
                drawLine(x, y + unit * 0.03f, x + wide, y + unit * 0.03f, shine)
                val e = unit * 0.14f
                for (rx in listOf(plate.left + e, plate.right - e)) for (ry in listOf(plate.top + e, plate.bottom - e)) {
                    drawCircle(rx, ry, unit * 0.042f, rivet)
                    drawCircle(rx - unit * 0.012f, ry - unit * 0.012f, unit * 0.014f, glint)
                }
                x += wide
            }
            y += tall
        }
        if (screen == null) return
        for (pane in screen.panes) stripes(pane.glass, unit, seam)
        if (!upright || deck.top + unit > all.bottom) return
        for ((i, needle) in listOf(-0.7f, 0.5f).withIndex()) {
            val cx = all.centerX() + (i - 0.5f) * unit * 1.15f
            val cy = deck.top + unit * 0.62f
            val r = unit * 0.42f
            drawCircle(cx, cy, r * 1.14f, paint().apply { shader = LinearGradient(cx, cy - r, cx, cy + r, white(0.5f), black(0.6f), Shader.TileMode.CLAMP) })
            drawCircle(cx, cy, r, paint().apply { this.color = Color.rgb(14, 17, 20) })
            val tick = paint().apply { this.color = Color.rgb(125, 242, 192); strokeWidth = unit * 0.022f }
            for (k in -4..4) {
                val a = k * 0.52f
                val warn = k > 2
                tick.color = if (warn) Color.rgb(255, 82, 64) else Color.rgb(125, 242, 192)
                drawLine(cx + sin(a) * r * 0.72f, cy - kotlin.math.cos(a) * r * 0.72f, cx + sin(a) * r * 0.9f, cy - kotlin.math.cos(a) * r * 0.9f, tick)
            }
            drawLine(cx, cy, cx + sin(needle) * r * 0.66f, cy - kotlin.math.cos(needle) * r * 0.66f, paint().apply { this.color = Color.rgb(255, 181, 46); strokeWidth = unit * 0.035f; strokeCap = Paint.Cap.ROUND })
            drawCircle(cx, cy, r * 0.12f, paint().apply { this.color = Color.rgb(255, 181, 46) })
        }
    }

    private fun Canvas.stripes(g: RectF, unit: Float, seam: Paint) {
        val band = unit * 0.17f
        val ring = RectF(g).apply { inset(-band, -band) }
        save()
        clipRect(ring)
        drawColor(Color.rgb(246, 186, 36))
        val stripe = paint().apply { this.color = Color.rgb(26, 25, 24); strokeWidth = band * 0.95f }
        var s = ring.left - ring.height()
        while (s < ring.right) {
            drawLine(s, ring.bottom, s + ring.height(), ring.top, stripe)
            s += band * 2.7f
        }
        restore()
        drawRect(ring, seam)
    }

    /** The console as its designer drew it. */
    private fun Canvas.blueprint(color: Int, all: RectF, unit: Float, deck: RectF, screen: Screen?) {
        drawRect(all, paint().apply { shader = RadialGradient(all.centerX(), all.centerY(), max(all.width(), all.height()) * 0.7f, lighter(color, 0.10f), darker(color, 0.22f), Shader.TileMode.CLAMP) })
        val fine = paint().apply { this.color = white(0.10f); strokeWidth = max(1f, unit * 0.008f) }
        val bold = paint().apply { this.color = white(0.20f); strokeWidth = max(1f, unit * 0.014f) }
        val step = unit * 0.25f
        for (i in 0..(all.width() / step).toInt()) drawLine(i * step, all.top, i * step, all.bottom, if (i % 4 == 0) bold else fine)
        for (i in 0..(all.height() / step).toInt()) drawLine(all.left, i * step, all.right, i * step, if (i % 4 == 0) bold else fine)
        val g = screen?.panes?.last()?.glass ?: return
        val pen = paint().apply { this.color = white(0.75f); strokeWidth = max(1f, unit * 0.02f); style = Paint.Style.STROKE }
        val text = paint().apply { this.color = white(0.8f); textSize = unit * 0.19f; typeface = android.graphics.Typeface.MONOSPACE; textAlign = Paint.Align.CENTER }
        val out = unit * 0.10f
        for (pane in screen.panes) drawRect(RectF(pane.glass).apply { inset(-out, -out) }, pen)
        // Construction lines through the middle, and sizes with arrows at both ends
        val dashed = Paint(pen).apply { this.color = white(0.35f); pathEffect = android.graphics.DashPathEffect(floatArrayOf(unit * 0.3f, unit * 0.08f, unit * 0.05f, unit * 0.08f), 0f) }
        drawLine(all.centerX(), all.top, all.centerX(), all.bottom, dashed)
        drawLine(all.left, deck.centerY(), all.right, deck.centerY(), dashed)
        val y = g.bottom + unit * 0.34f
        if (deck.height() < all.height()) {
            drawLine(g.left, y, g.right, y, pen)
            for ((x, way) in listOf(g.left to 1f, g.right to -1f)) {
                drawLine(x, y, x + way * unit * 0.14f, y - unit * 0.06f, pen)
                drawLine(x, y, x + way * unit * 0.14f, y + unit * 0.06f, pen)
            }
            val size = "${screen.panes.last().hole.width().toInt()} × ${screen.panes.last().hole.height().toInt()} px"
            val half = text.measureText(size) / 2 + unit * 0.08f
            drawRect(g.centerX() - half, y - unit * 0.15f, g.centerX() + half, y + unit * 0.15f, paint().apply { this.color = color })
            drawText(size, g.centerX(), y + unit * 0.065f, text)
        }
        text.textAlign = Paint.Align.LEFT
        text.color = white(0.5f)
        drawText("FIG. 1", unit * 0.25f, all.bottom - unit * 0.3f, text)
    }

    /** A circuit board, seen through tinted plastic. */
    private fun Canvas.insides(color: Int, all: RectF, unit: Float, upright: Boolean, deck: RectF) {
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
            chip(all.centerX(), deck.top + deck.height() * 0.30f, unit * 0.85f, unit * 0.55f, "EMBERDECK")
            chip(all.centerX(), deck.top + deck.height() * 0.62f, unit * 0.55f, unit * 0.30f, "RAM")
            can(all.left + all.width() * 0.10f, deck.top + deck.height() * 0.80f, unit * 0.24f)
            can(all.left + all.width() * 0.19f, deck.top + deck.height() * 0.83f, unit * 0.18f)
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

    private fun Canvas.grid(all: RectF, unit: Float, horizon: Float) {
        val cx = all.centerX()
        val above = horizon > all.top // the floor and the sky, which meet behind the screen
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
            if (above) {
                lines.moveTo(cx + i * unit * 0.22f, horizon)
                lines.lineTo(cx + i * unit * 0.22f + i * far * 0.16f, horizon - far)
            }
        }
        var d = unit * 0.32f
        while (d < far) {
            lines.moveTo(all.left, horizon + d); lines.lineTo(all.right, horizon + d)
            if (above) { lines.moveTo(all.left, horizon - d); lines.lineTo(all.right, horizon - d) }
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
