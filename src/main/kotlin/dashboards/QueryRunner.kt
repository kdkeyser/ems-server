package io.konektis.dashboards

import io.klogging.Klogging
import io.konektis.config.ClickHouseConfig
import io.konektis.history.intField
import io.konektis.history.jsonRows
import io.ktor.client.HttpClient
import io.ktor.client.request.basicAuth
import io.ktor.client.request.get
import io.ktor.client.request.parameter
import io.ktor.client.statement.bodyAsText
import io.ktor.http.isSuccess
import kotlinx.coroutines.CancellationException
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
     * [incomplete] are cut off by the period or aren't over yet, so they can't be compared with the others.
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
        return when (content) {
            is ChartContent.OverTime -> overTime(content, window, now)
            is ChartContent.Heatmap -> heatmap(content, window)
        }
    }

    private suspend fun overTime(chart: ChartContent.OverTime, window: Window, now: Instant): ChartData {
        val step = chart.step.resolve(window, few = chart.style == Style.BARS || chart.calculation == Calculation.ENERGY)
        val times = step.starts(window).take(MAX_STEPS + 1).toList()
        if (times.size > MAX_STEPS) throw DashboardException(DashboardError.too_many_steps)
        val rows = jsonRows(select(overTimeSql(config.database, chart, step, window))).associateBy { intField(it, "time")!!.toLong() }
        // Every step, so that a chart shows a gap instead of drawing across it.
        return ChartData.OverTime(window.from, window.to, step, times, step.incomplete(window, now),
            chart.measurements.indices.map { m -> times.map { t -> rows[t]?.let { intField(it, "v$m") } } })
    }

    private suspend fun heatmap(chart: ChartContent.Heatmap, window: Window): ChartData {
        val rows = jsonRows(select(heatmapSql(config.database, chart, window)))
            .associate { (intField(it, "day")!! to intField(it, "hour")!!) to intField(it, "v0") }
        return ChartData.Heatmap((1..7).map { day -> (0..23).map { hour -> rows[day to hour] } })
    }

    private suspend fun select(sql: String): String = atOnce.withPermit {
        try {
            val response = http.get("http://${config.host}:${config.port}/") {
                basicAuth(config.user, config.password)
                parameter("query", sql)
                parameter("max_execution_time", 10)
                parameter("cancel_http_readonly_queries_on_client_close", 1)
            }
            val body = response.bodyAsText()
            if (response.status.isSuccess()) return@withPermit body
            logger.warn("Dashboard query failed: ${response.status} $body")
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            logger.warn("Dashboard query failed: ${e.message}")
        }
        throw DashboardException(DashboardError.history_unavailable)
    }
}
