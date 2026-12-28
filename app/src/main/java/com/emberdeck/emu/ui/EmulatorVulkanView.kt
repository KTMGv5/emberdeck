package com.emberdeck.emu.ui

import android.annotation.SuppressLint
import android.content.Context
import android.view.MotionEvent
import android.view.Surface
import android.view.SurfaceHolder
import android.view.SurfaceView
import com.emberdeck.emu.core.NativeEmulator
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit

/** Shows a game with Vulkan, on a thread of its own. */
class EmulatorVulkanView(context: Context) : SurfaceView(context), SurfaceHolder.Callback, GameView {
    override val runner = GameRunner(this, ::queueEvent)

    /** Guards everything below, and is notified when any of it changes. */
    private val lock = Object()
    private val events = ArrayDeque<Runnable>()
    private var surface: Surface? = null
    private var width = 0
    private var height = 0
    /** Counts what the UI thread has done to the surface, and how much of that the thread has seen. */
    private var changes = 0
    private var changesSeen = 0
    private var resumed = false
    private var quit = false

    private val thread = Thread(::draw, "Vulkan")

    init {
        holder.addCallback(this)
    }

    private fun queueEvent(event: Runnable) = synchronized(lock) {
        events += event
        lock.notifyAll()
    }

    private class Tv(val surface: Surface, val width: Int, val height: Int)

    /** Drawing thread. */
    private var tv: Tv? = null

    private fun draw() {
        var drawingOn: Surface? = null
        var lost = false
        while (true) {
            var event: Runnable? = null
            var now: Surface? = null
            var w = 0
            var h = 0
            var change = 0
            synchronized(lock) {
                while (events.isEmpty() && changes == changesSeen && !quit && (lost || !resumed || surface == null || runner.unloaded)) lock.wait()
                event = events.removeFirstOrNull()
                if (event == null && quit && changes == changesSeen) return
                now = surface
                w = width
                h = height
                change = changes
            }
            val queued = event
            if (queued != null) {
                queued.run()
            } else if (change != changesSeen) {
                // Once the game is gone, so is its renderer. The one there is now may belong to the next game.
                if (!runner.unloaded) {
                    if (now !== drawingOn) {
                        val works = NativeEmulator.nativeSetVulkanSurface(now)
                        if (now != null && works) {
                            tv?.let { NativeEmulator.nativeSetVulkanTv(it.surface, it.width, it.height) }
                            runner.rendererReady()
                        }
                        if (now != null && !works) runner.rendererFailed("Vulkan doesn't work on this phone.")
                    }
                    NativeEmulator.nativeResizeGL(w, h)
                }
                drawingOn = now
                synchronized(lock) {
                    changesSeen = change
                    lock.notifyAll()
                }
            } else {
                runner.advance()
                NativeEmulator.nativeRender() // waits for the screen
                if (NativeEmulator.nativeGraphicsLost()) {
                    lost = true
                    runner.graphicsLost()
                }
            }
        }
    }

    private fun change(to: Surface?, w: Int, h: Int, wait: Boolean) = synchronized(lock) {
        surface = to
        width = w
        height = h
        val mine = ++changes
        lock.notifyAll()
        while (wait && changesSeen < mine && thread.isAlive) lock.wait(100)
    }

    override fun surfaceCreated(holder: SurfaceHolder) = Unit
    override fun surfaceChanged(holder: SurfaceHolder, format: Int, width: Int, height: Int) = change(holder.surface, width, height, wait = false)
    /** Nothing may draw on it any more after this returns. */
    override fun surfaceDestroyed(holder: SurfaceHolder) = change(null, 0, 0, wait = true)

    override fun onResume() = setResumed(true)
    override fun onPause() = setResumed(false)

    private fun setResumed(on: Boolean) = synchronized(lock) {
        resumed = on
        lock.notifyAll()
    }

    override fun onAttachedToWindow() {
        super.onAttachedToWindow()
        if (thread.state == Thread.State.NEW) thread.start()
    }

    override fun onDetachedFromWindow() {
        super.onDetachedFromWindow()
        synchronized(lock) {
            quit = true
            lock.notifyAll()
        }
    }

    override fun showOnTv(surface: Surface?, width: Int, height: Int) {
        val latch = CountDownLatch(1)
        queueEvent {
            tv = surface?.takeIf { it.isValid }?.let { Tv(it, width, height) }
            // Without a game this renderer is gone, and what it drew on with it
            if (!runner.unloaded) NativeEmulator.nativeSetVulkanTv(tv?.surface, width, height)
            latch.countDown()
        }
        if (!thread.isAlive) return
        try {
            latch.await(1000L, TimeUnit.MILLISECONDS)
        } catch (_: InterruptedException) {
        }
    }

    @SuppressLint("ClickableViewAccessibility")
    override fun onTouchEvent(event: MotionEvent) = runner.touch(event)
}
