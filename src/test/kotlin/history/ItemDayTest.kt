package io.konektis.history

import java.time.LocalDate
import kotlin.test.*

class ItemDayTest {
    private val day = HistoryPeriod.DAY.spanAround(LocalDate.parse("2026-12-26"))
    private fun row(step: Int, watts: Double?, plus: Double?, minus: Double?, missing: Int = 0) =
        """{"time":${day.fromEpoch + step * 300},"watts":$watts,"positive":$plus,"negative":$minus,"missing":"$missing"}"""

    private fun parse(item: DayItem, vararg rows: String) = parseItemDay(rows.joinToString("\n"), item, day)

    @Test fun `has every step of the day, and the totals of both directions`() {
        val grid = parse(DayItem.GRID, row(1, -1200.4, 0.0, 100.4), row(3, 600.0, 50.3, 0.4))
        assertEquals(288, grid.watts.size)
        assertEquals(listOf(null, -1200, null, 600, null), grid.watts.take(5))
        assertEquals(day.fromEpoch, grid.from)
        assertEquals(listOf(300, 50, 101, 0), listOf(grid.stepSeconds, grid.positiveWh, grid.negativeWh, grid.missingMinutes))
    }

    @Test fun `without a reading there is no total, also not 0`() {
        for (nothing in listOf(parse(DayItem.CHARGER), parse(DayItem.CHARGER, row(0, null, null, null, missing = 5)))) {
            assertEquals(listOf(null, null), listOf(nothing.positiveWh, nothing.negativeWh))
            assertTrue(nothing.watts.all { it == null })
        }
    }

    @Test fun `a house uses, whatever small differences between the meters say`() {
        val house = parse(DayItem.HOUSE, row(0, -20.0, 1.0, 3.0), row(1, 500.0, 42.0, 0.0, missing = 2))
        assertEquals(listOf(0, 500), house.watts.take(2))
        assertEquals(listOf(40, 0, 2), listOf(house.positiveWh, house.negativeWh, house.missingMinutes), "as on the History page: the sum of all minutes")
    }

    @Test fun `only of the house it matters how long it wasn't known`() {
        assertEquals(0, parse(DayItem.SOLAR, row(0, 100.0, 5.0, 0.0, missing = 2)).missingMinutes)
    }

    @Test fun `what can't be read is a failing database`() {
        assertFailsWith<HistoryQueryException> { parse(DayItem.SOLAR, """{"watts":1}""") }
    }
}
