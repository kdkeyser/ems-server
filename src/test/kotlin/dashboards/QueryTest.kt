package io.konektis.dashboards

import io.konektis.config.ClickHouseConfig
import io.konektis.ems.EMSState
import io.konektis.history.HistoryPeriod
import io.konektis.history.HistoryRepository
import io.konektis.history.HistoryWriter
import io.konektis.history.TimestampedEmsState
import io.ktor.client.HttpClient
import io.ktor.client.engine.cio.CIO
import io.ktor.client.engine.mock.MockEngine
import io.ktor.client.engine.mock.respond
import io.ktor.http.HttpStatusCode
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import org.junit.Assume.assumeTrue
import org.testcontainers.containers.GenericContainer
import org.testcontainers.containers.wait.strategy.Wait
import org.testcontainers.utility.MountableFile
import java.time.Instant
import java.time.LocalDate
import java.util.concurrent.atomic.AtomicInteger
import kotlin.test.*

class QueryTest {
    private val config = ClickHouseConfig(enabled = true)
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

    @Test fun `only three queries run at once`() = runBlocking {
        val running = AtomicInteger(); val most = AtomicInteger()
        val runner = QueryRunner(config, HttpClient(MockEngine {
            most.accumulateAndGet(running.incrementAndGet(), ::maxOf); delay(30); running.decrementAndGet(); respond("")
        }))
        coroutineScope { List(9) { async { runner.run(lines(Measurement.SOLAR), days("2026-12-26")) } }.awaitAll() }
        assertEquals(3, most.get())
    }

    /** The real thing; needs a container socket, as HistoryIntegrationTest. */
    @Test fun `every choice works on a real database`() = runBlocking {
        assumeTrue("Docker/podman socket not available; skipping",
            runCatching { org.testcontainers.DockerClientFactory.instance().isDockerAvailable }.getOrDefault(false))
        GenericContainer("clickhouse/clickhouse-server:24.8").apply {
            withExposedPorts(8123)
            withCopyFileToContainer(MountableFile.forClasspathResource("/clickhouse-init.sql"), "/docker-entrypoint-initdb.d/init.sql")
            waitingFor(Wait.forHttp("/ping").forPort(8123).forStatusCode(200))
        }.use { container ->
            container.start()
            val cfg = ClickHouseConfig(enabled = true, host = container.host, port = container.getMappedPort(8123))
            val writer = HistoryWriter(cfg, HttpClient(CIO))
            // Thursday 15 January, from 0:00 at home: one hour of import, then half an hour of export. No charger.
            val midnight = Instant.parse("2026-01-14T23:00:00Z")
            for (m in 0L until 90) writer.enqueue(TimestampedEmsState(midnight.plusSeconds(60 * m), EMSState(
                gridPower = if (m < 60) 2000 else -1000, gridVoltage = 230, chargerPower = null, heatpumpPower = if (m < 30) 0 else 600,
                solarPower = 1000, batteryPower = if (m < 60) 500 else -500, batteryCharge = 40,
            )))
            writer.flushOnce()
            val runner = QueryRunner(cfg, HttpClient(CIO))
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
            val history = HistoryRepository(cfg, HttpClient(CIO)).energy(HistoryPeriod.DAY, LocalDate.parse("2026-01-15")).bars.single()
            assertEquals(
                listOf(history.solarWh, history.gridImportWh, history.gridExportWh, history.chargerWh, history.heatpumpWh, history.batteryChargedWh, history.batteryDischargedWh),
                listOf(Measurement.SOLAR, Measurement.GRID_IMPORT, Measurement.GRID_EXPORT, Measurement.CHARGER, Measurement.HEATPUMP, Measurement.BATTERY_CHARGED, Measurement.BATTERY_DISCHARGED)
                    .map { first(it, Calculation.ENERGY, Step.DAY).single() },
            )

            val map = runner.run(ChartContent.Heatmap(Measurement.GRID, Calculation.AVERAGE), days("2026-01-12", "2026-01-18")) as ChartData.Heatmap
            assertEquals(List(7) { 24 }, map.values.map { it.size })
            assertEquals(listOf(2000, -1000, null), map.values[3].take(3)) // Thursday
            assertEquals(2, map.values.flatten().count { it != null })
            for (m in Measurement.entries) for (c in Calculation.entries)
                if (m != Measurement.BATTERY_LEVEL || c != Calculation.ENERGY) runner.run(ChartContent.Heatmap(m, c), days("2026-01-15"))
        }
    }
}
