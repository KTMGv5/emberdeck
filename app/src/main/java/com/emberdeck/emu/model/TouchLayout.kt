package com.emberdeck.emu.model

/**
 * Where the player moved the touch controls, and how big they made them. Moves are parts of the
 * view's width and height, measured from where the control usually is.
 */
data class TouchLayout(private val changes: Map<String, Change> = emptyMap()) {
    data class Change(val dx: Float = 0f, val dy: Float = 0f, val scale: Float = 1f)

    val isDefault get() = changes.isEmpty()

    operator fun get(control: String): Change = changes[control] ?: NONE

    fun with(control: String, change: Change): TouchLayout {
        val fitting = change.copy(scale = change.scale.coerceIn(SMALLEST, LARGEST))
        return TouchLayout(if (fitting == NONE) changes - control else changes + (control to fitting))
    }

    fun save(): String = changes.entries.joinToString(";") { (control, c) -> "$control:${c.dx},${c.dy},${c.scale}" }

    companion object {
        const val SMALLEST = 0.5f
        const val LARGEST = 2f
        private val NONE = Change()

        /** Skips whatever it can't read. */
        fun load(saved: String?): TouchLayout {
            var layout = TouchLayout()
            for (part in saved.orEmpty().split(';')) {
                val numbers = part.substringAfter(':', "").split(',').map { it.toFloatOrNull() }
                if (numbers.size != 3 || numbers.any { it == null || !it.isFinite() }) continue
                layout = layout.with(part.substringBefore(':'), Change(numbers[0]!!, numbers[1]!!, numbers[2]!!))
            }
            return layout
        }
    }
}
