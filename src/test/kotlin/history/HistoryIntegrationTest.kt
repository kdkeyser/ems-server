package io.konektis.history

import io.konektis.devices.Watt
import io.konektis.ems.EMSState
import io.konektis.ems.emsStateOf
import java.time.Instant
import java.time.LocalDate
import kotlin.test.*

/** Writes with HistoryWriter into a real ClickHouse and reads back with HistoryRepository; see [withClickHouse]. */
class HistoryIntegrationTest {
    private fun grid(watts: Int) = emsStateOf(
        gridPower = watts, gridVoltage = 230, chargerPower = null, heatpumpPower = null, solarPower = null, batteryPower = null, batteryCharge = null,
    )

    @Test fun `what is written comes back as the energy and the power of a day`() = withClickHouse { cfg ->
        val writer = HistoryWriter(cfg, clickHouseClient())
        val repo = HistoryRepository(cfg, clickHouseClient())

        // Two readings in one minute become their average, also of the battery level (70.5).
        val noon = Instant.parse("2026-02-01T11:00:00Z")
        for ((seconds, watts, level) in listOf(Triple(0L, -1200, 70), Triple(5L, -1100, 71)))
            writer.enqueue(TimestampedEmsState(noon.plusSeconds(seconds), grid(watts).copy(batteryCharge = level)))
        writer.flushOnce()
        val averaged = repo.power(LocalDate.parse("2026-02-01")).points.single { it.gridPower != null }
        assertEquals(Triple(noon.epochSecond, -1150, 71), Triple(averaged.ts, averaged.gridPower, averaged.batteryCharge))

        // The History page: a whole day at home, just after midnight and with both directions of the grid.
        val date = LocalDate.parse("2026-01-15")
        val midnight = date.atStartOfDay(HOME_ZONE).toInstant()
        writer.writeMinutes(midnight, 60) { m ->
            emsStateOf(
                gridPower = if (m < 30) 2000 else -1000, gridVoltage = 230, chargerPower = null, heatpumpPower = 600,
                solarPower = 1000, batteryPower = -500, batteryCharge = 40,
            )
        }
        val bar = EnergyBar("2026-01-15", 1000, 1000, 500, null, 600, 0, 500, 2000, houseMissingMinutes = 0)
        assertEquals(listOf(bar), repo.energy(HistoryPeriod.DAY, date).bars)
        assertEquals(listOf(bar), repo.energy(HistoryPeriod.WEEK, date).bars.filter { it.solarWh != null })
        assertEquals(bar, repo.energy(HistoryPeriod.MONTH, date).bars[14])
        assertEquals(bar.copy(date = "2026-01-01"), repo.energy(HistoryPeriod.YEAR, date).bars[0])
        val power = repo.power(date).points
        assertEquals(PowerPoint(midnight.epochSecond, 2000, 1000, null, 600, -500, 40), power[0])
        assertEquals(listOf(-1000, null), listOf(power[11].gridPower, power[12].gridPower))

        // The same day of each item, for the phone app.
        suspend fun of(item: DayItem) = repo.day(item, date).run { listOf(watts[0], watts[11], watts[12], positiveWh, negativeWh) }
        assertEquals(listOf(2000, -1000, null, 1000, 500), of(DayItem.GRID))
        assertEquals(listOf(1000, 1000, null, 1000, 0), of(DayItem.SOLAR))
        assertEquals(listOf(-500, -500, null, 0, 500), of(DayItem.BATTERY))
        assertEquals(listOf(600, 600, null, 600, 0), of(DayItem.HEAT_PUMP))
        assertEquals(listOf(null, null, null, null, null), of(DayItem.CHARGER))
        assertEquals(listOf(3500, 500, null, 2000, 0), of(DayItem.HOUSE))
        assertEquals(midnight.epochSecond, repo.day(DayItem.GRID, date).from)
        // And the energy of each, in a week from Monday the 12th.
        suspend fun inWeek(item: DayItem) = repo.energy(item, HistoryPeriod.WEEK, date).also { assertEquals(7, it.size) }[3]
        assertEquals(ItemEnergy("2026-01-15", 1000, 500), inWeek(DayItem.GRID))
        assertEquals(ItemEnergy("2026-01-15", 0, 500), inWeek(DayItem.BATTERY))
        assertEquals(listOf(1000, 600, 2000, null), listOf(DayItem.SOLAR, DayItem.HEAT_PUMP, DayItem.HOUSE, DayItem.CHARGER).map { inWeek(it).positiveWh })

        // A day with 20 minutes during which the solar panels gave no reading: the house is known for 40 of them.
        val gap = LocalDate.parse("2026-01-16")
        writer.writeMinutes(gap.atStartOfDay(HOME_ZONE).toInstant(), 60) { m -> grid(1000).copy(solarPower = if (m < 20) null else Watt(500), batteryPower = Watt(0), heatpumpPower = Watt(600)) }
        val partial = repo.energy(HistoryPeriod.DAY, gap).bars.single()
        assertEquals(listOf(1000, 600, 1000, 20), listOf(partial.gridImportWh, partial.heatpumpWh, partial.houseWh, partial.houseMissingMinutes))
        val house = repo.day(DayItem.HOUSE, gap)
        assertEquals(ItemEnergy("2026-01-16", 1000, missingMinutes = 20), repo.energy(DayItem.HOUSE, HistoryPeriod.DAY, gap).single())
        assertEquals(listOf(null, 1500, 1000, 20), listOf(house.watts[3], house.watts[4], house.positiveWh, house.missingMinutes))
    }

    /** The clock goes forward on 29 March 2026 and back on 25 October, both Sundays: days of 23 and 25 hours. */
    @Test fun `a day on which the clock changes is one bar of 23 or 25 hours`() = withClickHouse { cfg ->
        val writer = HistoryWriter(cfg, clickHouseClient())
        val repo = HistoryRepository(cfg, clickHouseClient())
        for ((day, hours) in listOf("2026-03-29" to 23, "2026-10-25" to 25)) {
            val date = LocalDate.parse(day)
            // 1 kW from an hour before the day starts at home until an hour after it ends.
            writer.writeMinutes(date.atStartOfDay(HOME_ZONE).toInstant().minusSeconds(3600), (hours + 2) * 60) { grid(1000) }

            assertEquals(listOf(hours * 1000), repo.energy(HistoryPeriod.DAY, date).bars.map { it.gridImportWh }, day)
            assertEquals(listOf(null, null, null, null, null, 1000, hours * 1000), repo.energy(HistoryPeriod.WEEK, date).bars.map { it.gridImportWh }, day)
            assertEquals(hours * 1000, repo.energy(HistoryPeriod.MONTH, date).bars[date.dayOfMonth - 1].gridImportWh, day)
            assertEquals((hours + 2) * 1000, repo.energy(HistoryPeriod.YEAR, date).bars[date.monthValue - 1].gridImportWh, day)
            val power = repo.power(date)
            assertEquals(hours * 3600L, power.to - power.from, day)
            assertEquals(List(hours * 12) { 1000 }, power.points.map { it.gridPower }, day)
            val item = repo.day(DayItem.GRID, date)
            assertEquals(List(hours * 12) { 1000 } to hours * 1000, item.watts to item.positiveWh, day)
        }
    }
}
