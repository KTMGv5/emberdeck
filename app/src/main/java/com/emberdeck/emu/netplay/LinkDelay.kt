package com.emberdeck.emu.netplay

/** How long packets take to another phone and back, over the last half minute. */
class LinkDelay {
    private val last = ArrayDeque<Float>()

    @Synchronized
    fun add(millis: Float) {
        if (millis < 0) return
        last.addLast(millis)
        if (last.size > 30) last.removeFirst()
    }

    /** The middle one, which single slow packets don't change. */
    @Synchronized
    fun usual(): Float? = if (last.isEmpty()) null else last.sorted()[last.size / 2]

    @Synchronized
    fun worst(): Float = last.maxOrNull() ?: 0f
}
