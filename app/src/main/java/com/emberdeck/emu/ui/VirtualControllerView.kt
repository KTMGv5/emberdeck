package com.emberdeck.emu.ui

import android.annotation.SuppressLint
import android.content.Context
import android.graphics.Bitmap
import android.graphics.Camera
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.DashPathEffect
import android.graphics.Matrix
import android.graphics.Paint
import android.graphics.PointF
import android.graphics.RectF
import android.graphics.Typeface
import android.util.AttributeSet
import android.view.HapticFeedbackConstants
import android.view.MotionEvent
import android.view.View
import android.view.ViewConfiguration
import com.emberdeck.emu.R
import com.emberdeck.emu.core.NativeEmulator
import com.emberdeck.emu.model.ConsoleLights
import com.emberdeck.emu.model.ConsoleSystem
import com.emberdeck.emu.model.DeviceLayout
import com.emberdeck.emu.model.Fold
import com.emberdeck.emu.model.PadMapping
import com.emberdeck.emu.model.Palette
import com.emberdeck.emu.model.Skin
import com.emberdeck.emu.model.TouchLayout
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
        /** What it moves with, see [TouchLayout]. */
        val piece get() = if (isAb) AB else if (slot == Slot.FACE) FACES else "button$id"
        val isAb get() = id == PadMapping.AB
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
        val piece get() = "stick$index"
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
    /** The console body with a hole for the picture, or null if the controls float over it. */
    private var shell: Bitmap? = null
    private var shellIs = emptyList<Any?>()
    /** Where the picture shows: one place, or two on a console that folds. */
    private var holes = emptyList<RectF>()
    private var grips = false
    private var leftCenter = 0f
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

    /** Where the player moved the controls in this orientation, and how big they are. */
    var touchLayout = TouchLayout()
        set(value) { if (field != value) { field = value; refresh() } }
    /** How solid the controls are, from 0 to 1. If null, they are a little see-through over the picture only. */
    var opacity: Float? = null
        set(value) { field = value; invalidate() }
    /** What is printed below the picture on some bodies. */
    var gameTitle = ""
        set(value) { field = value; refresh() }
    /** Whether the D-pad can press two directions at once. */
    var diagonals = true
        set(value) { field = value; dpad.fourWay = !value }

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
    /** The player pressed the Menu button. */
    var onMenu: (() -> Unit)? = null
    private var screenPointerId = -1
    private var screenX = 0f
    private var screenY = 0f

    /** The top middle of a free place for something [w] x [h] on the console body, or null if it has to go over the picture. */
    fun freeSpot(w: Int, h: Int): PointF? {
        if (portrait && consoleSystem.fold != null) {
            // Between the shoulder buttons, so that the screens can start right below the camera
            val row = buttons.filter { it.slot == Slot.SHOULDER_LEFT || it.slot == Slot.SHOULDER_RIGHT }.minOfOrNull { it.cy } ?: return null
            val y = max(row - h / 2f, frame.shellTop.toFloat())
            val spot = RectF((width - w) / 2f, y, (width + w) / 2f, y + h)
            return if (pieces().none { RectF.intersects(bounds(it), spot) }) PointF(width / 2f, y) else null
        }
        if (!grips || w > frame.side - unit * 0.1f) return null
        val taken = pieces().map(::bounds)
        // Under the shoulder buttons, above whatever comes next
        for (left in listOf(false, true)) {
            fun mine(x: Float) = (x < width / 2f) == left
            val top = buttons.filter { it.slot == (if (left) Slot.SHOULDER_LEFT else Slot.SHOULDER_RIGHT) }.maxOfOrNull { it.cy + it.hh } ?: 0f
            val below = buttons.filter { it.slot == Slot.FACE && mine(it.cx) }.map { it.cy - it.hh } +
                sticks.filter { mine(it.cx) }.map { it.cy - it.radius * 1.1f } +
                (if (mine(dpadX)) listOf(dpadY - dpadReach * SEAT) else emptyList())
            val room = (below.minOrNull() ?: continue) - top
            if (room >= h + unit * 0.3f) {
                val half = w / 2f + unit * 0.05f
                val middle = if (left) leftCenter else (width - rightCenter)
                val fromEdge = middle.coerceIn(half, frame.side - half)
                val x = if (left) fromEdge else width - fromEdge
                val y = top + min(unit * 0.2f, (room - h) / 2)
                // The player may have moved something else there
                val spot = RectF(x - w / 2f, y, x + w / 2f, y + h)
                if (taken.none { RectF.intersects(it, spot) }) return PointF(x, y)
            }
        }
        return null
    }

    /** Lets go of everything, e.g. when a menu covers the controls mid-press. */
    fun releaseAll() {
        hold(emptySet())
        releaseScreenTouch()
        releaseDpad()
        sticks.forEach(::release)
        invalidate()
    }

    /** What the game gets to know: AB counts as both, and Menu isn't for the game. */
    private fun pressed(ids: Set<Int>): Set<Int> =
        ids.flatMapTo(mutableSetOf()) { if (it == PadMapping.AB) listOf(NativeEmulator.BTN_A, NativeEmulator.BTN_B) else listOf(it) } - PadMapping.MENU

    /** Together with AB, letting go of one of them doesn't let go of what the other still holds. */
    private fun hold(ids: Set<Int>) {
        val before = pressed(activeButtonIds)
        val now = pressed(ids)
        for (id in before - now) press(id, false)
        for (id in now - before) press(id, true)
        activeButtonIds.clear()
        activeButtonIds += ids
    }

    /** The MIC button. What it does is up to the game screen. */
    var onMic: ((pressed: Boolean) -> Unit)? = null

    /** Shows the MIC button pressed while the microphone listens. */
    var micOn = false
        set(value) { field = value; invalidate() }

    private fun isMic(id: Int) = id == PadMapping.MIC || id == NativeEmulator.BTN_L3 && consoleSystem == ConsoleSystem.NDS

    private fun press(id: Int, pressed: Boolean) {
        if (isMic(id)) onMic?.invoke(pressed) else NativeEmulator.nativeSetButtonState(0, id, pressed)
    }

    /** Whether a touch there is on the picture and on no control. */
    fun isOnPicture(x: Float, y: Float) = !isOnBody(x, y) && hitTestButton(x, y) == null && !onDpad(x, y) &&
        sticks.none { hypot(x - it.cx, y - it.cy) <= it.radius * 1.25f }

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

    /** The N64's C buttons, or the Virtual Boy's right D-pad, above and right of A and B. */
    private fun fourSmall(color: Int, textColor: Int, up: Int, down: Int, left: Int, right: Int) {
        val (x, y) = 0.75f to -1.60f
        val d = 1.15f
        face(up, "▲", color, textColor, x, y - d, 0.64f)
        face(left, "◀", color, textColor, x - d, y, 0.64f)
        face(right, "▶", color, textColor, x + d, y, 0.64f)
        face(down, "▼", color, textColor, x, y + d, 0.64f)
    }

    /** [ab]: with a smaller button that presses A and B together. */
    fun configureForSystem(system: ConsoleSystem, wii: WiiController = WiiController.NUNCHUK, ab: Boolean = false) {
        hold(emptySet())
        sticks.forEach(::release)
        consoleSystem = system
        lights = ConsoleLights.steady(system)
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
                system(NativeEmulator.BTN_L3, "", "MIC")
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
                system(PadMapping.MIC, "", "MIC")
            }
            ConsoleSystem.WII -> configureWii(wii)
            // Button ids follow the ParaLLEl N64 core's mapping
            ConsoleSystem.N64 -> {
                theme = Palette(rgb(0x5C6066), rgb(0x3A3D42), rgb(0x44474D), rgb(0xE9EBEE), rgb(0xC9CDD3), rgb(0xB9BCC2))
                face(NativeEmulator.BTN_B, "A", rgb(0x2458B8), rgb(0xE4EEFF), -0.15f, 1.95f, 1.05f)
                face(NativeEmulator.BTN_Y, "B", rgb(0x2C8A45), rgb(0xE2FFE9), -1.55f, 0.25f, 0.95f)
                fourSmall(rgb(0xE8B824), rgb(0x5E4600), NativeEmulator.BTN_X, NativeEmulator.BTN_A, NativeEmulator.BTN_L, NativeEmulator.BTN_R)
                shoulder(NativeEmulator.BTN_SELECT, "L", true)
                shoulder(NativeEmulator.BTN_L2, "Z", true)
                shoulder(NativeEmulator.BTN_R2, "R", false)
                sticks += Stick(NativeEmulator.ANALOG_LEFT, theme.stick, 0, "")
                system(NativeEmulator.BTN_START, "", "START")
            }
            ConsoleSystem.VB -> {
                theme = Palette(rgb(0x2A2A2E), rgb(0x8E1A1F), rgb(0x3A3A40), rgb(0xF1E4E4), rgb(0xE88A8A))
                face(NativeEmulator.BTN_A, "A", rgb(0xB3232B), rgb(0xFFE4E4), -0.15f, 1.95f, 1.05f)
                face(NativeEmulator.BTN_B, "B", rgb(0xB3232B), rgb(0xFFE4E4), -1.55f, 0.25f, 0.95f)
                fourSmall(rgb(0x55555D), rgb(0xF1E4E4), NativeEmulator.BTN_L2, NativeEmulator.BTN_L3, NativeEmulator.BTN_R2, NativeEmulator.BTN_R3) // the right D-pad
                shoulder(NativeEmulator.BTN_L, "L", true)
                shoulder(NativeEmulator.BTN_R, "R", false)
                selectStart()
            }
            ConsoleSystem.MINI -> {
                theme = Palette(rgb(0x3E8E7E), rgb(0x2B2F33), rgb(0x2F3A3A), Color.WHITE, rgb(0xD8FFF4))
                face(NativeEmulator.BTN_B, "B", rgb(0xF2C230), rgb(0x5E4600), -1.22f, 0.62f, 1.12f)
                face(NativeEmulator.BTN_A, "A", rgb(0xF2C230), rgb(0x5E4600), 1.20f, -0.50f, 1.12f)
                shoulder(NativeEmulator.BTN_L, "SHAKE", true)
                shoulder(NativeEmulator.BTN_R, "C", false)
                system(NativeEmulator.BTN_SELECT, "", "POWER")
            }
            ConsoleSystem.GW -> {
                theme = Palette(rgb(0xC9B27C), rgb(0x3A3430), rgb(0x5A5048), rgb(0xFFF6E0), rgb(0x5A3E2B))
                diamond(rgb(0x8A3B2E), rgb(0x8A3B2E), List(4) { rgb(0xFFEBD8) })
                shoulder(NativeEmulator.BTN_L, "L", true)
                shoulder(NativeEmulator.BTN_R, "R", false)
                selectStart()
            }
        }
        if (ab && system.hasAb) {
            val faces = buttons.filter { it.slot == Slot.FACE }
            val a = faces.first { it.id == NativeEmulator.BTN_A }
            // In the corner the others leave free, or above two that are level
            val (x, y) = if (faces.size == 4) -1.9f to -1.9f else if (system == ConsoleSystem.NES) 0f to -1.5f else -1.05f to -1.42f
            face(PadMapping.AB, "AB", a.color, a.textColor, x, y, AB_SIZE)
        }
        // Between Select and Start, or after the others
        val row = buttons.filter { it.slot == Slot.SYSTEM }
        val menu = Button(PadMapping.MENU, ControlArt.MENU, Slot.SYSTEM, theme.pill, theme.pillText, caption = "MENU")
        buttons.add(buttons.indexOf(row.last()) + (if (row.size == 2) 0 else 1), menu)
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
        fun device(wrap: Boolean) = DeviceLayout(w, h, aspect, topInset, min(8 * dp, w * 0.02f).toInt(), twoScreens, ((if (sticks.isEmpty()) 320 else 345) * dp).toInt(), wrap)
        frame = device(wrap = showGrips)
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
        if (!portrait && !grips && showGrips) frame = device(wrap = false)
        if (grips) unit *= gripScale
        captionPaint.textSize = unit * 0.25f

        val leftX = if (grips) frame.gripCenter(leftHalf * unit, cutoutLeft) else w * (if (portrait) 0.235f else 0.115f)
        val rightX = if (grips) w - frame.gripCenter(rightHalf * unit, cutoutRight) else w * (if (portrait) 0.765f else 0.885f)

        leftCenter = leftX
        rightCenter = rightX
        val pad = touchLayout[DPAD]
        dpadX = leftX + pad.dx * w
        dpadY = (if (leftStick) y(0.715f, 0.74f) else y(0.50f, 0.60f)) + pad.dy * h
        dpadReach = unit * dpadSize * pad.scale
        for (s in sticks) {
            val left = s.index == NativeEmulator.ANALOG_LEFT
            s.cx = if (left) leftX else rightX
            s.cy = if (left) y(0.375f, 0.40f) else y(0.76f, 0.80f)
            s.radius = unit * (if (left) 1.0f else 0.72f)
            val change = touchLayout[s.piece]
            s.cx += change.dx * w
            s.cy += change.dy * h
            s.radius *= change.scale
        }

        val faceX = if (grips) rightX - (faceFrom + faceTo) / 2 * unit else rightX
        val faceY = if (rightStick) y(0.42f, 0.46f) else y(0.50f, 0.60f)
        for (b in faces) {
            val change = touchLayout[b.piece]
            // Each group grows around its own middle
            val pivotX = if (b.isAb) b.dx else 0f
            val pivot = if (b.isAb) b.dy else 0f
            val radius = unit * FACE
            b.cx = faceX + (pivotX + (b.dx - pivotX) * change.scale) * radius + change.dx * w
            b.cy = faceY + (pivot + (b.dy - pivot) * change.scale) * radius + change.dy * h
            b.hw = radius * b.scale * change.scale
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
        val captioned = system.any { it.id != PadMapping.MENU && it.caption.isNotEmpty() }
        val gap = unit * (if (captioned) 1.75f else 1.25f)
        fun row(buttons: List<Button>, middle: Float) = buttons.forEachIndexed { i, b ->
            b.hw = unit * (if (captioned) 0.52f else 0.34f)
            b.hh = unit * (if (captioned) 0.19f else 0.34f)
            b.cx = middle + (i - (buttons.size - 1) / 2f) * gap
            b.cy = y(if (captioned) 0.90f else 0.885f, 0.91f)
        }
        if (grips) {
            // Out of the picture: some on the left, the others on the right
            val left = if (system.size > 3) 2 else 1
            row(system.take(left), leftX)
            row(system.drop(left), rightX)
        } else {
            row(system, w * 0.5f)
        }
        for (b in buttons) if (b.slot != Slot.FACE) {
            val change = touchLayout[b.piece]
            b.cx += change.dx * w
            b.cy += change.dy * h
            b.hw *= change.scale
            b.hh *= change.scale
        }
        // Whatever happened to the layout since, nothing may end up out of reach
        nudges.clear()
        for (piece in pieces()) {
            val (dx, dy) = backInside(bounds(piece))
            if (dx == 0f && dy == 0f) continue
            shift(piece, dx, dy)
            nudges[piece] = dx to dy
        }
        if (moving) return
        look = skin.palette(theme, customColors)
        renderShells(w, h, rightStick)
        renderControls()
    }

    /* ---- Pieces: what the player can move and resize ---- */

    private fun pieces(): List<String> = listOf(DPAD) + sticks.map { it.piece } + buttons.map { it.piece }.distinct()

    private fun bounds(piece: String): RectF {
        if (piece == DPAD) return around(dpadX, dpadY, dpadReach * SEAT, dpadReach * SEAT)
        sticks.firstOrNull { it.piece == piece }?.let { return around(it.cx, it.cy, it.radius * 1.1f, it.radius * 1.1f) }
        val all = RectF()
        for (b in buttons) if (b.piece == piece) all.union(around(b.cx, b.cy, b.hw, b.hh).apply { if (b.caption.isNotEmpty()) bottom += unit * 0.45f })
        return all
    }

    private fun around(x: Float, y: Float, hw: Float, hh: Float) = RectF(x - hw, y - hh, x + hw, y + hh)

    private fun shift(piece: String, dx: Float, dy: Float) {
        if (piece == DPAD) { dpadX += dx; dpadY += dy }
        for (s in sticks) if (s.piece == piece) { s.cx += dx; s.cy += dy }
        for (b in buttons) if (b.piece == piece) { b.cx += dx; b.cy += dy }
    }

    private fun backInside(r: RectF): Pair<Float, Float> {
        fun back(from: Float, to: Float, size: Int) = if (from < 0) -from else if (to > size) max(size - to, -from) else 0f
        return back(r.left, r.right, width) to back(r.top, r.bottom, height)
    }

    /** What the player is changing. Touches move controls instead of playing while [editing]. */
    var editing = false
        set(value) {
            releaseAll()
            field = value
            selected = null
            invalidate()
        }
    var onEdit: (() -> Unit)? = null
    private var selected: String? = null
    /** Whether pieces jump to a grid, which is symmetrical to the middle of the screen. */
    var snap = true
        set(value) { field = value; invalidate() }
    private val cell get() = min(width, height) / 27f
    /** Where the finger wants the middle of the piece, though the grid may have it elsewhere. */
    private var wantX = 0f
    private var dragging = false
    private var wantY = 0f
    private var moving = false
    /** How far [layoutControls] had to move pieces to keep them on the screen. */
    private val nudges = mutableMapOf<String, Pair<Float, Float>>()
    private var grabX = 0f
    private var grabY = 0f
    private var pinch = 0f
    private var pinchScale = 1f
    private val outline = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE }

    val hasSelection get() = selected != null

    /** The size of the chosen control, or of the first one if none is, as then all change together. */
    var editScale: Float
        get() = touchLayout[selected ?: DPAD].scale
        set(value) {
            var next = touchLayout
            for (piece in selected?.let(::listOf) ?: pieces()) next = next.with(piece, next[piece].copy(scale = value))
            applyEdit(next)
            renderControls(selected)
        }

    /** Puts the chosen control back, or all of them. */
    fun resetEdit() {
        touchLayout = selected?.let { touchLayout.with(it, TouchLayout.Change()) } ?: TouchLayout()
        onEdit?.invoke()
    }

    /** Only moves things around, as painting all of them again would be too slow while a finger drags. */
    private fun applyEdit(next: TouchLayout) {
        moving = true
        touchLayout = next
        moving = false
    }

    private fun edit(event: MotionEvent) {
        when (event.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                val x = event.x
                val y = event.y
                val slop = unit * 0.3f
                // Small ones first, as a big one can lie around them
                selected = pieces().filter { p -> bounds(p).apply { inset(-slop, -slop) }.contains(x, y) }
                    .minByOrNull { bounds(it).let { b -> b.width() * b.height() } }
                grab(x, y)
                dragging = false
                onEdit?.invoke()
            }
            MotionEvent.ACTION_POINTER_DOWN -> if (event.pointerCount == 2) {
                pinch = spread(event)
                pinchScale = editScale
            }
            MotionEvent.ACTION_MOVE -> {
                val piece = selected
                if (event.pointerCount >= 2) {
                    if (piece != null && pinch > 0) editScale = pinchScale * spread(event) / pinch
                } else if (piece != null) {
                    if (!dragging && hypot(event.x - grabX, event.y - grabY) < ViewConfiguration.get(context).scaledTouchSlop) return
                    dragging = true
                    wantX += event.x - grabX
                    wantY += event.y - grabY
                    grabX = event.x
                    grabY = event.y
                    moveTo(piece, if (snap) snapped(wantX, width) else wantX, if (snap) snapped(wantY, height) else wantY)
                }
            }
            MotionEvent.ACTION_POINTER_UP -> {
                // Go on from the finger that stays
                val stays = if (event.actionIndex == 0) 1 else 0
                grab(event.getX(stays), event.getY(stays))
                pinch = 0f
            }
            MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> onEdit?.invoke()
        }
        invalidate()
    }

    private fun grab(x: Float, y: Float) {
        grabX = x
        grabY = y
        val b = bounds(selected ?: return)
        wantX = b.centerX()
        wantY = b.centerY()
    }

    /** The lines go out from the middle, so that both sides can be the same. */
    private fun snapped(at: Float, size: Int) = size / 2f + Math.round((at - size / 2f) / cell) * cell

    /** Puts the middle of [piece] there, or as near as the edges allow. */
    private fun moveTo(piece: String, x: Float, y: Float) {
        val b = bounds(piece)
        val dx = (x - b.centerX()).coerceIn(min(0f, -b.left), max(0f, width - b.right))
        val dy = (y - b.centerY()).coerceIn(min(0f, -b.top), max(0f, height - b.bottom))
        val now = touchLayout[piece]
        val (nx, ny) = nudges[piece] ?: (0f to 0f)
        applyEdit(touchLayout.with(piece, now.copy(dx = now.dx + (nx + dx) / width, dy = now.dy + (ny + dy) / height)))
    }

    private fun spread(event: MotionEvent) = hypot(event.getX(0) - event.getX(1), event.getY(0) - event.getY(1))

    /** The ids and names of all buttons, for the player to choose from. */
    fun buttonNames(): List<Pair<Int, String>> {
        val dirs = listOf(NativeEmulator.BTN_UP to "D-pad up", NativeEmulator.BTN_DOWN to "D-pad down", NativeEmulator.BTN_LEFT to "D-pad left", NativeEmulator.BTN_RIGHT to "D-pad right")
        return buttons.filter { it.id < PadMapping.MENU || it.id == PadMapping.MIC }.map { b ->
            b.id to when {
                b.label == ControlArt.HOME -> "Home"
                b.label.isNotEmpty() -> b.label
                else -> b.caption
            }.let { if (it.length > 2) it.lowercase().replaceFirstChar(Char::uppercase) else it }
        } + dirs
    }

    val hasLeftStick get() = sticks.any { it.index == NativeEmulator.ANALOG_LEFT }

    private var lamps: List<RectF> = emptyList()

    /** Whether there are any to be seen. */
    val hasLamps get() = shell != null && lamps.isNotEmpty()

    /** The colors of the lights in the hinge, see [ConsoleLights]. */
    var lights: List<Int> = emptyList()
        set(value) {
            if (value == field) return
            field = value
            if (hasLamps) invalidate()
        }

    private fun renderShells(w: Int, h: Int, rightStick: Boolean) {
        if (!portrait && !grips) {
            shell = null
            shellIs = emptyList()
            return
        }
        val f = frame
        val fold = Fold.of(aspect)
        val picture = RectF(f.pictureLeft.toFloat(), f.pictureTop.toFloat(), (f.pictureLeft + f.pictureWidth).toFloat(), (f.pictureTop + f.pictureHeight).toFloat())
        holes = fold?.screens(picture.left, picture.top, picture.width(), picture.height())?.map { RectF(it.left, it.top, it.right, it.bottom) } ?: listOf(picture)
        // The arcade has the game's name in lights
        val name = if (skin == Skin.ARCADE && gameTitle.isNotEmpty()) gameTitle else "EMBERDECK"
        // Painting all of it takes a while, so only if it really changed
        val now = listOf(skin, look.shell, w, h, unit, holes, f.shellTop, name, rightStick)
        if (now == shellIs && shell != null) return
        shellIs = now
        val panes = holes.map { ShellArt.Pane(it, RectF(it.left - f.rim, it.top - f.rim, it.right + f.rim, it.bottom + f.rim + f.strip)) }
        val deck = RectF(0f, if (portrait) f.shellTop.toFloat() else 0f, w.toFloat(), h.toFloat())
        val line = min(resources.displayMetrics.density, min(w, h) / 390f)
        val screen = ShellArt.Screen(panes, f.strip.toFloat(), name)
        lamps = ShellArt.lamps(screen, RectF(0f, 0f, w.toFloat(), h.toFloat()), line, portrait)
        shell = ShellArt.render(skin, look.shell, w, h, unit, line, screen, deck).also { art ->
            if (portrait && !rightStick && consoleSystem.fold == null && skin != Skin.BLUEPRINT) with(ShellArt) { Canvas(art).speaker(w * 0.88f, deck.top + deck.height() * 0.905f, unit * 0.8f) }
        }
    }

    private fun isOnBody(x: Float, y: Float) = shell != null && holes.none { it.contains(x, y) }

    /** Whether the picture is behind the controls, without a console body. */
    val isFloating get() = shell == null

    /** Whether the game wants to know about a finger there. One beside a button is only a miss otherwise. */
    var touchesGame: (Float, Float) -> Boolean = { _, _ -> false }

    /** All of them, or [only] one piece. */
    private fun renderControls(only: String? = null) {
        val finish = skin.finish
        val order = buttons.filter { it.slot == Slot.FACE }.map { it.id } // AB is the last
        for (b in buttons) {
            val size = when (b.slot) {
                Slot.FACE -> b.hh * (if (b.isAb) 0.8f else 0.92f)
                Slot.SYSTEM -> b.hh * 1.15f
                else -> b.hh * (if (b.label.length > 2) 0.82f else 1.05f)
            }
            val face = b.slot == Slot.FACE
            val color = if (face) skin.face(b.color, order.indexOf(b.id), customColors) else look.pill
            if (only != null && b.piece != only) continue
            // On the original, some system buttons have an ink of their own
            val ink = if (face) skin.ink(b.textColor, color) else if (skin == Skin.CONSOLE || skin == Skin.CLEAR) b.textColor else look.pillText
            b.up = ControlArt.button(b.hw, b.hh, color, ink, b.label, size, false, finish, skin.accent)
            b.down = ControlArt.button(b.hw, b.hh, color, ink, b.label, size, true, finish, skin.accent)
        }
        if (only == null || only == DPAD) {
            dpadSeat = ControlArt.dish(dpadReach * SEAT, 0.20f)
            dpadArt = ControlArt.dpad(dpadReach, look.dpad, finish, skin.accent)
        }
        for (s in sticks) {
            if (only != null && s.piece != only) continue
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
        demoPicture?.let {
            canvas.drawColor(Color.BLACK)
            val f = frame
            canvas.drawBitmap(it, null, RectF(f.pictureLeft.toFloat(), f.pictureTop.toFloat(), (f.pictureLeft + f.pictureWidth).toFloat(), (f.pictureTop + f.pictureHeight).toFloat()), artPaint)
        }
        shell?.let {
            canvas.drawBitmap(it, 0f, 0f, artPaint)
            with(ShellArt) { for ((spot, color) in lamps.zip(lights)) canvas.lamp(spot, color) }
        }
        // Over the picture the controls let some of the game through
        fun onBody(x: Float, y: Float) = isOnBody(x, y).also { artPaint.alpha = ((opacity ?: if (it) 1f else 0.8f) * 255).toInt() }

        onBody(dpadX, dpadY)
        canvas.centered(dpadSeat, dpadX, dpadY)
        drawDpad(canvas)
        for (s in sticks) {
            onBody(s.cx, s.cy)
            canvas.centered(s.seat, s.cx, s.cy)
            val travel = s.radius * 0.42f
            canvas.centered(s.knob, s.cx + s.x * travel, s.cy + s.y * travel)
        }
        for (b in buttons) {
            captionPaint.color = if (onBody(b.cx, b.cy)) look.caption else Color.WHITE
            captionPaint.alpha = artPaint.alpha
            canvas.centered(if (b.id in activeButtonIds || micOn && isMic(b.id)) b.down else b.up, b.cx, b.cy)
            if (b.caption.isNotEmpty()) canvas.drawText(b.caption, b.cx, b.cy + b.hh + unit * 0.38f, captionPaint)
        }
        if (editing) drawOutlines(canvas)
    }

    private fun drawOutlines(canvas: Canvas) {
        val dp = resources.displayMetrics.density
        outline.pathEffect = null
        if (snap) {
            outline.strokeWidth = max(1f, dp * 0.5f)
            for (size in listOf(width, height)) for (i in -(size / 2 / cell).toInt()..(size / 2 / cell).toInt()) {
                outline.color = Color.argb(if (i == 0) 120 else 38, 255, 255, 255)
                val at = size / 2f + i * cell
                if (size == width) canvas.drawLine(at, 0f, at, height.toFloat(), outline) else canvas.drawLine(0f, at, width.toFloat(), at, outline)
            }
        }
        val mine = selected?.let(::bounds)
        for (piece in pieces()) {
            val chosen = piece == selected
            // A line through everything that is level with the chosen one
            if (mine != null && !chosen) bounds(piece).let { b ->
                outline.pathEffect = null
                outline.color = context.lookColor(R.attr.gold)
                outline.strokeWidth = 1.5f * dp
                if (abs(b.centerY() - mine.centerY()) < 1.5f) canvas.drawLine(min(b.centerX(), mine.centerX()), b.centerY(), max(b.centerX(), mine.centerX()), b.centerY(), outline)
                if (abs(b.centerX() - mine.centerX()) < 1.5f) canvas.drawLine(b.centerX(), min(b.centerY(), mine.centerY()), b.centerX(), max(b.centerY(), mine.centerY()), outline)
            }
            outline.color = if (chosen) context.lookColor(R.attr.ember) else Color.argb(150, 255, 255, 255)
            outline.strokeWidth = (if (chosen) 3 else 1) * dp
            outline.pathEffect = if (chosen) null else DashPathEffect(floatArrayOf(5 * dp, 4 * dp), 0f)
            canvas.drawRoundRect(bounds(piece).apply { inset(-3 * dp, -3 * dp) }, 12 * dp, 12 * dp, outline)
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
        if (editing) {
            edit(event)
            return true
        }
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
                } else if (action == MotionEvent.ACTION_POINTER_DOWN && screenPointerId == -1 && touchesGame(x, y) && !isOnBody(x, y) &&
                    hitTestButton(x, y) == null && !onDpad(x, y)) {
                    screenPointerId = pid
                }
            }
            MotionEvent.ACTION_UP, MotionEvent.ACTION_POINTER_UP -> {
                sticks.firstOrNull { it.pointerId == pid }?.let(::release)
                if (pid == screenPointerId) releaseScreenTouch()
                if (pid == dpadPointerId) releaseDpad()
                else if (PadMapping.MENU in activeButtonIds && hitTestButton(event.getX(idx), event.getY(idx)) == PadMapping.MENU) post { onMenu?.invoke() }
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
                // Everything since the last event, or quick turns would be missed
                for (n in 0 until event.historySize) dpad.move(event.getHistoricalX(i, n), event.getHistoricalY(i, n))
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
                hitAny = hitAny || button != null || id == dpadPointerId || isOnBody(x, y)
            }
        }

        val more = newActive.any { it !in activeButtonIds }
        hold(newActive)
        if (hapticsEnabled && more) performHapticFeedback(HapticFeedbackConstants.VIRTUAL_KEY)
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
        const val DPAD = "dpad"
        const val FACES = "faces"
        const val AB = "ab"
        const val AB_SIZE = 0.76f

        /** All in units: the radius of a face button, a D-pad's seat against the D-pad, and the space beside them. */
        const val FACE = 0.63f
        const val SEAT = 1.20f
        const val ROOM = 0.12f
    }
}
