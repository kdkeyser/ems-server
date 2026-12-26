package io.konektis.history

import io.konektis.config.ClickHouseConfig
import io.ktor.client.HttpClient
import io.ktor.client.request.basicAuth
import io.ktor.client.request.get
import io.ktor.client.request.parameter
import io.ktor.client.statement.HttpResponse
import io.ktor.client.statement.bodyAsText
import io.ktor.http.isSuccess
import kotlinx.coroutines.CancellationException
import java.time.LocalDate

/** Thrown when ClickHouse is unreachable or returns a non-2xx response for a history query. */
class HistoryQueryException(message: String, cause: Throwable? = null) : Exception(message, cause)

/**
 * Reads power history from ClickHouse over its HTTP interface. SQL generation and parsing are the pure
 * helpers in HistorySql.kt; this class only does the HTTP call. Owns its HttpClient (injected).
 */
class HistoryRepository(
    private val config: ClickHouseConfig,
    private val http: HttpClient,
) {
    private val url = "http://${config.host}:${config.port}/"

    suspend fun query(range: HistoryRange, resolution: HistoryResolution): HistoryResponse =
        HistoryResponse(resolution.param, parsePowerPoints(select(buildSelectSql(config.database, range, resolution))))

    /** Energy per day of a day, week or month, or per month of a year. */
    suspend fun energy(period: HistoryPeriod, date: LocalDate): EnergyHistory {
        val span = period.spanAround(date)
        return EnergyHistory(parseEnergy(select(buildEnergySql(config.database, period, span)), period, span))
    }

    /** Average power during one day, in steps of [POWER_STEP_SECONDS]. */
    suspend fun power(date: LocalDate): PowerHistory {
        val day = HistoryPeriod.DAY.spanAround(date)
        val points = parsePowerPoints(select(buildDayPowerSql(config.database, day)), timeField = "time")
        return PowerHistory(day.fromEpoch, day.untilEpoch, fillGaps(points, day))
    }

    private suspend fun select(sql: String): String {
        val resp: HttpResponse
        val body: String
        try {
            resp = http.get(url) {
                basicAuth(config.user, config.password)
                parameter("query", sql)
            }
            body = resp.bodyAsText()
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            throw HistoryQueryException("ClickHouse unreachable: ${e.message}", e)
        }
        if (!resp.status.isSuccess()) throw HistoryQueryException("ClickHouse error ${resp.status}: $body")
        return body
    }
}
