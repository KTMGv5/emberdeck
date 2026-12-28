package com.emberdeck.emu.ui

import android.view.MotionEvent
import android.view.Surface
import android.view.View
import com.emberdeck.emu.core.NativeEmulator
import com.emberdeck.emu.model.PictureCurve
import com.emberdeck.emu.model.ScreenFinger
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit

/** What a game is seen on. There is one for each graphics API, and each has a thread that draws. */
interface GameView {
    val runner: GameRunner
    fun onPause()
    fun onResume()

    /** Draws every frame on [surface] too, or no longer if it is null. Returns once the old one isn't used any more. */
    fun showOnTv(surface: Surface?, width: Int, height: Int)
}

/**
 * Loads and runs a game on the drawing thread of a [GameView], as a core may only be used where its
 * graphics are. [queue] has to run what it gets on that thread, in order.
 */
class GameRunner(private val view: View, private val queue: (Runnable) -> Unit) {
    var touchPointerEnabled: Boolean = false
    var onGameLoaded: ((success: Boolean, error: String) -> Unit)? = null
    /** UI thread. Nothing can be drawn any more, though the game itself may be fine. */
    var onGraphicsLost: (() -> Unit)? = null
    /** UI thread. The game has switched the console off or crashed it. */
    var onEnded: ((why: String) -> Unit)? = null

    /** Freezes the game while still drawing the last frame. */
    @Volatile
    var paused: Boolean = false

    @Volatile
    private var pendingLoad: LoadParams? = null

    /** Drawing thread. Queued work can run before there is a renderer, when cores can't be given one. */
    private var ready = false
    @Volatile
    private var gameRunning: Boolean = false
    @Volatile
    var unloaded: Boolean = false
        private set
    /** The game itself is over, so its state is nothing to go on from. */
    @Volatile
    var ended: Boolean = false
        private set

    private data class LoadParams(
        val corePath: String,
        val romPath: String,
        val systemDir: String,
        val saveDir: String,
        val sramPath: String,
        val preferHwGl: Boolean
    )

    /** Runs on the drawing thread, whether there is a game or not. */
    fun post(action: () -> Unit) = queue(Runnable(action))

    fun startEmulation(
        corePath: String,
        romPath: String,
        systemDir: String,
        saveDir: String,
        sramPath: String,
        preferHwGl: Boolean
    ) {
        unloaded = false
        ended = false
        val params = LoadParams(corePath, romPath, systemDir, saveDir, sramPath, preferHwGl)
        pendingLoad = params
        queue {
            tryLoadPending()
        }
    }

    /** Runs [action] on the drawing thread if a game is loaded, then [onDone] on the UI thread. */
    fun <T> withGame(action: () -> T, onDone: (T?) -> Unit = {}) {
        queue {
            val result = if (gameRunning && !unloaded) action() else null
            view.post { onDone(result) }
        }
    }

    fun saveSramAsync(sramPath: String, onDone: ((Boolean) -> Unit)? = null) {
        if (!gameRunning || unloaded) {
            onDone?.invoke(false)
            return
        }
        queue {
            val ok = if (gameRunning && !unloaded) NativeEmulator.nativeSaveSRAM(sramPath) else false
            onDone?.let { cb -> view.post { cb(ok) } }
        }
    }

    /**
     * MUST be called BEFORE GameView.onPause() so that the thread actually
     * runs the save before pausing.
     */
    fun saveSramSync(sramPath: String, timeoutMs: Long = 1500L, afterSave: () -> Unit = {}): Boolean {
        if (!gameRunning || unloaded) return false
        val latch = CountDownLatch(1)
        var saved = false
        queue {
            try {
                if (gameRunning && !unloaded) {
                    saved = NativeEmulator.nativeSaveSRAM(sramPath)
                    afterSave()
                }
            } finally {
                latch.countDown()
            }
        }
        try {
            latch.await(timeoutMs, TimeUnit.MILLISECONDS)
        } catch (_: InterruptedException) {
        }
        return saved
    }

