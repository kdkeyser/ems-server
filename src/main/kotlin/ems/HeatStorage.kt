package io.konektis.ems

import io.konektis.GlobalTimeSource
import io.konektis.devices.Watt
import io.konektis.devices.smartConsumers.ConsumeMode
import kotlin.math.abs
import kotlin.time.Duration
import kotlin.time.Duration.Companion.minutes
import kotlin.time.Duration.Companion.seconds
import kotlin.time.TimeSource

/**
 * What the battery takes when it can have all it wants. Nobody tells: the inverter only reports what it takes
 * now, and that shrinks when the battery is nearly full. So it is learned from the readings: more as soon as
 * the battery takes more, less once it has left power to the grid for [UNUSED_FOR].
 */
class BatteryDemand(time: TimeSource = GlobalTimeSource.source) {
    private var demand = Watt.ZERO
    private val unused = Lasting(time)

    fun learn(gridPower: Watt, batteryPower: Watt): Watt {
        // For a moment, the grid also takes what the battery is only about to take.
        val leavesPower = batteryPower < demand && gridPower < -EXPORTING
        if (batteryPower >= demand || unused.lasts(UNUSED_FOR, leavesPower)) {
            demand = batteryPower.coerceAtLeast(Watt.ZERO)
            unused.reset()
        }
        return demand
    }

    private companion object {
        val UNUSED_FOR: Duration = 60.seconds
        /** Less is noise, or the rounding of the heat pump's limit. */
        val EXPORTING = Watt(100)
    }
}

/**
 * Decides when the heat pump heats the hot water further than needed, on solar power that would
 * otherwise be exported. The home battery goes first: it gives its power back almost without loss,
 * while hotter water costs efficiency and cools down again.
 *
 * Both starting and stopping wait [SUSTAINED], so that clouds don't switch the compressor on and off.
 */
class HeatStorage(time: TimeSource = GlobalTimeSource.source) {
    /** The limit of the running storage, or null when not storing. */
    private var limit: Watt? = null
    /** Since when there is enough sun to start or, while storing, too little to go on. */
    private val changeDue = Lasting(time)
    private val unknown = Lasting(time)

    /**
     * @param leftOver what the heat pump could use without importing: solar minus the house, the car and what
     *   the battery takes ([BatteryDemand]). Null when unknown.
     * @param startFrom how much of it is needed to start. Half of it is enough to go on.
     */
    fun decide(leftOver: Watt?, batteryCharge: Int?, startFrom: Watt): ConsumeMode {
        if (leftOver == null || batteryCharge == null) {
            if (unknown.lasts(UNKNOWN_FOR)) reset()
            return answer()
        }
        unknown.reset()

        val lowest = startFrom / 2
        val running = limit
        if (running == null) {
            if (lasted(batteryCharge >= START_CHARGE && leftOver >= startFrom)) limit = rounded(leftOver, lowest)
        } else if (batteryCharge < STOP_CHARGE || lasted(leftOver < lowest)) {
            reset()
        } else {
            val new = rounded(leftOver, lowest)
            if ((new - running).absolute >= LIMIT_STEP) limit = new
        }
        return answer()
    }

    /** Back to normal, without memory of the sun so far. */
    fun reset() {
        limit = null
        changeDue.reset()
    }

    private fun answer(): ConsumeMode = limit?.let { ConsumeMode.StoreHeat(it) } ?: ConsumeMode.Normal

    /** Whether [condition] has now held for [SUSTAINED] without a break. */
    private fun lasted(condition: Boolean): Boolean {
        if (!changeDue.lasts(SUSTAINED, condition)) return false
        changeDue.reset()
        return true
    }

    private fun rounded(power: Watt, lowest: Watt) = Watt(power.value / 100 * 100).coerceIn(lowest, MAX_LIMIT)

    private companion object {
        val SUSTAINED: Duration = 5.minutes
        val UNKNOWN_FOR: Duration = 30.seconds
        const val START_CHARGE = 90
        const val STOP_CHARGE = 80
        /** Smaller changes aren't worth a command. */
        val LIMIT_STEP = Watt(200)
        val MAX_LIMIT = Watt(20_000)
    }
}
