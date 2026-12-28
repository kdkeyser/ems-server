package io.konektis.history

import io.konektis.config.ClickHouseConfig
import io.ktor.client.HttpClient
import java.time.LocalDate

/**
 * Reads power history from ClickHouse over its HTTP interface. SQL generation and parsing are the pure
 * helpers in EnergyHistory.kt and HistorySql.kt; this class only does the HTTP call.
 */
class HistoryRepository(
    private val config: ClickHouseConfig,
    private val http: HttpClient,
) : ItemHistory {
    /** Energy per day of a day, week or month, or per month of a year. */
    suspend fun energy(period: HistoryPeriod, date: LocalDate): EnergyHistory {
        val span = period.spanAround(date)
        return EnergyHistory(parseEnergy(http.select(config, buildEnergySql(config.database, period, span)), period, span))
    }

    /** Average power during one day, in steps of [POWER_STEP_SECONDS]. */
    suspend fun power(date: LocalDate): PowerHistory {
        val day = HistoryPeriod.DAY.spanAround(date)
        val points = parsePowerPoints(http.select(config, buildDayPowerSql(config.database, day)))
        return PowerHistory(day.fromEpoch, day.untilEpoch, fillGaps(points, day))
    }

    override suspend fun energy(item: DayItem, period: HistoryPeriod, date: LocalDate): List<ItemEnergy> = energy(period, date).bars.map { it.of(item) }

    override suspend fun day(item: DayItem, date: LocalDate): DayPower {
        val day = HistoryPeriod.DAY.spanAround(date)
        return parseItemDay(http.select(config, buildItemDaySql(config.database, item, day)), item, day)
    }
}
