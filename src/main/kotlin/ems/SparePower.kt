package io.konektis.ems

import io.konektis.devices.Watt
import kotlinx.serialization.EncodeDefault
import kotlinx.serialization.ExperimentalSerializationApi
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlin.math.roundToInt
import kotlin.time.Duration
import kotlin.time.Duration.Companion.minutes
import kotlin.time.Duration.Companion.seconds
import kotlin.time.TimeMark
import kotlin.time.TimeSource

/** Solar power compared with what the house uses; the limit (`spareFromWatts`) goes both ways. The apps give each its own color. */
@Serializable
enum class SpareLevel {
    @SerialName("excess") EXCESS,
    @SerialName("balanced") BALANCED,
    @SerialName("short") SHORT,
}

/** Whether there is solar power to spare for starting a machine. The JSON is read by both apps. */
@OptIn(ExperimentalSerializationApi::class)
@Serializable
sealed interface Spare {
    /**
     * @property watts negative when the house uses more than the sun gives.
     * @property enough only for version 1.4.0 of the phone app, which can't read a status without it.
     */
    @Serializable
    @SerialName("known")
    data class Known(
        val watts: Watt, val level: SpareLevel, @EncodeDefault val enough: Boolean = level == SpareLevel.EXCESS,
    ) : Spare

    @Serializable
    @SerialName("unknown")
    data object Unknown : Spare
}

/** Averages the solar power that is to spare, so that a cloud or a kettle doesn't change the answer. See docs/power-to-spare.md. */
class SparePower(private val time: TimeSource) {
    private class Reading(val at: TimeMark, val power: Watt)

    private val readings = ArrayDeque<Reading>()
    private var since: TimeMark? = null
    private val gap = Lasting(time)

    /** @param now what is to spare at this moment, or null when a reading is missing. */
    fun learn(now: Watt?, limit: Watt): Spare {
        if (now == null) {
            if (gap.lasts(UNKNOWN_FOR)) reset()
        } else {
            gap.reset()
            if (since == null) since = time.markNow()
            readings.addLast(Reading(time.markNow(), now))
            while (readings.first().at.elapsedNow() >= AVERAGE_OVER) readings.removeFirst()
        }
        val start = since
        if (start == null || start.elapsedNow() < KNOWN_AFTER) return Spare.Unknown
        val average = Watt(readings.map { it.power.value }.average().roundToInt())
        return Spare.Known(average, when {
            average >= limit -> SpareLevel.EXCESS
            average <= -limit -> SpareLevel.SHORT
            else -> SpareLevel.BALANCED
        })
    }

    /** Forgets everything, for when the house changes. */
    fun reset() {
        readings.clear()
        since = null
        gap.reset()
    }

    private companion object {
        val AVERAGE_OVER: Duration = 5.minutes
        /** An average of less says little. */
        val KNOWN_AFTER: Duration = 1.minutes
        val UNKNOWN_FOR: Duration = 30.seconds
    }
}
