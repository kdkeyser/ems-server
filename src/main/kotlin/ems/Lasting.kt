package io.konektis.ems

import kotlin.time.Duration
import kotlin.time.TimeMark
import kotlin.time.TimeSource

/** Measures how long something goes on without a break. In time, not in control cycles: those take longer when a device doesn't answer. */
class Lasting(private val time: TimeSource) {
    private var since: TimeMark? = null

    /** Whether [condition] has now held for [duration]. A moment at which it doesn't starts the wait again. */
    fun lasts(duration: Duration, condition: Boolean = true): Boolean {
        if (!condition) {
            reset()
            return false
        }
        val start = since ?: time.markNow().also { since = it }
        return start.elapsedNow() >= duration
    }

    fun reset() {
        since = null
    }
}
