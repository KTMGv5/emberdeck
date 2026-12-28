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

/** Shows a game with OpenGL ES. */
class EmulatorGLSurfaceView @JvmOverloads constructor(
    context: Context,
    attrs: AttributeSet? = null
) : GLSurfaceView(context, attrs), GameView {

    override val runner = GameRunner(this, ::queueEvent)

    init {
        setEGLContextClientVersion(3)
        setEGLConfigChooser(ResilientEglConfigChooser())
        preserveEGLContextOnPause = true
        setRenderer(EmuRenderer())
        renderMode = RENDERMODE_CONTINUOUSLY
    }

    @SuppressLint("ClickableViewAccessibility")
    override fun onTouchEvent(event: MotionEvent) = runner.touch(event)

    /* ---- The same picture on a TV ---- */

    private class Tv(val display: android.opengl.EGLDisplay, val surface: EGLSurface, val width: Int, val height: Int)

    /** GL thread. */
    private var tv: Tv? = null

    override fun showOnTv(surface: Surface?, width: Int, height: Int) {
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
            runner.rendererReady()
        }

        override fun onSurfaceChanged(gl: GL10?, width: Int, height: Int) {
            NativeEmulator.nativeResizeGL(width, height)
        }

        override fun onDrawFrame(gl: GL10?) {
            runner.advance()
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
