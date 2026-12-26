package io.konektis.dashboards

import io.konektis.config.ClickHouseConfig
import io.konektis.ems.EMSState
import io.konektis.ems.emsStateOf
import io.konektis.history.HOME_ZONE
import io.konektis.history.HistoryPeriod
import io.konektis.history.HistoryRepository
import io.konektis.history.HistoryWriter
import io.konektis.history.clickHouseClient
import io.konektis.history.withClickHouse
import io.konektis.history.writeMinutes
import io.ktor.client.HttpClient
import io.ktor.client.engine.mock.MockEngine
import io.ktor.client.engine.mock.respond
import io.ktor.http.HttpStatusCode
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import java.time.Instant
import java.time.LocalDate
import java.util.concurrent.atomic.AtomicInteger
import kotlin.test.*

class QueryTest {
    private val config = ClickHouseConfig(enabled = true)
    private val longAfter = Instant.parse("2027-06-01T00:00:00Z")
    private fun days(from: String, to: String = from) = Period.Fixed(LocalDate.parse(from), LocalDate.parse(to))
    private fun lines(vararg m: Measurement, calculation: Calculation = Calculation.AVERAGE, step: Step = Step.HOUR) =
        ChartContent.OverTime(m.toList(), calculation, step, Style.LINES, stacked = false)

    @Test fun `steps without readings are there, as unknown`() = runBlocking {
        val runner = QueryRunner(config, HttpClient(MockEngine { respond("""{"time":1798243200,"v0":100.4,"v1":null}""") }))
        val data = assertIs<ChartData.OverTime>(runner.run(lines(Measurement.SOLAR, Measurement.CHARGER), days("2026-12-26")))
        assertEquals(24, data.times.size)
        assertEquals(listOf(null, 100, null), data.values[0].take(3))
        assertTrue(data.values[1].all { it == null })
    }

    @Test fun `steps that are cut off by the period, or not over yet, are incomplete`() = runBlocking {
        val runner = QueryRunner(config, HttpClient(MockEngine { respond("") }))
        suspend fun incomplete(period: Period, step: Step, now: String) =
            (runner.run(lines(Measurement.SOLAR, step = step), period, Instant.parse(now)) as ChartData.OverTime)
                .incomplete.map { Instant.ofEpochSecond(it).atZone(HOME_ZONE).toLocalDateTime().toString() }
        // 1 and 31 December are a Tuesday and a Thursday.
        assertEquals(listOf("2026-11-30T00:00", "2026-12-28T00:00"), incomplete(days("2026-12-01", "2026-12-31"), Step.WEEK, "2027-02-01T12:00:00Z"))
        assertEquals(emptyList(), incomplete(days("2026-12-01", "2026-12-31"), Step.MONTH, "2027-02-01T12:00:00Z"))
        assertEquals(listOf("2026-12-26T00:00"), incomplete(Period.Relative(Range.THIS_WEEK), Step.DAY, "2026-12-26T12:00:00Z"))
        assertEquals(listOf("2026-12-26T13:00"), incomplete(Period.Relative(Range.TODAY), Step.HOUR, "2026-12-26T12:30:00Z"))
    }

    @Test fun `too many steps are refused before the database is asked`() = runBlocking {
        val runner = QueryRunner(config, HttpClient(MockEngine { error("asked") }))
        val refused = assertFailsWith<DashboardException> { runner.run(lines(Measurement.SOLAR, step = Step.FIVE_MINUTES), days("2026-01-01", "2026-12-31")) }
        assertEquals(DashboardError.too_many_steps, refused.error)
    }

    @Test fun `a switched off or failing database is told apart`() = runBlocking {
        fun error(runner: QueryRunner) = assertFailsWith<DashboardException> { runBlocking { runner.run(lines(Measurement.SOLAR), days("2026-12-26")) } }.error
        assertEquals(DashboardError.history_off, error(QueryRunner(ClickHouseConfig(enabled = false), HttpClient(MockEngine { error("asked") }))))
        assertEquals(DashboardError.history_unavailable, error(QueryRunner(config, HttpClient(MockEngine { respond("no", HttpStatusCode.InternalServerError) }))))
        assertEquals(DashboardError.history_unavailable, error(QueryRunner(config, HttpClient(MockEngine { throw java.io.IOException("down") }))))
    }

