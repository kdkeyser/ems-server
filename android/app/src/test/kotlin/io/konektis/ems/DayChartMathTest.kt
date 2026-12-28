package io.konektis.ems

import io.konektis.ems.data.model.DayPower
import io.konektis.ems.ui.history.Scale
import io.konektis.ems.ui.history.scaleOf
import io.konektis.ems.ui.history.timeTicks
import java.time.LocalDate
import java.time.ZoneId
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class DayChartMathTest {
    @Test fun `the scale goes no further than the values, with lines at a few round numbers`() {
        assertEquals(Scale(0, 2300, 500), scaleOf(listOf(null, 0, 2300)))
        assertEquals(listOf(0, 500, 1000, 1500, 2000), scaleOf(listOf(2300)).lines)
        assertEquals(Scale(-5400, 14000, 5000), scaleOf(listOf(-5400, 14000)))
        assertEquals(listOf(-5000, 0, 5000, 10000), scaleOf(listOf(-5400, 14000)).lines)
        assertEquals(Scale(-700, 0, 200), scaleOf(listOf(-700, -100)), "zero included")
    }

    @Test fun `there are always lines to compare with`() {
        for (lowest in listOf(0, -30, -99, -480, -5_400, -2_000_000)) for (highest in listOf(0, 7, 110, 990, 4_999, 5_001, 3_000_000)) {
            val lines = scaleOf(listOf(lowest, highest)).lines
            assertTrue(0 in lines && lines.size in 2..5, "$lowest to $highest: $lines")
        }
    }

    @Test fun `a day of nothing still has a scale, on which noise stays small`() {
        for (nothing in listOf(listOf(0, 0), listOf(null), listOf(3))) assertEquals(listOf(0, 50, 100), scaleOf(nothing).lines)
    }

    /** Hours by the clock at home, with how many steps after midnight they are. */
    private fun ticks(date: String, hours: Int): List<Pair<Int, Int>> {
        val from = LocalDate.parse(date).atStartOfDay(ZoneId.of("Europe/Brussels")).toEpochSecond()
        return timeTicks(DayPower(from, 300, List(hours * 12) { 0 }, 0, 0)).map { (step, time) -> time.hour to step }
    }

    @Test fun `the hours are those of the clock, also when it changes`() {
        assertEquals(listOf(0 to 0, 6 to 72, 12 to 144, 18 to 216), ticks("2026-12-26", 24))
        assertEquals(listOf(0 to 0, 6 to 60, 12 to 132, 18 to 204), ticks("2026-03-29", 23))
        assertEquals(listOf(0 to 0, 6 to 84, 12 to 156, 18 to 228), ticks("2026-10-25", 25))
    }
}
