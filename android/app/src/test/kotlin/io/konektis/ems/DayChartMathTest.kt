package io.konektis.ems

import io.konektis.ems.data.model.DayPower
import io.konektis.ems.ui.history.valueTicks
import io.konektis.ems.ui.history.timeTicks
import java.time.LocalDate
import java.time.ZoneId
import kotlin.test.Test
import kotlin.test.assertEquals

class DayChartMathTest {
    @Test fun `the scale has a few round numbers around everything, zero included`() {
        assertEquals(listOf(0, 1000, 2000, 3000), valueTicks(listOf(null, 0, 2300)))
        assertEquals(listOf(0, 50, 100, 150), valueTicks(listOf(110)))
        assertEquals(listOf(-4000, -2000, 0, 2000), valueTicks(listOf(-3100, 1200)))
        assertEquals(listOf(-1000, -500, 0), valueTicks(listOf(-700, -100)))
        assertEquals(listOf(0, 5000, 10000), valueTicks(listOf(9700)))
    }

    @Test fun `a day of nothing still has a scale`() {
        assertEquals(listOf(0, 50, 100), valueTicks(listOf(0, 0)))
        assertEquals(listOf(0, 50, 100), valueTicks(listOf(null)))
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