    /**
     * MUST be called BEFORE GameView.onPause() when the Activity is finishing
     * so both saveSRAM() and retro_unload_game() flush core-managed saves cleanly.
     */
    fun stopEmulationSync(sramPath: String?, timeoutMs: Long = 2000L, beforeUnload: () -> Unit = {}) {
        pendingLoad = null
        if (unloaded) return
        val latch = CountDownLatch(1)
        queue {
            try {
                if (!unloaded) {
                    unloaded = true
                    if (gameRunning) {
                        if (!sramPath.isNullOrEmpty()) {
                            NativeEmulator.nativeSaveSRAM(sramPath)
                        }
                        beforeUnload()
                        NativeEmulator.nativeUnload()
                        gameRunning = false
                    }
                    NativeEmulator.nativeDestroyGL()
                }
            } finally {
                latch.countDown()
            }
        }
        try {
            latch.await(timeoutMs, TimeUnit.MILLISECONDS)
        } catch (_: InterruptedException) {
        }
    }

    @Synchronized
    private fun takePendingLoad(): LoadParams? {
        val req = pendingLoad
        pendingLoad = null
        return req
    }

    /** Drawing thread, once cores can use the renderer. */
    fun rendererReady() {
        ready = true
        tryLoadPending()
    }

    /** Drawing thread. There is nothing to draw with, so no game can start. */
    fun rendererFailed(why: String) {
        pendingLoad = null
        view.post { onGameLoaded?.invoke(false, why) }
    }

    /** Drawing thread. */
    fun graphicsLost() {
        view.post { onGraphicsLost?.invoke() }
    }

    /** Drawing thread, before every picture: the game goes on by as much time as has passed. */
    fun advance() {
        tryLoadPending()
        if (gameRunning && !unloaded) {
            if (paused) NativeEmulator.nativeIdleAchievements() else NativeEmulator.nativeRunFrame()
            if (!ended && NativeEmulator.nativeHasEnded()) {
                ended = true
                val why = NativeEmulator.nativeGetLastError()
                view.post { onEnded?.invoke(why) }
            }
        }
    }

    private fun tryLoadPending() {
        if (!ready) return
        val req = takePendingLoad() ?: return
        val ok = NativeEmulator.nativeLoadGame(
            req.corePath,
            req.romPath,
            req.systemDir,
            req.saveDir,
            req.preferHwGl
        )
        if (ok) {
            gameRunning = true
            NativeEmulator.nativeLoadSRAM(req.sramPath)
            view.post { onGameLoaded?.invoke(true, "") }
        } else {
            val err = NativeEmulator.nativeGetLastError().ifBlank { "Failed to load core/ROM" }
            gameRunning = false
            view.post { onGameLoaded?.invoke(false, err) }
        }
    }

    private var stylusDown = false
    private var lastX = 0f
    private var lastY = 0f
    private val finger = ScreenFinger()
    /** The picture is bent like a CRT's, see [PictureCurve]. */
    var curved = false

    fun touch(event: MotionEvent): Boolean {
        if (!touchPointerEnabled) return false
        val lifted = when (event.actionMasked) {
            MotionEvent.ACTION_UP, MotionEvent.ACTION_POINTER_UP -> event.actionIndex
            else -> -1
        }
        val down = if (event.actionMasked == MotionEvent.ACTION_CANCEL) emptyList()
            else (0 until event.pointerCount).filter { it != lifted }.map(event::getPointerId)
        val now = finger.follow(down, event.eventTime)
        if (now == null) stylus(lastX, lastY, false)
        else event.findPointerIndex(now).let { stylus(event.getX(it), event.getY(it), true) }
        return true
    }

    /** Whether the game's own picture is there. */
    fun isOnPicture(x: Float, y: Float): Boolean {
        val (left, top, w, h) = NativeEmulator.nativeGetViewport()
        return x >= left && y >= top && x < left + w && y < top + h
    }

    /** Touches the console's screen. View pixels are mapped onto the game picture. */
    fun stylus(x: Float, y: Float, pressed: Boolean) {
        if (!touchPointerEnabled) return
        val (left, top, w, h) = NativeEmulator.nativeGetViewport()
        if (w <= 0 || h <= 0) return
        val fx = (x - left) / w
        val fy = (y - top) / h
        // A touch must begin on the picture, but may be dragged past its edge
        if (pressed && !stylusDown && (fx !in 0f..1f || fy !in 0f..1f)) return
        if (!pressed && !stylusDown) return
        stylusDown = pressed
        lastX = x
        lastY = y
        val (px, py) = if (curved) PictureCurve.crt(fx, fy) else fx to fy
        NativeEmulator.nativeSetPointerState(toPointer(px), toPointer(py), pressed)
    }

    // Libretro pointer range is [-0x7FFF, +0x7FFF]
    private fun toPointer(f: Float): Short = ((f.coerceIn(0f, 1f) * 2f - 1f) * 0x7FFF).toInt().toShort()
}
