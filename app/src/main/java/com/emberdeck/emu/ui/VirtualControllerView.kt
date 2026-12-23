package com.emberdeck.emu.ui

import android.annotation.SuppressLint
import android.content.Context
import android.graphics.Bitmap
import android.graphics.Camera
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Matrix
import android.graphics.Paint
import android.graphics.PointF
import android.graphics.RectF
import android.graphics.Typeface
import android.util.AttributeSet
import android.view.HapticFeedbackConstants
import android.view.MotionEvent
import android.view.View
import com.emberdeck.emu.core.NativeEmulator
import com.emberdeck.emu.model.ConsoleSystem
import com.emberdeck.emu.model.DeviceLayout
import com.emberdeck.emu.model.Palette
import com.emberdeck.emu.model.Skin
import com.emberdeck.emu.model.WiiController
import kotlin.math.abs
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.min

/**
 * Multi-touch gamepad with its own layout and colors for each supported console.
 * Portrait shows the console body under the picture and landscape on both sides of it. If the picture
 * leaves too little room there, the buttons float over it.
 */
class VirtualControllerView @JvmOverloads constructor(
    context: Context,
    attrs: AttributeSet? = null
) : View(context, attrs) {

    private enum class Slot { FACE, SHOULDER_LEFT, SHOULDER_RIGHT, SYSTEM }

    private class Button(
        val id: Int,
        val label: String,
        val slot: Slot,
        val color: Int,
        val textColor: Int,
        /** Offset from the middle of the face cluster and radius, in face-button radii. */
        val dx: Float = 0f,
        val dy: Float = 0f,
        val scale: Float = 1f,
        /** Printed under the button instead of on it. */
        val caption: String = ""
    ) {
        var cx = 0f
        var cy = 0f
        var hw = 0f
        var hh = 0f
        var up: Bitmap? = null
        var down: Bitmap? = null
    }

    private class Stick(val index: Int, val color: Int, val textColor: Int, val label: String) {
        var cx = 0f
        var cy = 0f
        var radius = 0f
        var x = 0f // -1..1
        var y = 0f
        var pointerId = -1
        var seat: Bitmap? = null
        var knob: Bitmap? = null
    }

    private var consoleSystem = ConsoleSystem.GBA
    private var wiiController = WiiController.NUNCHUK
    private var theme = Palette(0, 0, 0, 0, 0)
    private var look = theme

    private val buttons = mutableListOf<Button>()
    private val sticks = mutableListOf<Stick>()
    private var dpadX = 0f
    private var dpadY = 0f
    private var dpadReach = 0f
    private val dpad = DpadTracker()
    private var dpadPointerId = -1
    private var dpadSeat: Bitmap? = null
    private var dpadArt: Bitmap? = null
    /** The console body: one part when upright, one on each side of the picture when sideways. */
    private var shells = emptyList<Pair<Bitmap, RectF>>()
    private var grips = false
    private var rightCenter = 0f
    var frame = DeviceLayout(1, 1, 1f, 0, 0, false)
        private set
    private var aspect = 1.5f
    private var topInset = 0
    private var cutoutLeft = 0
    private var cutoutRight = 0
    private var unit = 0f
    private var portrait = true

    private val activeButtonIds = mutableSetOf<Int>()

    private val artPaint = Paint(Paint.FILTER_BITMAP_FLAG)
    private val captionPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        textAlign = Paint.Align.CENTER
        typeface = Typeface.create("sans-serif-medium", Typeface.BOLD)
        letterSpacing = 0.08f
    }
    private val camera = Camera()
    private val tilt = Matrix()

    var hapticsEnabled = true

    var skin = Skin.CONSOLE
        set(value) { field = value; refresh() }
    /** Body and button colors for [Skin.CUSTOM]. */
    var customColors = Skin.MINE
        set(value) { field = value; if (skin == Skin.CUSTOM) refresh() }
    /** Whether the console body is drawn beside the picture when sideways. */
    var showGrips = true
        set(value) { field = value; refresh() }

    /** Only for looking at: shows this as the game and ignores touches. */
    var demoPicture: Bitmap? = null
        set(value) { field = value; invalidate() }

    /** The shape of the game's picture, and what to keep clear of: [top] of it when upright, cameras when sideways. */
    fun setPicture(aspect: Float, top: Int, left: Int, right: Int) {
        if (aspect == this.aspect && top == topInset && left == cutoutLeft && right == cutoutRight) return
        this.aspect = aspect
        topInset = top
        cutoutLeft = left
        cutoutRight = right
        refresh()
    }

    private fun refresh() {
        layoutControls(width, height)
        invalidate()
    }

    /** Fingers that land on no button while others hold one, so DS games get stylus + buttons. */
    var onScreenTouch: ((x: Float, y: Float, pressed: Boolean) -> Unit)? = null
    private var screenPointerId = -1
    private var screenX = 0f
    private var screenY = 0f

    /** The top middle of a free place for something [w] x [h] on the console body, or null if it has to go over the picture. */
    fun freeSpot(w: Int, h: Int): PointF? {
        if (!grips || w > frame.side - unit * 0.1f) return null
        // Under the shoulder buttons, above whatever comes next
        for (left in listOf(false, true)) {
            fun mine(x: Float) = (x < width / 2f) == left
            val top = buttons.filter { it.slot == (if (left) Slot.SHOULDER_LEFT else Slot.SHOULDER_RIGHT) }.maxOfOrNull { it.cy + it.hh } ?: 0f
            val below = buttons.filter { it.slot == Slot.FACE && mine(it.cx) }.map { it.cy - it.hh } +
                sticks.filter { mine(it.cx) }.map { it.cy - it.radius * 1.1f } +
                (if (left) listOf(dpadY - dpadReach * SEAT) else emptyList())
            val room = below.min() - top
            if (room >= h + unit * 0.3f) {
                val half = w / 2f + unit * 0.05f
                val middle = if (left) dpadX else (width - rightCenter)
                val x = middle.coerceIn(half, frame.side - half)
                return PointF(if (left) x else width - x, top + min(unit * 0.2f, (room - h) / 2))
            }
        }
        return null
    }

    /** Lets go of everything, e.g. when a menu covers the controls mid-press. */
    fun releaseAll() {
        for (id in activeButtonIds) NativeEmulator.nativeSetButtonState(0, id, false)
        activeButtonIds.clear()
        releaseScreenTouch()
        releaseDpad()
        sticks.forEach(::release)
        invalidate()
    }

    init {
        configureForSystem(ConsoleSystem.GBA)
    }

    /* ---- What each console's controller has on it ---- */

    private fun face(id: Int, label: String, color: Int, text: Int, dx: Float, dy: Float, scale: Float = 1f) {
        buttons += Button(id, label, Slot.FACE, color, text, dx, dy, scale)
    }

    private fun shoulder(id: Int, label: String, left: Boolean) {
        buttons += Button(id, label, if (left) Slot.SHOULDER_LEFT else Slot.SHOULDER_RIGHT, theme.pill, theme.pillText)
    }

    private fun system(id: Int, label: String, caption: String = "", textColor: Int = theme.pillText) {
        buttons += Button(id, label, Slot.SYSTEM, theme.pill, textColor, caption = caption)
    }

    private fun selectStart() {
        system(NativeEmulator.BTN_SELECT, "", "SELECT")
        system(NativeEmulator.BTN_START, "", "START")
    }

    /** A right, B bottom, X top, Y left. */
    private fun diamond(ab: Int, xy: Int, text: List<Int>) {
        val d = 1.62f
        face(NativeEmulator.BTN_A, "A", ab, text[0], d, 0f)
        face(NativeEmulator.BTN_B, "B", ab, text[1], 0f, d)
        face(NativeEmulator.BTN_X, "X", xy, text[2], 0f, -d)
        face(NativeEmulator.BTN_Y, "Y", xy, text[3], -d, 0f)
    }

    fun configureForSystem(system: ConsoleSystem, wii: WiiController = WiiController.NUNCHUK) {
        for (id in activeButtonIds) NativeEmulator.nativeSetButtonState(0, id, false)
        activeButtonIds.clear()
        sticks.forEach(::release)
        consoleSystem = system
        wiiController = wii
        buttons.clear()
        sticks.clear()

        when (system) {
            ConsoleSystem.NES -> {
                theme = Palette(rgb(0xCFCBC4), rgb(0x232326), rgb(0x2C2C30), Color.WHITE, rgb(0x9E1B22))
                val red = rgb(0xC3262E)
                face(NativeEmulator.BTN_B, "B", red, rgb(0xFFE9E6), -1.26f, 0.1f, 1.08f)
                face(NativeEmulator.BTN_A, "A", red, rgb(0xFFE9E6), 1.26f, 0.1f, 1.08f)
                selectStart()
            }
            ConsoleSystem.SNES -> {
                theme = Palette(rgb(0xD3D1DA), rgb(0x3B3A43), rgb(0x8B8994), rgb(0x2A2930), rgb(0x5B5966))
                diamond(rgb(0x5A4A9F), rgb(0xB4AADC), listOf(rgb(0xE9E4FF), rgb(0xE9E4FF), rgb(0x3E3372), rgb(0x3E3372)))
                shoulder(NativeEmulator.BTN_L, "L", true)
                shoulder(NativeEmulator.BTN_R, "R", false)
                selectStart()
            }
            ConsoleSystem.GBC -> {
                theme = Palette(rgb(0x6A4DAE), rgb(0x222126), rgb(0x2B2930), Color.WHITE, rgb(0xE6DCFF))
                face(NativeEmulator.BTN_B, "B", rgb(0x27252D), rgb(0xCFC6E8), -1.22f, 0.62f, 1.12f)
                face(NativeEmulator.BTN_A, "A", rgb(0x27252D), rgb(0xCFC6E8), 1.20f, -0.50f, 1.12f)
                selectStart()
            }
            ConsoleSystem.GBA -> {
                theme = Palette(rgb(0x4F4DA0), rgb(0xC4C6D4), rgb(0xB4B6C8), rgb(0x35346E), rgb(0xDADBF5))
                face(NativeEmulator.BTN_B, "B", rgb(0xC4C6D4), rgb(0x45448A), -1.22f, 0.62f, 1.12f)
                face(NativeEmulator.BTN_A, "A", rgb(0xC4C6D4), rgb(0x45448A), 1.20f, -0.50f, 1.12f)
                shoulder(NativeEmulator.BTN_L, "L", true)
                shoulder(NativeEmulator.BTN_R, "R", false)
                selectStart()
            }
            ConsoleSystem.NDS -> {
                theme = Palette(rgb(0x343943), rgb(0x5A606C), rgb(0x5A606C), rgb(0xE8EBF0), rgb(0xAEB5C2))
                val key = rgb(0x5A606C)
                diamond(key, key, List(4) { rgb(0xF1F3F7) })
                shoulder(NativeEmulator.BTN_L, "L", true)
                shoulder(NativeEmulator.BTN_R, "R", false)
                selectStart()
            }
            ConsoleSystem.N3DS -> {
                theme = Palette(rgb(0x8A1A36), rgb(0x2A282D), rgb(0x2F2C32), rgb(0xE9E3E6), rgb(0xF3C9D3), rgb(0x8F939C))
                val key = rgb(0x2B292F)
                diamond(key, key, listOf(rgb(0xF0566A), rgb(0xF2C23E), rgb(0x5FA0F5), rgb(0x52C586)))
                shoulder(NativeEmulator.BTN_L, "L", true)
                shoulder(NativeEmulator.BTN_L2, "ZL", true)
                shoulder(NativeEmulator.BTN_R, "R", false)
                shoulder(NativeEmulator.BTN_R2, "ZR", false)
                sticks += Stick(NativeEmulator.ANALOG_LEFT, theme.stick, 0, "")
                selectStart()
            }
            ConsoleSystem.WII -> configureWii(wii)
        }
        layoutControls(width, height)
        invalidate()
    }

    // Button ids follow the Dolphin core's mapping, which differs for each controller
    private fun configureWii(wii: WiiController) {
        val key = rgb(0xF4F6F9)
        val ink = rgb(0x6C7684)
        val blue = rgb(0x2FA4DC)
        theme = Palette(rgb(0xDFE4EA), key, key, ink, rgb(0x7B8593), rgb(0xE6EAEF))
        when (wii) {
            WiiController.SIDEWAYS -> {
                face(NativeEmulator.BTN_B, "1", key, ink, -1.30f, 0.60f, 1.12f)
                face(NativeEmulator.BTN_A, "2", key, ink, 1.30f, 0.60f, 1.12f)
                face(NativeEmulator.BTN_Y, "B", key, ink, -1.30f, -1.75f, 0.78f)
                face(NativeEmulator.BTN_X, "A", key, ink, 1.30f, -1.75f, 0.78f)
                shoulder(NativeEmulator.BTN_R2, "SHAKE", false)
                system(NativeEmulator.BTN_SELECT, "−")
                system(NativeEmulator.BTN_R3, ControlArt.HOME, textColor = blue)
                system(NativeEmulator.BTN_START, "+")
            }
            WiiController.NUNCHUK, WiiController.UPRIGHT -> {
                val nunchuk = wii == WiiController.NUNCHUK
                face(NativeEmulator.BTN_A, "A", key, blue, 0f, -0.6f, 1.32f)
                face(NativeEmulator.BTN_B, "B", key, ink, -2.05f, 1.05f, 0.92f)
                face(if (nunchuk) NativeEmulator.BTN_START else NativeEmulator.BTN_X, "1", key, ink, -0.1f, 1.95f, 0.74f)
                face(if (nunchuk) NativeEmulator.BTN_SELECT else NativeEmulator.BTN_Y, "2", key, ink, 1.65f, 1.45f, 0.74f)
                if (nunchuk) {
                    shoulder(NativeEmulator.BTN_Y, "Z", true)
                    shoulder(NativeEmulator.BTN_X, "C", true)
                    sticks += Stick(NativeEmulator.ANALOG_LEFT, theme.stick, 0, "")
                }
                shoulder(NativeEmulator.BTN_R2, "SHAKE", false)
                system(if (nunchuk) NativeEmulator.BTN_L else NativeEmulator.BTN_SELECT, "−")
                system(NativeEmulator.BTN_R3, ControlArt.HOME, textColor = blue)
                system(if (nunchuk) NativeEmulator.BTN_R else NativeEmulator.BTN_START, "+")
            }
            WiiController.GAMECUBE -> {
                val grey = rgb(0xBFC2CC)
                theme = Palette(rgb(0x4B4889), rgb(0xA9ACB8), grey, rgb(0x3D3B66), rgb(0xD9D8F2), rgb(0xB9BCC6))
                face(NativeEmulator.BTN_A, "A", rgb(0x2AA387), rgb(0xE4FFF7), -0.40f, 0f, 1.32f)
                face(NativeEmulator.BTN_B, "B", rgb(0xC93A45), rgb(0xFFE8E8), -2.45f, 1.15f, 0.82f)
                face(NativeEmulator.BTN_X, "X", grey, rgb(0x55586A), 1.95f, -0.35f, 0.82f)
                face(NativeEmulator.BTN_Y, "Y", grey, rgb(0x55586A), -0.85f, -2.30f, 0.82f)
                shoulder(NativeEmulator.BTN_L2, "L", true)
                shoulder(NativeEmulator.BTN_R2, "R", false)
                shoulder(NativeEmulator.BTN_R, "Z", false)
                sticks += Stick(NativeEmulator.ANALOG_LEFT, theme.stick, 0, "")
                sticks += Stick(NativeEmulator.ANALOG_RIGHT, rgb(0xE3B32C), rgb(0x7A5A08), "C")
                system(NativeEmulator.BTN_START, "", "START")
            }
        }
    }

    /* ---- Placement ---- */

    override fun onSizeChanged(w: Int, h: Int, oldw: Int, oldh: Int) {
        super.onSizeChanged(w, h, oldw, oldh)
        layoutControls(w, h)
    }

    private fun layoutControls(w: Int, h: Int) {
        if (w <= 0 || h <= 0) return
        val dp = resources.displayMetrics.density
        val twoScreens = consoleSystem == ConsoleSystem.NDS || consoleSystem == ConsoleSystem.N3DS
        frame = DeviceLayout(w, h, aspect, topInset, min(8 * dp, w * 0.02f).toInt(), twoScreens)
        portrait = frame.portrait
        val top = if (portrait) frame.shellTop.toFloat() else 0f
        val areaH = h - top
        unit = if (portrait) min(w * 0.12f, areaH * 0.135f) else h * 0.098f
        fun y(inPortrait: Float, inLandscape: Float) = if (portrait) top + areaH * inPortrait else h * inLandscape

        val leftStick = sticks.any { it.index == NativeEmulator.ANALOG_LEFT }
        val rightStick = sticks.any { it.index == NativeEmulator.ANALOG_RIGHT }
        val faces = buttons.filter { it.slot == Slot.FACE }
        val faceFrom = faces.minOf { it.dx - it.scale } * FACE
        val faceTo = faces.maxOf { it.dx + it.scale } * FACE

        // Beside the picture, all of them have to fit in the strip that is left
        val dpadSize = if (leftStick) 1.0f else 1.30f
        val leftHalf = dpadSize * SEAT + ROOM
        val rightHalf = (faceTo - faceFrom) / 2 + ROOM
        val gripScale = if (showGrips) frame.gripScale(max(leftHalf, rightHalf) * 2 * unit) else 0f
        grips = gripScale > 0
        if (grips) unit *= gripScale
        captionPaint.textSize = unit * 0.25f

        val leftX = if (grips) frame.gripCenter(leftHalf * unit, cutoutLeft) else w * (if (portrait) 0.235f else 0.115f)
        val rightX = if (grips) w - frame.gripCenter(rightHalf * unit, cutoutRight) else w * (if (portrait) 0.765f else 0.885f)

        rightCenter = rightX
        dpadX = leftX
        dpadY = if (leftStick) y(0.715f, 0.74f) else y(0.50f, 0.60f)
        dpadReach = unit * dpadSize
        for (s in sticks) {
            val left = s.index == NativeEmulator.ANALOG_LEFT
            s.cx = if (left) leftX else rightX
            s.cy = if (left) y(0.375f, 0.40f) else y(0.76f, 0.80f)
            s.radius = unit * (if (left) 1.0f else 0.72f)
        }

        val br = unit * FACE
        val faceX = if (grips) rightX - (faceFrom + faceTo) / 2 * unit else rightX
        val faceY = if (rightStick) y(0.42f, 0.46f) else y(0.50f, 0.60f)
        for (b in faces) {
            b.cx = faceX + b.dx * br
            b.cy = faceY + b.dy * br
            b.hw = br * b.scale
            b.hh = b.hw
        }

        val edge = max(w * 0.03f, unit * 0.2f)
        for (slot in listOf(Slot.SHOULDER_LEFT, Slot.SHOULDER_RIGHT)) {
            val left = slot == Slot.SHOULDER_LEFT
            buttons.filter { it.slot == slot }.forEachIndexed { row, b ->
                b.hw = unit * (if (row == 0) 0.98f else 0.72f)
                b.hh = unit * 0.33f
                b.cx = if (grips) (if (left) leftX else rightX) else if (left) edge + b.hw else w - edge - b.hw
                b.cy = y(0.035f, 0.05f) + b.hh + row * unit * 0.82f
            }
        }

        val system = buttons.filter { it.slot == Slot.SYSTEM }
        val captioned = system.any { it.caption.isNotEmpty() }
        val gap = unit * (if (captioned) 1.75f else 1.25f)
        fun row(buttons: List<Button>, middle: Float) = buttons.forEachIndexed { i, b ->
            b.hw = unit * (if (captioned) 0.52f else 0.34f)
            b.hh = unit * (if (captioned) 0.19f else 0.34f)
            b.cx = middle + (i - (buttons.size - 1) / 2f) * gap
            b.cy = y(0.90f, 0.91f)
        }
        if (grips) {
            // Out of the picture: the first on the left, the others on the right
            row(system.take(1), leftX)
            row(system.drop(1), rightX)
        } else {
            row(system, w * 0.5f)
        }
        renderArt(w, h, rightStick)
    }

    private fun renderArt(w: Int, h: Int, rightStick: Boolean) {
        val dp = resources.displayMetrics.density
        look = skin.palette(theme, customColors)
        val finish = skin.finish
        val parts = when {
            portrait -> listOf(RectF(0f, frame.shellTop.toFloat(), w.toFloat(), h.toFloat()))
            grips -> listOf(RectF(0f, 0f, frame.side + 1f, h.toFloat()), RectF(frame.pictureLeft + frame.pictureWidth - 1f, 0f, w.toFloat(), h.toFloat()))
            else -> emptyList()
        }
        val line = min(dp, min(w, h) / 390f)
        shells = parts.map { part ->
            val art = ShellArt.render(skin, look.shell, w, h, part, unit, 26 * line, line)
            if (portrait && !rightStick) with(ShellArt) { Canvas(art).speaker(w * 0.88f, part.height() * 0.905f, unit * 0.8f) }
            art to part
        }
        var faces = 0
        for (b in buttons) {
            val size = when (b.slot) {
                Slot.FACE -> b.hh * 0.92f
                Slot.SYSTEM -> b.hh * 1.15f
                else -> b.hh * (if (b.label.length > 2) 0.82f else 1.05f)
            }
            val face = b.slot == Slot.FACE
            val color = if (face) skin.face(b.color, faces++, customColors) else look.pill
            // On the original, some system buttons have an ink of their own
            val ink = if (face) skin.ink(b.textColor, color) else if (skin == Skin.CONSOLE || skin == Skin.CLEAR) b.textColor else look.pillText
            b.up = ControlArt.button(b.hw, b.hh, color, ink, b.label, size, false, finish, skin.accent)
            b.down = ControlArt.button(b.hw, b.hh, color, ink, b.label, size, true, finish, skin.accent)
        }
        dpadSeat = ControlArt.dish(dpadReach * SEAT, 0.20f)
        dpadArt = ControlArt.dpad(dpadReach, look.dpad, finish, skin.accent)
        for (s in sticks) {
            val original = skin == Skin.CONSOLE || skin == Skin.CLEAR
            s.seat = ControlArt.dish(s.radius * 1.10f, 0.46f)
            s.knob = ControlArt.stick(s.radius * 0.68f, if (original) s.color else look.stick, if (original) s.textColor else look.pillText, s.label, finish, skin.accent)
        }
    }

    /* ---- Drawing ---- */

    private fun Canvas.centered(art: Bitmap?, cx: Float, cy: Float) {
        if (art != null) drawBitmap(art, cx - art.width / 2f, cy - art.height / 2f, artPaint)
    }

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        artPaint.alpha = 255
        val solid = portrait || grips
        demoPicture?.let {
            canvas.drawColor(Color.BLACK)
            val f = frame
            canvas.drawBitmap(it, null, RectF(f.pictureLeft.toFloat(), f.pictureTop.toFloat(), (f.pictureLeft + f.pictureWidth).toFloat(), (f.pictureTop + f.pictureHeight).toFloat()), artPaint)
        }
        for ((art, part) in shells) canvas.drawBitmap(art, part.left, part.top, artPaint)
        // Over the picture the controls let some of the game through
        artPaint.alpha = if (solid) 255 else 205

        canvas.centered(dpadSeat, dpadX, dpadY)
        drawDpad(canvas)
        for (s in sticks) {
            canvas.centered(s.seat, s.cx, s.cy)
            val travel = s.radius * 0.42f
            canvas.centered(s.knob, s.cx + s.x * travel, s.cy + s.y * travel)
        }
        captionPaint.color = if (solid) look.caption else Color.argb(190, 255, 255, 255)
        for (b in buttons) {
            canvas.centered(if (b.id in activeButtonIds) b.down else b.up, b.cx, b.cy)
            if (b.caption.isNotEmpty()) canvas.drawText(b.caption, b.cx, b.cy + b.hh + unit * 0.38f, captionPaint)
        }
    }

    /** The whole cross leans towards the pressed side. */
    private fun drawDpad(canvas: Canvas) {
        fun held(id: Int) = if (id in activeButtonIds) 1f else 0f
        val dx = held(NativeEmulator.BTN_RIGHT) - held(NativeEmulator.BTN_LEFT)
        val dy = held(NativeEmulator.BTN_DOWN) - held(NativeEmulator.BTN_UP)
        if (dx == 0f && dy == 0f) {
            canvas.centered(dpadArt, dpadX, dpadY)
            return
        }
        camera.save()
        camera.setLocation(0f, 0f, -14f * resources.displayMetrics.density)
        camera.rotateY(dx * 13f)
        camera.rotateX(-dy * 13f)
        camera.getMatrix(tilt)
        camera.restore()
        canvas.save()
        canvas.translate(dpadX, dpadY)
        canvas.concat(tilt)
        canvas.centered(dpadArt, 0f, 0f)
        canvas.restore()
    }

    /* ---- Touch ---- */

    @SuppressLint("ClickableViewAccessibility")
    override fun onTouchEvent(event: MotionEvent): Boolean {
        if (demoPicture != null) return false
        val action = event.actionMasked
        val idx = event.actionIndex
        val pid = event.getPointerId(idx)
        when (action) {
            MotionEvent.ACTION_DOWN, MotionEvent.ACTION_POINTER_DOWN -> {
                val x = event.getX(idx)
                val y = event.getY(idx)
                val stick = sticks.firstOrNull { it.pointerId == -1 && hypot(x - it.cx, y - it.cy) <= it.radius * 1.25f }
                if (stick != null) {
                    stick.pointerId = pid
                } else if (action == MotionEvent.ACTION_POINTER_DOWN && screenPointerId == -1 && hitTestButton(x, y) == null && !onDpad(x, y)) {
                    screenPointerId = pid
                }
            }
            MotionEvent.ACTION_UP, MotionEvent.ACTION_POINTER_UP -> {
                sticks.firstOrNull { it.pointerId == pid }?.let(::release)
                if (pid == screenPointerId) releaseScreenTouch()
                if (pid == dpadPointerId) releaseDpad()
            }
            MotionEvent.ACTION_CANCEL -> {
                sticks.forEach(::release)
                releaseScreenTouch()
                releaseDpad()
            }
        }

        val lifted = if (action == MotionEvent.ACTION_POINTER_UP || action == MotionEvent.ACTION_UP) idx else -1
        val newActive = mutableSetOf<Int>()
        var hitAny = false
        for (i in 0 until event.pointerCount) {
            if (i == lifted || action == MotionEvent.ACTION_CANCEL) continue
            val id = event.getPointerId(i)
            val x = event.getX(i)
            val y = event.getY(i)
            val stick = sticks.firstOrNull { it.pointerId == id }
            if (stick != null) {
                move(stick, x, y)
                hitAny = true
            } else if (id == screenPointerId) {
                screenX = x
                screenY = y
                onScreenTouch?.invoke(x, y, true)
                hitAny = true
            } else if (id == dpadPointerId) {
                dpad.move(x, y)
                newActive += dpadButtons()
                hitAny = true
            } else {
                val button = hitTestButton(x, y)
                if (button != null) {
                    newActive += button
                } else if (dpadPointerId == -1 && onDpad(x, y)) {
                    dpadPointerId = id
                    dpad.press(x, y, dpadX, dpadY, dpadReach)
                    newActive += dpadButtons()
                }
                // The console body itself never counts as touching the game's screen
                hitAny = hitAny || button != null || id == dpadPointerId || shells.any { it.second.contains(x, y) }
            }
        }

        for (old in activeButtonIds) if (old !in newActive) NativeEmulator.nativeSetButtonState(0, old, false)
        val pressed = newActive.filter { it !in activeButtonIds }
        for (cur in pressed) NativeEmulator.nativeSetButtonState(0, cur, true)
        if (hapticsEnabled && pressed.isNotEmpty()) performHapticFeedback(HapticFeedbackConstants.VIRTUAL_KEY)
        activeButtonIds.clear()
        activeButtonIds += newActive
        invalidate()
        return hitAny
    }

    private fun releaseScreenTouch() {
        if (screenPointerId == -1) return
        screenPointerId = -1
        onScreenTouch?.invoke(screenX, screenY, false)
    }

    private fun move(s: Stick, x: Float, y: Float) {
        val dx = (x - s.cx) / s.radius
        val dy = (y - s.cy) / s.radius
        val over = max(1f, hypot(dx, dy))
        setStick(s, dx / over, dy / over)
    }

    private fun release(s: Stick) {
        s.pointerId = -1
        setStick(s, 0f, 0f)
    }

    private fun setStick(s: Stick, x: Float, y: Float) {
        s.x = x
        s.y = y
        NativeEmulator.nativeSetAnalogState(0, s.index, NativeEmulator.AXIS_X, (x * 32767f).toInt().toShort())
        NativeEmulator.nativeSetAnalogState(0, s.index, NativeEmulator.AXIS_Y, (y * 32767f).toInt().toShort())
    }

    private fun onDpad(x: Float, y: Float) = hypot(x - dpadX, y - dpadY) <= dpadReach * 1.25f

    private fun dpadButtons() = buildList {
        if (dpad.x != 0) add(if (dpad.x < 0) NativeEmulator.BTN_LEFT else NativeEmulator.BTN_RIGHT)
        if (dpad.y != 0) add(if (dpad.y < 0) NativeEmulator.BTN_UP else NativeEmulator.BTN_DOWN)
    }

    private fun releaseDpad() {
        dpadPointerId = -1
        dpad.release()
    }

    private fun hitTestButton(x: Float, y: Float): Int? {
        val slop = unit * 0.22f
        // How far outside the button the finger is; the closest one wins where areas overlap
        fun gap(b: Button): Float =
            if (b.slot == Slot.FACE) hypot(x - b.cx, y - b.cy) - b.hw
            else max(abs(x - b.cx) - b.hw, abs(y - b.cy) - b.hh)
        return buttons.minByOrNull(::gap)?.takeIf { gap(it) <= slop }?.id
    }

    private fun rgb(hex: Int) = 0xFF000000.toInt() or hex

    private companion object {
        /** All in units: the radius of a face button, a D-pad's seat against the D-pad, and the space beside them. */
        const val FACE = 0.63f
        const val SEAT = 1.20f
        const val ROOM = 0.12f
    }
}