    @Test fun `rows the database shouldn't send are a failing database`() = runBlocking {
        for (body in listOf("""{"v0":5}""", """{"time":"soon","v0":5}""", """{"time":1798243200,"v0":"much"}""", "Code: 241. DB::Exception")) {
            val runner = QueryRunner(config, HttpClient(MockEngine { respond(body) }))
            assertEquals(DashboardError.history_unavailable, assertFailsWith<DashboardException>(body) { runner.run(lines(Measurement.SOLAR), days("2026-12-26")) }.error)
            assertEquals(DashboardError.history_unavailable, assertFailsWith<DashboardException>(body) { runner.run(ChartContent.Heatmap(Measurement.SOLAR, Calculation.AVERAGE), days("2026-12-26")) }.error)
        }
    }

    @Test fun `times are read whole, also as text and beyond 2038`() = runBlocking {
        val runner = QueryRunner(config, HttpClient(MockEngine { respond("""{"time":"4102354800","v0":7}""") }))
        val data = assertIs<ChartData.OverTime>(runner.run(lines(Measurement.SOLAR), days("2099-12-31")))
        assertEquals(4102354800L to 7, data.times[0] to data.values[0][0])
    }

    @Test fun `only three queries run at once`() = runBlocking {
        val running = AtomicInteger(); val most = AtomicInteger()
        val runner = QueryRunner(config, HttpClient(MockEngine {
            most.accumulateAndGet(running.incrementAndGet(), ::maxOf); delay(30); running.decrementAndGet(); respond("")
        }))
        coroutineScope { List(9) { async { runner.run(lines(Measurement.SOLAR), days("2026-12-26")) } }.awaitAll() }
        assertEquals(3, most.get())
    }

