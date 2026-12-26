package io.konektis.dashboards

import io.konektis.history.HOME_ZONE
import io.konektis.history.houseSql

/*
 * Every piece of SQL comes from this file: enums choose it, and only numbers and the configured database
 * name are filled in. Nothing a user typed can get here.
 */

/** From the averages of one minute. Null while a reading it needs is missing. */
private fun Measurement.sql(database: String): String = when (this) {
    Measurement.SOLAR -> "solar"
    Measurement.HOUSE -> houseSql(database, "grid", "solar", "battery")
    Measurement.CHARGER -> "charger"
    Measurement.HEATPUMP -> "heatpump"
    Measurement.GRID -> "grid"
    Measurement.GRID_IMPORT -> positive("grid")
    Measurement.GRID_EXPORT -> positive("-grid")
    Measurement.BATTERY -> "battery"
    Measurement.BATTERY_CHARGED -> positive("battery")
    Measurement.BATTERY_DISCHARGED -> positive("-battery")
    Measurement.BATTERY_LEVEL -> "level"
}

private fun positive(value: String) = "if($value < 0, 0, $value)"

private fun Calculation.of(value: String, perHour: Boolean) = when (this) {
    Calculation.AVERAGE -> "avg($value)"
    Calculation.LOWEST -> "min($value)"
    Calculation.HIGHEST -> "max($value)"
    // Watts during a minute; 60 of them make a watt-hour. The average power is also the energy of an average hour.
    Calculation.ENERGY -> if (perHour) "avg($value)" else "sum($value) / 60"
}

private fun value(database: String, measurement: Measurement, calculation: Calculation, perHour: Boolean): String {
    val sql = calculation.of(measurement.sql(database), perHour)
    // Meters are not read at the same instant, which can make the house seem to use less than nothing.
    return if (measurement == Measurement.HOUSE) positive(sql) else sql
}

private fun minutes(database: String, window: Window) = """
    SELECT ts, avgMerge(grid_power) AS grid, avgMerge(solar_power) AS solar, avgMerge(charger_power) AS charger,
        avgMerge(heatpump_power) AS heatpump, avgMerge(battery_power) AS battery, avgMerge(battery_charge) AS level
    FROM $database.power_1m WHERE ts >= toDateTime(${window.from}) AND ts < toDateTime(${window.to}) GROUP BY ts"""

private fun Step.startSql(): String {
    fun midnight(day: String) = "toUnixTimestamp(toDateTime($day, '$HOME_ZONE'))"
    return when (this) {
        Step.AUTO -> error("Resolve the automatic step first")
        Step.ONE_MINUTE, Step.FIVE_MINUTES, Step.QUARTER, Step.HOUR -> "intDiv(toUnixTimestamp(ts), $seconds) * $seconds"
        Step.DAY -> midnight("toDate(ts, '$HOME_ZONE')")
        Step.WEEK -> midnight("toStartOfWeek(ts, 1, '$HOME_ZONE')")
        Step.MONTH -> midnight("toStartOfMonth(ts, '$HOME_ZONE')")
    }
}

const val HOUSE_MISSING = "house_missing"

/** Rows of `time` and `v0`, `v1`… in the order of the measurements; [HOUSE_MISSING] minutes, where that matters. */
fun overTimeSql(database: String, chart: ChartContent.OverTime, step: Step, window: Window): String {
    val values = chart.measurements.withIndex().joinToString { (i, m) -> "${value(database, m, chart.calculation, perHour = false)} AS v$i" }
    // Energy is a sum: with minutes in which the house is unknown, a step has too little of it.
    val missing = if (chart.calculation == Calculation.ENERGY && Measurement.HOUSE in chart.measurements)
        ", countIf(isNull(${Measurement.HOUSE.sql(database)})) AS $HOUSE_MISSING" else ""
    return "SELECT ${step.startSql()} AS time, $values$missing FROM (${minutes(database, window)}) GROUP BY time ORDER BY time FORMAT JSONEachRow"
}

/** Rows of `day` (Monday is 1), `hour` and `v0`. */
fun heatmapSql(database: String, chart: ChartContent.Heatmap, window: Window): String =
    "SELECT toDayOfWeek(ts, 0, '$HOME_ZONE') AS day, toHour(ts, '$HOME_ZONE') AS hour, " +
        "${value(database, chart.measurement, chart.calculation, perHour = true)} AS v0 " +
        "FROM (${minutes(database, window)}) GROUP BY day, hour ORDER BY day, hour FORMAT JSONEachRow"
