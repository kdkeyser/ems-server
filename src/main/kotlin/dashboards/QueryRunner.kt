package io.konektis.dashboards

import io.klogging.Klogging
import io.konektis.config.ClickHouseConfig
import io.konektis.history.HistoryQueryException
import io.konektis.history.intField
import io.konektis.history.longField
import io.konektis.history.parseRows
import io.konektis.history.select
import io.ktor.client.HttpClient
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import java.time.Instant

/** W, Wh or %, by the calculation and measurement asked for. Null: no readings, or no such device. */
@Serializable
sealed interface ChartData {
    /**
     * `values[m][t]` is measurement m in the step that starts at `times[t]`. The steps that start at
     * [incomplete] are cut off by the period, aren't over yet, or have minutes in which the house's energy isn't
     * known, so they can't be compared with the others.
     */
    @Serializable @SerialName("over_time")
    data class OverTime(
        val from: Long, val to: Long, val step: Step, val times: List<Long>, val incomplete: List<Long>, val values: List<List<Int?>>,
    ) : ChartData

    /** `values[day][hour]`, from Monday. */
    @Serializable @SerialName("heatmap")
    data class Heatmap(val values: List<List<Int?>>) : ChartData
}

/** Asks ClickHouse for the data of one chart, a few at a time so that the history writer isn't held up. */
class QueryRunner(private val config: ClickHouseConfig, private val http: HttpClient) : Klogging {
    private val atOnce = Semaphore(3)

    suspend fun run(content: ChartContent, period: Period, now: Instant = Instant.now()): ChartData {
        content.check()
        period.check()
        if (!config.enabled) throw DashboardException(DashboardError.history_off)
        val window = period.window(now)
        return try {
            when (content) {
                is ChartContent.OverTime -> overTime(content, window, now)
                is ChartContent.Heatmap -> heatmap(content, window)
            }
        } catch (e: HistoryQueryException) {
            logger.warn("Dashboard query failed: ${e.message}")
            throw DashboardException(DashboardError.history_unavailable)
        }
    }

    private suspend fun overTime(chart: ChartContent.OverTime, window: Window, now: Instant): ChartData {
        val step = chart.step.resolve(window, few = chart.style == Style.BARS || chart.calculation == Calculation.ENERGY)
        val times = step.starts(window).take(MAX_STEPS + 1).toList()
        if (times.size > MAX_STEPS) throw DashboardException(DashboardError.too_many_steps)
        val rows = parseRows(select(overTimeSql(config.database, chart, step, window))) { longField(it, "time") to it }.toMap()
        val partlyUnknown = rows.filterValues { (intField(it, HOUSE_MISSING) ?: 0) > 0 }.keys
        // Every step, so that a chart shows a gap instead of drawing across it.
        return ChartData.OverTime(window.from, window.to, step, times, times.filter { it in step.incomplete(window, now) || it in partlyUnknown },
            chart.measurements.indices.map { m -> times.map { t -> rows[t]?.let { intField(it, "v$m") } } })
    }

    private suspend fun heatmap(chart: ChartContent.Heatmap, window: Window): ChartData {
        val rows = parseRows(select(heatmapSql(config.database, chart, window))) {
            (longField(it, "day").toInt() to longField(it, "hour").toInt()) to intField(it, "v0")
        }.toMap()
        return ChartData.Heatmap((1..7).map { day -> (0..23).map { hour -> rows[day to hour] } })
    }

    private suspend fun select(sql: String): String = atOnce.withPermit {
        http.select(config, sql, mapOf("max_execution_time" to 10, "cancel_http_readonly_queries_on_client_close" to 1))
    }
}
