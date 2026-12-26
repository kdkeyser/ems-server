package io.konektis.ems

import io.konektis.GlobalTimeSource
import io.konektis.devices.Watt
import io.konektis.devices.smartConsumers.ConsumeMode
import kotlin.math.abs
import kotlin.time.Duration
import kotlin.time.Duration.Companion.minutes
import kotlin.time.Duration.Companion.seconds
import kotlin.time.TimeMark
import kotlin.time.TimeSource

/**
 * Decides when the heat pump heats the hot water further than needed, on solar power that would
 * otherwise be exported. The home battery goes first: it gives its power back almost without loss,
 * while hotter water costs efficiency and cools down again.
 *
 * Both starting and stopping wait [SUSTAINED], so that clouds don't switch the compressor on and off.
 */
class HeatStorage(private val time: TimeSource = GlobalTimeSource.source) {
    /** The limit of the running storage, or null when not storing. */
    private var limit: Int? = null
    /** Since when there is enough sun to start or, while storing, too little to go on. */
    private var changeDue: TimeMark? = null
    private var unknownSince: TimeMark? = null

    /**
     * @param leftOver what the heat pump could use without importing: solar minus the house and the car. What
     *   the battery takes counts as available. Null when unknown.
     * @param startFrom how much of it is needed to start. Half of it is enough to go on.
     */
    fun decide(leftOver: Watt?, batteryCharge: Int?, startFrom: Watt): ConsumeMode {
        if (leftOver == null || batteryCharge == null) {
            val since = unknownSince ?: time.markNow().also { unknownSince = it }
            if (since.elapsedNow() >= UNKNOWN_FOR) reset()
            return answer()
        }
        unknownSince = null

        val lowest = startFrom.value / 2
        val running = limit
        if (running == null) {
            if (lasted(batteryCharge >= START_CHARGE && leftOver.value >= startFrom.value)) limit = rounded(leftOver, lowest)
        } else if (batteryCharge < STOP_CHARGE || lasted(leftOver.value < lowest)) {
            reset()
        } else {
            val new = rounded(leftOver, lowest)
            if (abs(new - running) >= LIMIT_STEP) limit = new
        }
        return answer()
    }

    /** Back to normal, without memory of the sun so far. */
    fun reset() {
        limit = null
        changeDue = null
    }

    private fun answer(): ConsumeMode = limit?.let { ConsumeMode.StoreHeat(Watt(it)) } ?: ConsumeMode.Normal

    /** Whether [condition] has now held for [SUSTAINED] without a break. */
    private fun lasted(condition: Boolean): Boolean {
        if (!condition) {
            changeDue = null
            return false
        }
        val since = changeDue ?: time.markNow().also { changeDue = it }
        if (since.elapsedNow() < SUSTAINED) return false
        changeDue = null
        return true
    }

    private fun rounded(power: Watt, lowest: Int) = (power.value / 100 * 100).coerceIn(lowest, MAX_LIMIT)

    private companion object {
        val SUSTAINED: Duration = 5.minutes
        val UNKNOWN_FOR: Duration = 30.seconds
        const val START_CHARGE = 90
        const val STOP_CHARGE = 80
        /** Smaller changes aren't worth a command. */
        const val LIMIT_STEP = 200
        const val MAX_LIMIT = 20_000
    }
}