    /** The real thing; needs a container socket, as HistoryIntegrationTest. */
    @Test fun `every choice works on a real database`() {
        withClickHouse { cfg ->
            val writer = HistoryWriter(cfg, clickHouseClient())
            // Thursday 15 January, from 0:00 at home: one hour of import, then half an hour of export. No charger.
            val midnight = Instant.parse("2026-01-14T23:00:00Z")
            writer.writeMinutes(midnight, 90) { m ->
                emsStateOf(
                    gridPower = if (m < 60) 2000 else -1000, gridVoltage = 230, chargerPower = null, heatpumpPower = if (m < 30) 0 else 600,
                    solarPower = 1000, batteryPower = if (m < 60) 500 else -500, batteryCharge = 40,
                )
            }
            val runner = QueryRunner(cfg, clickHouseClient())
            suspend fun first(m: Measurement, c: Calculation, step: Step, count: Int = 1) =
                (runner.run(lines(m, calculation = c, step = step), days("2026-01-15")) as ChartData.OverTime).values[0].take(count)

            val power = Measurement.entries - Measurement.BATTERY_LEVEL
            assertEquals(
                mapOf(
                    Measurement.SOLAR to 1500, Measurement.HOUSE to 2500 + 250, Measurement.CHARGER to null, Measurement.HEATPUMP to 600,
                    Measurement.GRID to 1500, Measurement.GRID_IMPORT to 2000, Measurement.GRID_EXPORT to 500,
                    Measurement.BATTERY to 250, Measurement.BATTERY_CHARGED to 500, Measurement.BATTERY_DISCHARGED to 250,
                ),
                power.associateWith { first(it, Calculation.ENERGY, Step.DAY).single() },
            )
            assertEquals(listOf(2000, -1000, null), first(Measurement.GRID, Calculation.AVERAGE, Step.HOUR, 3))
            assertEquals(listOf(300, 600), first(Measurement.HEATPUMP, Calculation.AVERAGE, Step.HOUR, 2))
            assertEquals(listOf(0), first(Measurement.HEATPUMP, Calculation.LOWEST, Step.HOUR))
            assertEquals(listOf(600), first(Measurement.HEATPUMP, Calculation.HIGHEST, Step.HOUR))
            assertEquals(listOf(40), first(Measurement.BATTERY_LEVEL, Calculation.AVERAGE, Step.HOUR))
            assertEquals(listOf(0, 0, 600), first(Measurement.HEATPUMP, Calculation.AVERAGE, Step.QUARTER, 3))
            // 0:58 to 1:02 at home: around the moment import became export.
            val zoomed = runner.run(lines(Measurement.GRID, step = Step.AUTO), midnight.epochSecond.let { Period.Exact(it + 58 * 60, it + 62 * 60) }) as ChartData.OverTime
            assertEquals(Step.ONE_MINUTE to listOf(2000, 2000, -1000, -1000), zoomed.step to zoomed.values[0])
            for (step in Step.entries) assertNotNull(first(Measurement.SOLAR, Calculation.AVERAGE, step).single(), "$step")

            // The totals of the History page.
            val history = HistoryRepository(cfg, clickHouseClient()).energy(HistoryPeriod.DAY, LocalDate.parse("2026-01-15")).bars.single()
            assertEquals(
                listOf(history.solarWh, history.gridImportWh, history.gridExportWh, history.chargerWh, history.heatpumpWh, history.batteryChargedWh, history.batteryDischargedWh, history.houseWh),
                listOf(Measurement.SOLAR, Measurement.GRID_IMPORT, Measurement.GRID_EXPORT, Measurement.CHARGER, Measurement.HEATPUMP, Measurement.BATTERY_CHARGED, Measurement.BATTERY_DISCHARGED, Measurement.HOUSE)
                    .map { first(it, Calculation.ENERGY, Step.DAY).single() },
            )

            val map = runner.run(ChartContent.Heatmap(Measurement.GRID, Calculation.AVERAGE), days("2026-01-12", "2026-01-18")) as ChartData.Heatmap
            assertEquals(List(7) { 24 }, map.values.map { it.size })
            assertEquals(listOf(2000, -1000, null), map.values[3].take(3)) // Thursday
            assertEquals(2, map.values.flatten().count { it != null })
            for (m in Measurement.entries) for (c in Calculation.entries)
                if (m != Measurement.BATTERY_LEVEL || c != Calculation.ENERGY) runner.run(ChartContent.Heatmap(m, c), days("2026-01-15"))

            // The house is unknown while the solar panels or battery can't be read, but not before they were installed.
            suspend fun hours(date: LocalDate, solar: (Int) -> Int?, battery: (Int) -> Int?) {
                writer.writeMinutes(date.atStartOfDay(HOME_ZONE).toInstant(), 4 * 60) { m ->
                    emsStateOf(
                        gridPower = 1000, gridVoltage = 230, chargerPower = null, heatpumpPower = null,
                        solarPower = solar(m / 60), batteryPower = battery(m / 60), batteryCharge = null,
                    )
                }
            }
            suspend fun house(date: LocalDate) = (runner.run(lines(Measurement.HOUSE), Period.Fixed(date, date)) as ChartData.OverTime).values[0].take(4)
            val before = LocalDate.parse("2026-01-10").also { hours(it, { null }, { null }) }
            val outage = LocalDate.parse("2026-01-16").also { d -> hours(d, { if (it == 1) null else 500 }, { if (it == 2) null else -200 }) }
            val offline = LocalDate.parse("2026-01-18").also { hours(it, { null }, { 0 }) }
            val removed = LocalDate.parse("2026-01-24").also { hours(it, { null }, { null }) }
            assertEquals(List(4) { 1000 }, house(before))
            assertEquals(listOf(1700, null, null, 1700), house(outage))
            assertEquals(List(4) { null }, house(offline))
            assertEquals(List(4) { null }, house(removed), "the battery was still there less than a week before")
            hours(removed.plusDays(8), { null }, { null })
            assertEquals(List(4) { 1000 }, house(removed.plusDays(8)))
            // The energy of a day leaves out the hours in which the house is unknown, and says how much that is.
            val repository = HistoryRepository(cfg, clickHouseClient())
            assertEquals(
                listOf(4000 to 0, 3400 to 120, null to 240, 4000 to 0),
                listOf(before, outage, offline, removed.plusDays(8)).map { repository.energy(HistoryPeriod.DAY, it).bars.single().run { houseWh to houseMissingMinutes } },
            )
            suspend fun energy(m: Measurement, step: Step) =
                runner.run(lines(m, calculation = Calculation.ENERGY, step = step), Period.Fixed(before, outage), longAfter) as ChartData.OverTime
            val perDay = energy(Measurement.HOUSE, Step.DAY)
            assertEquals(listOf(4000, null, 3400), listOf(0, 1, 6).map { perDay.values[0][it] })
            assertEquals(listOf(perDay.times[6]), perDay.incomplete, "only the day with hours in which the house is unknown")
            val perHour = energy(Measurement.HOUSE, Step.HOUR)
            assertEquals(listOf(6 * 24 + 1, 6 * 24 + 2), perHour.incomplete.map { perHour.times.indexOf(it) })
            assertEquals(emptyList<Long>(), energy(Measurement.GRID_IMPORT, Step.DAY).incomplete, "the grid was read all the time")
            assertEquals(emptyList<Long>(), (runner.run(lines(Measurement.HOUSE, step = Step.DAY), Period.Fixed(before, outage), longAfter) as ChartData.OverTime).incomplete, "an average is of the time that is known")
        }
    }

