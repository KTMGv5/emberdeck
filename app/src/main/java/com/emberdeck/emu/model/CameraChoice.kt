package com.emberdeck.emu.model

/** Fits a phone's camera to what the DSi expects from its own. */
object CameraChoice {
    /** Degrees clockwise until the picture is upright. [display] is in quarter turns like Display.getRotation. */
    fun turn(sensor: Int, display: Int, front: Boolean): Int =
        Math.floorMod(if (front) sensor + display * 90 else sensor - display * 90, 360)

    /** Big enough to stay sharp when the phone is upright and only a part of the picture is used, but no bigger. */
    fun size(sizes: List<Pair<Int, Int>>): Pair<Int, Int>? {
        val shaped = sizes.filter { (w, h) -> w * 3 == h * 4 }.ifEmpty { sizes }
        return shaped.filter { it.first >= 960 && it.second >= 720 }.minByOrNull { it.first * it.second }
            ?: shaped.maxByOrNull { it.first * it.second }
    }
}
