package io.konektis.ems

import io.konektis.devices.Watt
import io.konektis.devices.grid.GridState
import io.konektis.devices.grid.MonthPeak
import java.time.Instant
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.time.Duration
import kotlin.time.Duration.Companion.minutes
import kotlin.time.Duration.Companion.seconds
import kotlin.time.TestTimeSource
import kotlin.time.toJavaDuration

class PeakWatchTest {
    private val time = TestTimeSource()
    private val begin = time.markNow()
    private var startsAt = Instant.parse("2026-12-08T19:00:00Z")
    private val watch = PeakWatch(time) { startsAt + begin.elapsedNow().toJavaDuration() }
    private val peakAt = Instant.parse("2026-12-03T17:30:00Z")
    private var month: MonthPeak? = MonthPeak(Watt(3_000), peakAt)
    private var limit = Watt(2_500)
    private var importedWh: Double? = 1_000.0
    private var last: GridPeak? = null

    /** One reading every 5 seconds. The answer is that of the last one. */
    private fun pass(duration: Duration, watts: Int): GridPeak? {
        repeat((duration / 5.seconds).toInt()) {
            last = watch.learn(GridState(Watt(watts), null, importedWh, month), limit)
            time += 5.seconds
            importedWh = importedWh?.plus(maxOf(watts, 0) * 5 / 3600.0)
        }
        return last
    }
    private val expected get() = last?.expectedW?.value

    @Test fun `tells the peak of this month, and nothing more while all is quiet`() {
        assertEquals(GridPeak(Watt(3_000), peakAt.toEpochMilli()), pass(10.minutes, 800))
    }

    @Test fun `warns with what the quarter-hour comes to if import stays like this`() {
        pass(5.minutes, 1_000)
        pass(2.minutes, 7_000)
        assertEquals(5_000, expected) // 5 minutes of 1 kW and 10 of 7 kW
    }

    @Test fun `only after a minute, so not for a kettle`() {
        pass(1.minutes, 6_000)
        assertNull(expected)
        pass(5.seconds, 6_000)
        assertEquals(6_000, expected)
    }

    @Test fun `ends once the quarter-hour will stay below the peak`() {
        pass(2.minutes, 6_000)
        pass(5.seconds, 0)
        assertNull(expected)
    }

    @Test fun `goes on when what was used already makes a new peak`() {
        pass(10.minutes, 6_000)
        pass(1.minutes, 0)
        assertEquals(4_000, expected)
    }

    @Test fun `as much as the peak is no new one`() {
        pass(3.minutes, 3_000)
        assertNull(expected)
        pass(3.minutes, 3_100)
        assertEquals(true, expected!! > 3_000)
    }

    @Test fun `a new month starts at zero, but below the limit there is no warning`() {
        month = MonthPeak(Watt.ZERO, null)
        pass(5.minutes, 2_400)
        assertEquals(GridPeak(Watt.ZERO, null), last)
        limit = Watt(2_000)
        pass(2.minutes, 2_400)
        assertEquals(2_400, expected)
    }

    @Test fun `export does not make up for import`() {
        pass(5.minutes, 9_000)
        pass(2.minutes, -5_000)
        assertNull(expected) // 5 minutes of 9 kW is 3 kW over the quarter-hour, not less
        month = MonthPeak(Watt(2_900), peakAt)
        pass(2.minutes, -5_000)
        assertEquals(3_000, expected)
    }

    @Test fun `each quarter-hour is counted on its own`() {
        pass(15.minutes, 6_000)
        pass(5.seconds, 1_000)
        assertNull(expected)
    }

    @Test fun `a quarter-hour that began before the start is unknown, the next one is known`() {
        startsAt = Instant.parse("2026-12-08T19:05:00Z")
        pass(10.minutes, 9_000)
        assertNull(expected)
        assertEquals(Watt(3_000), last?.monthW)
        pass(2.minutes, 9_000)
        assertEquals(9_000, expected)
    }

    @Test fun `a gap in the readings doesn't lose what was imported`() {
        pass(5.minutes, 6_000)
        assertNull(watch.learn(null, limit))
        time += 5.minutes
        importedWh = importedWh!! + 500 // 6 kW
        pass(2.minutes, 6_000)
        assertEquals(6_000, expected)
    }

    @Test fun `a meter without a peak has nothing to say, one without a total never warns`() {
        month = null
        assertNull(pass(5.minutes, 9_000))
        month = MonthPeak(Watt(3_000), peakAt)
        importedWh = null
        assertEquals(GridPeak(Watt(3_000), peakAt.toEpochMilli()), pass(20.minutes, 9_000))
    }

    @Test fun `another meter starts anew`() {
        pass(5.minutes, 1_000)
        watch.reset()
        importedWh = 9_000_000.0
        pass(5.minutes, 1_000)
        assertNull(expected)
    }
}