    /** The clock goes forward on 29 March 2026 and back on 25 October, both Sundays: days of 23 and 25 hours. */
    @Test fun `a day on which the clock changes has 23 or 25 hours, and is one day`() = withClickHouse { cfg ->
        val writer = HistoryWriter(cfg, clickHouseClient())
        val runner = QueryRunner(cfg, clickHouseClient())
        for ((day, hours) in listOf("2026-03-29" to 23, "2026-10-25" to 25)) {
            val date = LocalDate.parse(day)
            // 1 kW from an hour before the day starts at home until an hour after it ends.
            writer.writeMinutes(date.atStartOfDay(HOME_ZONE).toInstant().minusSeconds(3600), (hours + 2) * 60) {
                emsStateOf(gridPower = 1000, gridVoltage = 230, chargerPower = null, heatpumpPower = null, solarPower = null, batteryPower = null, batteryCharge = null)
            }
            suspend fun energy(step: Step, period: Period) =
                (runner.run(lines(Measurement.GRID_IMPORT, calculation = Calculation.ENERGY, step = step), period, longAfter) as ChartData.OverTime).values[0]
            assertEquals(List(hours) { 1000 }, energy(Step.HOUR, days(day)), day)
            assertEquals(listOf(hours * 1000), energy(Step.DAY, days(day)), day)
            assertEquals(listOf(1000, hours * 1000, 1000), energy(Step.DAY, Period.Fixed(date.minusDays(1), date.plusDays(1))), day)
            assertEquals(listOf((hours + 1) * 1000, 1000), energy(Step.WEEK, Period.Fixed(date.minusDays(1), date.plusDays(1))), day)
            assertEquals(listOf((hours + 2) * 1000), energy(Step.MONTH, Period.Fixed(date.minusDays(1), date.plusDays(1))), day)
            // Hour by weekday: the Sunday has every hour of the clock once, with the hour that was skipped empty.
            val sunday = (runner.run(ChartContent.Heatmap(Measurement.GRID, Calculation.AVERAGE), days(day), longAfter) as ChartData.Heatmap).values[6]
            assertEquals(List(24) { if (hours == 23 && it == 2) null else 1000 }, sunday, day)
        }
    }
}
