package io.konektis.history

import java.time.LocalDate
import kotlin.test.*

class EnergyHistoryTest {
    private fun span(period: HistoryPeriod, date: String) =
        period.spanAround(LocalDate.parse(date)).let { "${it.from}..${it.until}" }

    @Test fun `a period starts on its first day and ends before the next one`() {
        assertEquals("2026-12-26..2026-12-27", span(HistoryPeriod.DAY, "2026-12-26"))
        assertEquals("2026-12-21..2026-12-28", span(HistoryPeriod.WEEK, "2026-12-26"))
        assertEquals("2026-12-21..2026-12-28", span(HistoryPeriod.WEEK, "2026-12-21"))
        assertEquals("2026-12-28..2027-01-04", span(HistoryPeriod.WEEK, "2027-01-01"))
        assertEquals("2028-02-01..2028-03-01", span(HistoryPeriod.MONTH, "2028-02-29"))
        assertEquals("2026-01-01..2027-01-01", span(HistoryPeriod.YEAR, "2026-12-31"))
    }

    @Test fun `days start at midnight at home, also when the clock changes`() {
        assertEquals(24 * 3600, HistoryPeriod.DAY.spanAround(LocalDate.parse("2026-12-26")).run { untilEpoch - fromEpoch })
        assertEquals(23 * 3600, HistoryPeriod.DAY.spanAround(LocalDate.parse("2026-03-29")).run { untilEpoch - fromEpoch })
        assertEquals(25 * 3600, HistoryPeriod.DAY.spanAround(LocalDate.parse("2026-10-25")).run { untilEpoch - fromEpoch })
        assertEquals(1_798_239_600, HistoryPeriod.DAY.spanAround(LocalDate.parse("2026-12-26")).fromEpoch) // 23:00 UTC the day before
    }

    @Test fun `every bar of the period is there, with nothing for days without readings`() {
        val body = """{"date":"2026-12-22","solar":1234.4,"grid_import":500,"grid_export":0,"charger":null,"heatpump":10,"battery_charged":3,"battery_discharged":4,"house":1735,"house_missing":"180"}"""
        val bars = parseEnergy(body, HistoryPeriod.WEEK, HistoryPeriod.WEEK.spanAround(LocalDate.parse("2026-12-26")))
        assertEquals((21..27).map { "2026-12-$it" }, bars.map { it.date })
        assertEquals(EnergyBar("2026-12-22", 1234, 500, 0, null, 10, 3, 4, 1735, houseMissingMinutes = 180), bars[1])
        assertEquals(EnergyBar("2026-12-23"), bars[2])
    }

    @Test fun `a year has a bar per month`() {
        val bars = parseEnergy("", HistoryPeriod.YEAR, HistoryPeriod.YEAR.spanAround(LocalDate.parse("2026-06-01")))
        assertEquals(12, bars.size)
        assertEquals("2026-01-01" to "2026-12-01", bars.first().date to bars.last().date)
    }

    @Test fun `times without readings are in the day, as unknown`() {
        val day = HistoryPeriod.DAY.spanAround(LocalDate.parse("2026-12-26"))
        val points = fillGaps(listOf(PowerPoint(day.fromEpoch + 600, 100, 0, null, null, null, 50)), day)
        assertEquals(288, points.size)
        assertEquals(day.fromEpoch, points.first().ts)
        assertEquals(listOf(null, null, 100, null), points.take(4).map { it.gridPower })
    }
}
