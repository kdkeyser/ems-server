package io.konektis.ems

import io.konektis.devices.Watt
import io.konektis.devices.grid.GridState
import kotlinx.serialization.Serializable
import java.time.Instant
import kotlin.math.roundToInt
import kotlin.time.Duration.Companion.minutes
import kotlin.time.TimeSource

/** The quarter-hour of this month with the most import, which part of the grid bill follows. The JSON is read by both apps. */
@Serializable
data class GridPeak(
    /** On average over that quarter-hour. Zero in the first one of a month. */
    val monthW: Watt,
    /** In milliseconds. Null when the meter doesn't tell. */
    val monthAt: Long? = null,
    /** What this quarter-hour is heading for, only while that would be a new peak worth a warning. */
    val expectedW: Watt? = null,
)

/** Follows the import of each quarter-hour, to warn of a new peak while something can still be done about it. See docs/monthly-peak.md. */
class PeakWatch(time: TimeSource, private val clock: () -> Instant) {
    /** Counted from 1970, so they begin when those of the meter do. */
    private var quarter: Long? = null
    /** The meter's import total when the quarter-hour began. Null when that was missed. */
    private var totalAtStart: Double? = null
    private val tooMuch = Lasting(time)

    /** @param limit a peak below this is not worth a warning. */
    fun learn(grid: GridState?, limit: Watt): GridPeak? {
        val month = grid?.monthPeak
        if (month == null) {
            tooMuch.reset()
            return null
        }
        val expected = expected(grid)
        val warn = tooMuch.lasts(WARN_AFTER, expected != null && expected > maxOf(month.power, limit))
        return GridPeak(month.power, month.at?.toEpochMilli(), expected.takeIf { warn })
    }

    /** What was imported in this quarter-hour, and the import of now for the rest of it. */
    private fun expected(grid: GridState): Watt? {
        val now = clock().epochSecond
        val passed = now % QUARTER_S
        val total = grid.importedWh
        if (now / QUARTER_S != quarter) {
            quarter = now / QUARTER_S
            totalAtStart = total.takeIf { passed <= STARTED_WITHIN_S }
        }
        val imported = (total ?: return null) - (totalAtStart ?: return null)
        val rest = maxOf(grid.power, Watt.ZERO).value * (QUARTER_S - passed) / 3600.0
        return Watt(((imported + rest) * 3600 / QUARTER_S).roundToInt())
    }

    /** For when there is another meter. */
    fun reset() {
        quarter = null
        totalAtStart = null
        tooMuch.reset()
    }

    private companion object {
        const val QUARTER_S = 900L
        /** A first reading later than this has missed too much of the quarter-hour. */
        const val STARTED_WITHIN_S = 30L
        /** A kettle is done by then. */
        val WARN_AFTER = 1.minutes
    }
}
