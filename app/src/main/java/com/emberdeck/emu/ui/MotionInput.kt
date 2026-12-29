package com.emberdeck.emu.ui

import android.app.Activity
import android.hardware.Sensor
import android.hardware.SensorEvent
import android.hardware.SensorEventListener
import android.hardware.SensorManager
import android.os.SystemClock
import com.emberdeck.emu.core.NativeEmulator
import com.emberdeck.emu.model.ConsoleSystem
import com.emberdeck.emu.model.Motion
import com.emberdeck.emu.model.TurnWatch

/** Passes the phone's movements on to the game, as long as it wants to know them. */
class MotionInput(private val activity: Activity, private val system: ConsoleSystem) : SensorEventListener {
    private val manager = activity.getSystemService(SensorManager::class.java)
    private val accelerometer = manager?.getDefaultSensor(Sensor.TYPE_ACCELEROMETER)
    private val gyroscope = manager?.getDefaultSensor(Sensor.TYPE_GYROSCOPE)
    private var on = false

    val available get() = accelerometer != null
    val turns get() = gyroscope != null

    /** The Wii Remote is held on its side. */
    var sideways = false

    private val turnWatch = TurnWatch()
    private var turnUntil = 0L

    /** The player holds the phone the other way now, so the picture should follow. */
    val wantsTurn get() = SystemClock.elapsedRealtime() < turnUntil

    fun allow(yes: Boolean) = NativeEmulator.nativeAllowMotion(yes && available, yes && turns)

    /** Starts or stops with what the game wants. */
    fun follow() {
        val wanted = NativeEmulator.nativeWantsMotion()
        if (wanted == on) return
        if (!wanted) return stop()
        on = true
        for (sensor in listOfNotNull(accelerometer, gyroscope)) manager.registerListener(this, sensor, EVERY_US)
    }

    fun stop() {
        if (on) manager.unregisterListener(this)
        on = false
    }

    @Suppress("DEPRECATION") // its replacement needs Android 11
    override fun onSensorChanged(event: SensorEvent) {
        val v = Motion.onScreen(event.values.copyOf(3), activity.windowManager.defaultDisplay.rotation)
        if (event.sensor.type == Sensor.TYPE_ACCELEROMETER) {
            for (i in v.indices) v[i] /= SensorManager.GRAVITY_EARTH
            // Long enough for Android to notice and turn it
            val now = SystemClock.elapsedRealtime()
            if (turnWatch.wantsTurn(v, now)) turnUntil = now + 1000
            val a = Motion.acceleration(system, sideways, v)
            NativeEmulator.nativeSetMotion(0, a[0], a[1], a[2])
        } else {
            val g = Motion.turning(system, sideways, v)
            NativeEmulator.nativeSetMotion(1, g[0], g[1], g[2])
        }
    }

    override fun onAccuracyChanged(sensor: Sensor, accuracy: Int) = Unit

    private companion object {
        const val EVERY_US = 5000 // faster needs a permission
    }
}
