package io.konektis.history

import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.JsonPrimitive
import java.time.DayOfWeek
import java.time.LocalDate
import java.time.ZoneId
import java.time.temporal.TemporalAdjusters.previousOrSame

/** Where a day starts and ends; the server itself runs in UTC. Also in web/src/dates.ts and Grafana's queries. */
val HOME_ZONE: ZoneId = ZoneId.of("Europe/Brussels")

const val POWER_STEP_SECONDS = 300L

/** What the History pages of the web app and the phone app show at once. The phone app has the same names (WireNamesTest). */
@Serializable
enum class HistoryPeriod(val param: String) {
    @SerialName("day") DAY("day"),
    @SerialName("week") WEEK("week"),
    @SerialName("month") MONTH("month"),
    @SerialName("year") YEAR("year");

    fun spanAround(date: LocalDate): DateSpan = when (this) {
        DAY -> DateSpan(date, date.plusDays(1))
        WEEK -> date.with(previousOrSame(DayOfWeek.MONDAY)).let { DateSpan(it, it.plusWeeks(1)) }
        MONTH -> date.withDayOfMonth(1).let { DateSpan(it, it.plusMonths(1)) }
        YEAR -> date.withDayOfYear(1).let { DateSpan(it, it.plusYears(1)) }
    }

    companion object {
        fun fromParam(param: String?): HistoryPeriod? = entries.firstOrNull { it.param == param }
    }
}

/** Whole days at home, [until] not included. */
data class DateSpan(val from: LocalDate, val until: LocalDate) {
    val fromEpoch get() = from.atStartOfDay(HOME_ZONE).toEpochSecond()
    val untilEpoch get() = until.atStartOfDay(HOME_ZONE).toEpochSecond()
}

/** Energy in one day or month, starting on [date]. Null: no readings, or no such device. */
@Serializable
data class EnergyBar(
    val date: String,
    val solarWh: Int?, val gridImportWh: Int?, val gridExportWh: Int?, val chargerWh: Int?, val heatpumpWh: Int?,
    val batteryChargedWh: Int?, val batteryDischargedWh: Int?,
    /** Everything the house used, charger and heat pump included. */
    val houseWh: Int?,
    /**
     * The minutes with readings during which what the house used is not known (see [houseSql]). [houseWh] leaves
     * those out, so above 0 the house used more than it says, while the other amounts are of the whole time.
     */
    val houseMissingMinutes: Int,
) {
    constructor(date: String) : this(date, null, null, null, null, null, null, null, null, 0)
}

/** Keep in step with web/src/api.ts, as [PowerHistory]. */
@Serializable
data class EnergyHistory(val bars: List<EnergyBar>)

@Serializable
data class PowerHistory(val from: Long, val to: Long, val points: List<PowerPoint>)

/**
 * What the house uses in a minute, from the averages of that minute: sources minus what goes elsewhere. Null
 * without the grid, solar or battery reading. A house that has no solar panels or battery, not yet or no
 * longer, doesn't need theirs: a device counts from its first reading ever until a week after its last.
 */
fun houseSql(database: String, grid: String, solar: String, battery: String): String {
    fun reading(value: String, column: String): String {
        fun ever(moment: String) = "(SELECT $moment FROM $database.power_1m WHERE isNotNull(finalizeAggregation($column)))"
        return "ifNull($value, if(ts >= ${ever("min(ts)")} AND ts < ${ever("max(ts) + INTERVAL 7 DAY")}, NULL, 0))"
    }
    return "$grid + ${reading(solar, "solar_power")} - ${reading(battery, "battery_power")}"
}

internal fun window(span: DateSpan) = "ts >= toDateTime(${span.fromEpoch}) AND ts < toDateTime(${span.untilEpoch})"

/** Only dates, enums and the configured database name go into the SQL, no text of a user. */
fun buildEnergySql(database: String, period: HistoryPeriod, span: DateSpan): String {
    val date = when (period) {
        HistoryPeriod.DAY, HistoryPeriod.WEEK, HistoryPeriod.MONTH -> "toDate(ts, '$HOME_ZONE')"
        HistoryPeriod.YEAR -> "toStartOfMonth(ts, '$HOME_ZONE')"
    }
    // Watts averaged over a minute, so 60 of them make a watt-hour. Without a single reading: null, not 0.
    fun energy(column: String, sign: String = "") =
        "if(count($column) = 0, NULL, ifNull(sumIf($sign$column, $sign$column > 0), 0) / 60)"
    return """
        SELECT toString($date) AS date,
            ${energy("solar_w")} AS solar,
            ${energy("grid_w")} AS grid_import, ${energy("grid_w", "-")} AS grid_export,
            ${energy("charger_w")} AS charger, ${energy("heatpump_w")} AS heatpump,
            ${energy("battery_w")} AS battery_charged, ${energy("battery_w", "-")} AS battery_discharged,
            greatest(sum(${houseSql(database, "grid_w", "solar_w", "battery_w")} AS house_w) / 60, 0) AS house,
            countIf(isNull(house_w)) AS house_missing
        FROM (
            SELECT ts, avgMerge(solar_power) AS solar_w, avgMerge(grid_power) AS grid_w, avgMerge(charger_power) AS charger_w,
                avgMerge(heatpump_power) AS heatpump_w, avgMerge(battery_power) AS battery_w
            FROM $database.power_1m WHERE ${window(span)} GROUP BY ts
        )
        GROUP BY date ORDER BY date FORMAT JSONEachRow
    """.trimIndent()
}

fun buildDayPowerSql(database: String, day: DateSpan): String =
    "SELECT intDiv(toUnixTimestamp(ts), $POWER_STEP_SECONDS) * $POWER_STEP_SECONDS AS time, " +
        POWER_COLUMNS.joinToString(", ") { "avgMerge($it) AS $it" } +
        " FROM $database.power_1m WHERE ${window(day)} GROUP BY time ORDER BY time FORMAT JSONEachRow"

/** One bar for every day or month of the [span], also for those without readings. */
fun parseEnergy(body: String, period: HistoryPeriod, span: DateSpan): List<EnergyBar> {
    val measured = parseRows(body) { o ->
        EnergyBar(
            date = (o["date"] as? JsonPrimitive)?.content ?: throw HistoryQueryException("ClickHouse sent a row without 'date'"),
            solarWh = intField(o, "solar"),
            gridImportWh = intField(o, "grid_import"), gridExportWh = intField(o, "grid_export"),
            chargerWh = intField(o, "charger"), heatpumpWh = intField(o, "heatpump"),
            batteryChargedWh = intField(o, "battery_charged"), batteryDischargedWh = intField(o, "battery_discharged"),
            houseWh = intField(o, "house"),
            houseMissingMinutes = intField(o, "house_missing") ?: 0,
        )
    }.associateBy { it.date }
    val next: (LocalDate) -> LocalDate = when (period) {
        HistoryPeriod.DAY, HistoryPeriod.WEEK, HistoryPeriod.MONTH -> { date -> date.plusDays(1) }
        HistoryPeriod.YEAR -> { date -> date.plusMonths(1) }
    }
    return generateSequence(span.from, next).takeWhile { it < span.until }
        .map { measured["$it"] ?: EnergyBar("$it") }.toList()
}

/** Every step of the day, so that a chart shows a gap where readings are missing instead of drawing across it. */
fun fillGaps(points: List<PowerPoint>, day: DateSpan): List<PowerPoint> {
    val measured = points.associateBy { it.ts }
    return (day.fromEpoch until day.untilEpoch step POWER_STEP_SECONDS)
        .map { measured[it] ?: PowerPoint(it, null, null, null, null, null, null) }
}
