package com.emberdeck.emu.ui

import android.annotation.SuppressLint
import android.app.Activity
import android.graphics.ImageFormat
import android.hardware.camera2.CameraCaptureSession
import android.hardware.camera2.CameraCharacteristics
import android.hardware.camera2.CameraDevice
import android.hardware.camera2.CameraManager
import android.hardware.camera2.CameraMetadata
import android.hardware.camera2.CaptureRequest
import android.media.ImageReader
import android.os.Handler
import android.os.HandlerThread
import android.util.Log
import com.emberdeck.emu.core.NativeEmulator
import com.emberdeck.emu.model.CameraChoice

/** Shows a DSi game what the phone's cameras see, for as long as it takes pictures. */
class CameraInput(
    private val activity: Activity,
    private val allowed: () -> Boolean,
    private val ask: () -> Unit,
    private val failed: () -> Unit
) {
    private val manager = activity.getSystemService(CameraManager::class.java)
    private var on = NONE
    private var asked = false

    // Everything below happens there, one thing after the other
    private val thread by lazy { HandlerThread("camera").apply { start() } }
    private val handler by lazy { Handler(thread.looper) }
    private var used = false
    private var running: Running? = null

    /** Starts or stops with what the game does. */
    fun follow() {
        val wanted = NativeEmulator.nativeWantsCamera()
        if (wanted == on) return
        if (wanted == NONE) return stop()
        if (!allowed()) {
            if (!asked) ask()
            asked = true
            return
        }
        on = wanted
        used = true
        handler.post {
            running?.close()
            running = Running(wanted).also { it.open() }
        }
    }

    fun stop() {
        if (on == NONE) return
        on = NONE
        handler.post {
            running?.close()
            running = null
        }
    }

    fun release() {
        stop()
        if (used) thread.quitSafely()
    }

    private inner class Running(private val num: Int) : CameraDevice.StateCallback() {
        private var reader: ImageReader? = null
        private var device: CameraDevice? = null
        private var closed = false

        @SuppressLint("MissingPermission") // see allowed
        fun open() = attempt {
            val facing = if (num == 0) CameraMetadata.LENS_FACING_BACK else CameraMetadata.LENS_FACING_FRONT
            val all = manager.cameraIdList.map { it to manager.getCameraCharacteristics(it) }
            // Some tablets have only one
            val (id, about) = all.firstOrNull { it.second[CameraCharacteristics.LENS_FACING] == facing } ?: all.first()
            val front = about[CameraCharacteristics.LENS_FACING] == CameraMetadata.LENS_FACING_FRONT
            val sensor = about[CameraCharacteristics.SENSOR_ORIENTATION] ?: 0
            val sizes = about[CameraCharacteristics.SCALER_STREAM_CONFIGURATION_MAP]?.getOutputSizes(ImageFormat.YUV_420_888).orEmpty()
            val (width, height) = CameraChoice.size(sizes.map { it.width to it.height }) ?: error("no sizes")
            reader = ImageReader.newInstance(width, height, ImageFormat.YUV_420_888, 2).apply {
                setOnImageAvailableListener({ show(it, sensor, front) }, handler)
            }
            manager.openCamera(id, this, handler)
        }

        @Suppress("DEPRECATION") // its replacement needs Android 11
        private fun show(reader: ImageReader, sensor: Int, front: Boolean) {
            if (closed) return
            val image = reader.acquireLatestImage() ?: return
            image.use {
                val (y, u, v) = it.planes
                val turn = CameraChoice.turn(sensor, activity.windowManager.defaultDisplay.rotation, front)
                NativeEmulator.nativeShowCamera(num, y.buffer, u.buffer, v.buffer, it.width, it.height, y.rowStride, u.rowStride, u.pixelStride, turn)
            }
        }

        @Suppress("DEPRECATION") // its replacement needs Android 9
        override fun onOpened(camera: CameraDevice) {
            if (closed) return camera.close()
            device = camera
            attempt {
                val target = reader!!.surface
                camera.createCaptureSession(listOf(target), object : CameraCaptureSession.StateCallback() {
                    override fun onConfigured(session: CameraCaptureSession) {
                        if (closed) return
                        attempt {
                            val request = camera.createCaptureRequest(CameraDevice.TEMPLATE_PREVIEW)
                            request.addTarget(target)
                            request.set(CaptureRequest.CONTROL_AF_MODE, CameraMetadata.CONTROL_AF_MODE_CONTINUOUS_PICTURE)
                            session.setRepeatingRequest(request.build(), null, handler)
                        }
                    }

                    override fun onConfigureFailed(session: CameraCaptureSession) = fail("it can't be set up")
                }, handler)
            }
        }

        override fun onDisconnected(camera: CameraDevice) {
            device = camera
            fail("another app took it")
        }

        override fun onError(camera: CameraDevice, error: Int) {
            device = camera
            fail("error $error")
        }

        /** The camera can go away at any moment, and each call then throws something else. */
        private fun attempt(what: () -> Unit) = try {
            what()
        } catch (e: Exception) {
            fail(e.toString())
        }

        private fun fail(why: String) {
            if (closed) return
            Log.w("Emberdeck", "The camera can't be used: $why")
            close()
            activity.runOnUiThread(failed)
        }

        fun close() {
            closed = true
            device?.close()
            device = null
            reader?.close()
            reader = null
        }
    }

    private companion object {
        const val NONE = -1
    }
}
