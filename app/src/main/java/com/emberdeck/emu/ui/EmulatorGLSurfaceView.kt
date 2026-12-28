package com.emberdeck.emu.ui

import android.annotation.SuppressLint
import android.content.Context
import android.opengl.EGL14
import android.opengl.EGLSurface
import android.opengl.GLSurfaceView
import android.util.AttributeSet
import android.util.Log
import android.view.MotionEvent
import android.view.Surface
import com.emberdeck.emu.core.NativeEmulator
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import javax.microedition.khronos.egl.EGL10
import javax.microedition.khronos.egl.EGLConfig
import javax.microedition.khronos.egl.EGLDisplay
import javax.microedition.khronos.opengles.GL10

class EmulatorGLSurfaceView @JvmOverloads constructor(
    context: Context,
    attrs: AttributeSet? = null
) : GLSurfaceView(context, attrs) {

    var touchPointerEnabled: Boolean = false
    var onGameLoaded: ((success: Boolean, error: String) -> Unit)? = null

    /** Freezes the game while still drawing the last frame. */
    @Volatile
    var paused: Boolean = false

    @Volatile
    private var pendingLoad: LoadParams? = null

    /** GL thread. Queued work can run before there is a context, when cores can't be given one. */
    private var glReady = false
    @Volatile
    private var gameRunning: Boolean = false
    @Volatile
    private var unloaded: Boolean = false

    private data class LoadParams(
        val corePath: String,
        val romPath: String,
        val systemDir: String,
        val saveDir: String,
        val sramPath: String,
        val preferHwGl: Boolean
    )

    init {
        setEGLContextClientVersion(3)
        setEGLConfigChooser(ResilientEglConfigChooser())
        preserveEGLContextOnPause = true
        setRenderer(EmuRenderer())
        renderMode = RENDERMODE_CONTINUOUSLY
    }

    fun startEmulation(
        corePath: String,
        romPath: String,
        systemDir: String,
        saveDir: String,
        sramPath: String,
        preferHwGl: Boolean
    ) {
        unloaded = false
        val params = LoadParams(corePath, romPath, systemDir, saveDir, sramPath, preferHwGl)
        pendingLoad = params
        queueEvent {
            tryLoadPending()
        }
    }

    /** Runs [action] on the GL thread if a game is loaded, then [onDone] on the UI thread. */
    fun <T> withGame(action: () -> T, onDone: (T?) -> Unit = {}) {
        queueEvent {
            val result = if (gameRunning && !unloaded) action() else null
            post { onDone(result) }
        }
    }

    fun saveSramAsync(sramPath: String, onDone: ((Boolean) -> Unit)? = null) {
        if (!gameRunning || unloaded) {
            onDone?.invoke(false)
            return
        }
        queueEvent {
            val ok = if (gameRunning && !unloaded) NativeEmulator.nativeSaveSRAM(sramPath) else false
            onDone?.let { cb -> post { cb(ok) } }
        }
    }

    /**
     * MUST be called BEFORE super/glSurfaceView.onPause() so the GLThread actually
     * runs the save before pausing.
     */
    fun saveSramSync(sramPath: String, timeoutMs: Long = 1500L, afterSave: () -> Unit = {}): Boolean {
        if (!gameRunning || unloaded) return false
        val latch = CountDownLatch(1)
        var saved = false
        queueEvent {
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
     * MUST be called BEFORE glSurfaceView.onPause() when the Activity is finishing
     * so both saveSRAM() and retro_unload_game() flush core-managed saves cleanly.
     */
    fun stopEmulationSync(sramPath: String?, timeoutMs: Long = 2000L, beforeUnload: () -> Unit = {}) {
        pendingLoad = null
        if (unloaded) return
        val latch = CountDownLatch(1)
        queueEvent {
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

    private fun tryLoadPending() {
        if (!glReady) return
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
            post { onGameLoaded?.invoke(true, "") }
        } else {
            val err = NativeEmulator.nativeGetLastError().ifBlank { "Failed to load core/ROM" }
            gameRunning = false
            post { onGameLoaded?.invoke(false, err) }
        }
    }

    private var stylusDown = false

    @SuppressLint("ClickableViewAccessibility")
    override fun onTouchEvent(event: MotionEvent): Boolean {
        if (!touchPointerEnabled) return false
        when (event.actionMasked) {
            MotionEvent.ACTION_DOWN, MotionEvent.ACTION_MOVE -> stylus(event.x, event.y, true)
            MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> stylus(event.x, event.y, false)
        }
        return true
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
        stylusDown = pressed
        NativeEmulator.nativeSetPointerState(toPointer(fx), toPointer(fy), pressed)
    }

    // Libretro pointer range is [-0x7FFF, +0x7FFF]
    private fun toPointer(f: Float): Short = ((f.coerceIn(0f, 1f) * 2f - 1f) * 0x7FFF).toInt().toShort()

    /* ---- The same picture on a TV ---- */

    private class Tv(val display: android.opengl.EGLDisplay, val surface: EGLSurface, val width: Int, val height: Int)

    /** GL thread. */
    private var tv: Tv? = null

    /** Draws every frame on [surface] too, or no longer if it is null. Returns once the old one isn't used any more. */
    fun showOnTv(surface: Surface?, width: Int, height: Int) {
        val latch = CountDownLatch(1)
        queueEvent {
            tv?.let { EGL14.eglDestroySurface(it.display, it.surface) }
            tv = null
            if (surface != null && surface.isValid) tv = openTv(surface, width, height)
            latch.countDown()
        }
        try {
            latch.await(1000L, TimeUnit.MILLISECONDS)
        } catch (_: InterruptedException) {
        }
    }

    private fun openTv(surface: Surface, width: Int, height: Int): Tv? {
        val display = EGL14.eglGetCurrentDisplay()
        val context = EGL14.eglGetCurrentContext()
        val id = IntArray(1)
        val count = IntArray(1)
        val configs = arrayOfNulls<android.opengl.EGLConfig>(1)
        if (!EGL14.eglQueryContext(display, context, EGL14.EGL_CONFIG_ID, id, 0) ||
            !EGL14.eglChooseConfig(display, intArrayOf(EGL14.EGL_CONFIG_ID, id[0], EGL14.EGL_NONE), 0, configs, 0, 1, count, 0) || count[0] < 1
        ) return null
        val window = try {
            EGL14.eglCreateWindowSurface(display, configs[0], surface, intArrayOf(EGL14.EGL_NONE), 0)
        } catch (_: IllegalArgumentException) {
            null
        }
        if (window == null || window == EGL14.EGL_NO_SURFACE) {
            Log.w("Emberdeck-EGL", "No surface for the TV: ${EGL14.eglGetError()}")
            return null
        }
        return Tv(display, window, width, height)
    }

    private fun drawOnTv() {
        val tv = tv ?: return
        val context = EGL14.eglGetCurrentContext()
        val draw = EGL14.eglGetCurrentSurface(EGL14.EGL_DRAW)
        val read = EGL14.eglGetCurrentSurface(EGL14.EGL_READ)
        if (EGL14.eglMakeCurrent(tv.display, tv.surface, tv.surface, context)) {
            EGL14.eglSwapInterval(tv.display, 0) // the phone's screen sets the pace, not both
            NativeEmulator.nativeRenderAlone(tv.width, tv.height)
            EGL14.eglSwapBuffers(tv.display, tv.surface)
        }
        EGL14.eglMakeCurrent(tv.display, draw, read, context)
    }

    private inner class EmuRenderer : Renderer {
        override fun onSurfaceCreated(gl: GL10?, config: EGLConfig?) {
            NativeEmulator.nativeInitGL()
            glReady = true
            tryLoadPending()
        }

        override fun onSurfaceChanged(gl: GL10?, width: Int, height: Int) {
            NativeEmulator.nativeResizeGL(width, height)
            tryLoadPending()
        }

        override fun onDrawFrame(gl: GL10?) {
            if (pendingLoad != null) {
                tryLoadPending()
            }
            if (gameRunning && !unloaded) {
                if (paused) NativeEmulator.nativeIdleAchievements() else NativeEmulator.nativeRunFrame()
            }
            NativeEmulator.nativeRender()
            drawOnTv()
        }
    }

    private class ResilientEglConfigChooser : EGLConfigChooser {
        override fun chooseConfig(egl: EGL10, display: EGLDisplay): EGLConfig {
            val candidates = listOf(
                intArrayOf(
                    EGL10.EGL_RENDERABLE_TYPE, EGL_OPENGL_ES3_BIT,
                    EGL10.EGL_SURFACE_TYPE, EGL10.EGL_WINDOW_BIT,
                    EGL10.EGL_RED_SIZE, 8,
                    EGL10.EGL_GREEN_SIZE, 8,
                    EGL10.EGL_BLUE_SIZE, 8,
                    EGL10.EGL_ALPHA_SIZE, 8,
                    EGL10.EGL_DEPTH_SIZE, 24,
                    EGL10.EGL_STENCIL_SIZE, 8,
                    EGL10.EGL_NONE
                ),
                intArrayOf(
                    EGL10.EGL_RENDERABLE_TYPE, EGL_OPENGL_ES3_BIT,
                    EGL10.EGL_SURFACE_TYPE, EGL10.EGL_WINDOW_BIT,
                    EGL10.EGL_RED_SIZE, 8,
                    EGL10.EGL_GREEN_SIZE, 8,
                    EGL10.EGL_BLUE_SIZE, 8,
                    EGL10.EGL_ALPHA_SIZE, 8,
                    EGL10.EGL_DEPTH_SIZE, 16,
                    EGL10.EGL_STENCIL_SIZE, 0,
                    EGL10.EGL_NONE
                ),
                intArrayOf(
                    EGL10.EGL_RENDERABLE_TYPE, EGL_OPENGL_ES3_BIT,
                    EGL10.EGL_SURFACE_TYPE, EGL10.EGL_WINDOW_BIT,
                    EGL10.EGL_RED_SIZE, 8,
                    EGL10.EGL_GREEN_SIZE, 8,
                    EGL10.EGL_BLUE_SIZE, 8,
                    EGL10.EGL_ALPHA_SIZE, 8,
                    EGL10.EGL_DEPTH_SIZE, 0,
                    EGL10.EGL_STENCIL_SIZE, 0,
                    EGL10.EGL_NONE
                ),
                intArrayOf(
                    EGL10.EGL_RENDERABLE_TYPE, EGL_OPENGL_ES2_BIT,
                    EGL10.EGL_SURFACE_TYPE, EGL10.EGL_WINDOW_BIT,
                    EGL10.EGL_RED_SIZE, 5,
                    EGL10.EGL_GREEN_SIZE, 6,
                    EGL10.EGL_BLUE_SIZE, 5,
                    EGL10.EGL_ALPHA_SIZE, 0,
                    EGL10.EGL_DEPTH_SIZE, 0,
                    EGL10.EGL_STENCIL_SIZE, 0,
                    EGL10.EGL_NONE
                ),
                intArrayOf(
                    EGL10.EGL_RENDERABLE_TYPE, EGL_OPENGL_ES2_BIT,
                    EGL10.EGL_SURFACE_TYPE, EGL10.EGL_WINDOW_BIT,
                    EGL10.EGL_NONE
                )
            )

            val numConfig = IntArray(1)
            for ((idx, attribs) in candidates.withIndex()) {
                if (egl.eglChooseConfig(display, attribs, null, 0, numConfig) && numConfig[0] > 0) {
                    val configs = arrayOfNulls<EGLConfig>(1)
                    if (egl.eglChooseConfig(display, attribs, configs, 1, numConfig) && configs[0] != null) {
                        Log.i("Emberdeck-EGL", "Selected EGL config tier #$idx")
                        return configs[0]!!
                    }
                }
            }
            throw IllegalStateException("No compatible OpenGL ES EGL config found")
        }

        companion object {
            private const val EGL_OPENGL_ES2_BIT = 0x0004
            private const val EGL_OPENGL_ES3_BIT = 0x0040
        }
    }
}
