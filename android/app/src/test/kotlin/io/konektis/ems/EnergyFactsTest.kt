package io.konektis.ems

import io.konektis.ems.data.model.HistoryPeriod
import io.konektis.ems.data.model.ItemEnergy
import io.konektis.ems.ui.components.formatEnergy
import io.konektis.ems.ui.components.formatEnergyAxis
import io.konektis.ems.ui.history.averageOver
import io.konektis.ems.ui.history.move
import io.konektis.ems.ui.history.startOf
import io.konektis.ems.ui.history.total
import java.time.LocalDate
import java.util.Locale
import kotlin.test.Test
import kotlin.test.assertEquals

class EnergyFactsTest {
    private fun date(text: String) = LocalDate.parse(text)
    private val days = listOf(ItemEnergy("2026-12-21", 1_000), ItemEnergy("2026-12-22", 3_000), ItemEnergy("2026-12-23", null), ItemEnergy("2026-12-24", 100))

    @Test fun `adds up what is known`() {
        assertEquals(4_100, days.total { it.positiveWh })
        assertEquals(null, days.total { it.negativeWh })
    }

    @Test fun `the average leaves out today, which isn't over, and days without readings`() {
        assertEquals(2_000, days.averageOver(HistoryPeriod.WEEK, today = date("2026-12-24")))
        assertEquals(1_366, days.averageOver(HistoryPeriod.WEEK, today = date("2026-12-28")))
        assertEquals(null, days.take(2).averageOver(HistoryPeriod.WEEK, today = date("2026-12-22")), "one day is no average")
    }

    @Test fun `of a year it leaves out this month`() {
        val months = listOf(ItemEnergy("2026-10-01", 1_000), ItemEnergy("2026-11-01", 3_000), ItemEnergy("2026-12-01", 100))
        assertEquals(2_000, months.averageOver(HistoryPeriod.YEAR, today = date("2026-12-24")))
    }

    @Test fun `a week starts on Monday, and every period moves by itself`() {
        assertEquals(listOf("2026-12-27", "2026-12-21", "2026-12-01", "2026-01-01"), HistoryPeriod.entries.map { "${it.startOf(date("2026-12-27"))}" })
        assertEquals(listOf("2027-03-30", "2027-03-22", "2027-02-01", "2026-01-01"), HistoryPeriod.entries.map { "${it.move(date("2027-03-31"), -1)}" })
    }

    @Test fun `a lot of energy has no decimal`() {
        assertEquals("1830 kWh", formatEnergy(1_830_400))
    }

    @Test fun `amounts next to the chart are short`() {
        val before = Locale.getDefault()
        Locale.setDefault(Locale.ENGLISH)
        try {
            assertEquals(listOf("0", "500 Wh", "1.5 kWh"), listOf(0, 500, 1_500).map { formatEnergyAxis(it, step = 500) })
            assertEquals(listOf("200 kWh", "100 kWh"), listOf(200_000, -100_000).map { formatEnergyAxis(it, step = 100_000) })
        } finally {
            Locale.setDefault(before)
        }
    }
}
