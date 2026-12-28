package io.konektis.history

import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.doubleOrNull
import kotlinx.serialization.json.jsonObject
import kotlin.math.roundToInt

internal val POWER_COLUMNS = listOf(
    "grid_power", "solar_power", "charger_power", "heatpump_power", "battery_power", "battery_charge",
)

/** Averages over the [POWER_STEP_SECONDS] from [ts], in seconds since 1970. Null: no reading. */
@Serializable
data class PowerPoint(
    val ts: Long,
    val gridPower: Int?,
    val solarPower: Int?,
    val chargerPower: Int?,
    val heatpumpPower: Int?,
    val batteryPower: Int?,
    val batteryCharge: Int?,
)

/**
 * The rows of a ClickHouse answer in JSONEachRow (an object per line; blank lines don't count), each made
 * into a [T] by [row]. What can't be read is a [HistoryQueryException], as a database that doesn't answer is.
 */
fun <T> parseRows(body: String, row: (JsonObject) -> T): List<T> = try {
    body.lineSequence().filter { it.isNotBlank() }.map { row(Json.parseToJsonElement(it).jsonObject) }.toList()
} catch (e: IllegalArgumentException) { // also what kotlinx.serialization throws
    throw HistoryQueryException("ClickHouse sent a row that can't be read: ${e.message}", e)
}

private fun JsonObject.number(name: String): Double? = when (val value = this[name]) {
    null, JsonNull -> null
    is JsonPrimitive -> value.doubleOrNull ?: throw HistoryQueryException("ClickHouse sent '$name' as ${value.content}")
    else -> throw HistoryQueryException("ClickHouse sent '$name' as $value")
}

/** A whole number, rounded: the averages are fractions. Null without a value. */
fun intField(row: JsonObject, name: String): Int? = row.number(name)?.roundToInt()

fun doubleField(row: JsonObject, name: String): Double? = row.number(name)

/** A number every row must have, such as its time: ClickHouse sends the large ones as text. */
fun longField(row: JsonObject, name: String): Long =
    row.number(name)?.toLong() ?: throw HistoryQueryException("ClickHouse sent a row without '$name'")

private fun intOrNull(v: Int?): String = v?.toString() ?: "NULL"

/**
 * Build a single `INSERT INTO <db>.power_raw ... FORMAT Values` statement for [rows], or "" if empty.
 * Timestamps are sent explicitly (toDateTime(epochSeconds)); ClickHouse stores DateTime as UTC.
 * Values are mapped by schema column name, not EMSState field order.
 */
fun buildInsertSql(database: String, rows: List<TimestampedEmsState>): String {
    if (rows.isEmpty()) return ""
    val tuples = rows.joinToString(",") { row ->
        val s = row.state
        "(toDateTime(${row.ts.epochSecond})," +
            "${intOrNull(s.gridPower?.value)},${intOrNull(s.solarPower?.value)},${intOrNull(s.chargerPower?.value)}," +
            "${intOrNull(s.heatpumpPower?.value)},${intOrNull(s.batteryPower?.value)},${intOrNull(s.batteryCharge)})"
    }
    return "INSERT INTO $database.power_raw " +
        "(ts,grid_power,solar_power,charger_power,heatpump_power,battery_power,battery_charge) " +
        "FORMAT Values $tuples"
}

/** The rows of [buildDayPowerSql]. The averages are rounded to whole watts. */
fun parsePowerPoints(body: String): List<PowerPoint> = parseRows(body) { o ->
    PowerPoint(
        ts = longField(o, "time"),
        gridPower = intField(o, "grid_power"),
        solarPower = intField(o, "solar_power"),
        chargerPower = intField(o, "charger_power"),
        heatpumpPower = intField(o, "heatpump_power"),
        batteryPower = intField(o, "battery_power"),
        batteryCharge = intField(o, "battery_charge"),
    )
}
