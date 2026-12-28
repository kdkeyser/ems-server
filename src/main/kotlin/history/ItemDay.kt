package io.konektis.history

import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.JsonObject
import java.time.LocalDate
import kotlin.math.roundToInt

/** What the phone app's Home shows a circle of. Its own list has the same names (WireNamesTest compares the two). */
@Serializable
enum class DayItem {
    @SerialName("solar") SOLAR,
    @SerialName("grid") GRID,
    @SerialName("battery") BATTERY,
    /** Everything the house uses, charger and heat pump included. */
    @SerialName("house") HOUSE,
    @SerialName("charger") CHARGER,
    @SerialName("heatpump") HEAT_PUMP,
}

/** One item during one day at home, for the phone app. The signs are those of everywhere: solar is positive while producing. */
@Serializable
data class DayPower(
    /** Midnight, in seconds since 1970. */
    val from: Long,
    val stepSeconds: Int,
    /** The average of each step until the next midnight. Null: no reading, or not yet. */
    val watts: List<Int?>,
    /** Everything above zero, such as import. Null without a single reading. */
    val positiveWh: Int?,
    /** Everything below zero, such as export; itself a positive number. */
    val negativeWh: Int?,
    /** Only for the house, see [EnergyBar.houseMissingMinutes]: above 0 it used more than [positiveWh]. */
    val missingMinutes: Int = 0,
)

/** One item during one day, or one month of a year, starting on [date]. For the phone app; the amounts are those of [EnergyBar]. */
@Serializable
data class ItemEnergy(
    val date: String,
    /** What was produced, imported, charged or used. Null: no readings, or no such device. */
    val positiveWh: Int?,
    /** What was exported or discharged. Null for the items that go one way. */
    val negativeWh: Int? = null,
    /** Only for the house, see [EnergyBar.houseMissingMinutes]. */
    val missingMinutes: Int = 0,
)

fun EnergyBar.of(item: DayItem): ItemEnergy = when (item) {
    DayItem.SOLAR -> ItemEnergy(date, solarWh)
    DayItem.GRID -> ItemEnergy(date, gridImportWh, gridExportWh)
    DayItem.BATTERY -> ItemEnergy(date, batteryChargedWh, batteryDischargedWh)
    DayItem.HOUSE -> ItemEnergy(date, houseWh, missingMinutes = houseMissingMinutes)
    DayItem.CHARGER -> ItemEnergy(date, chargerWh)
    DayItem.HEAT_PUMP -> ItemEnergy(date, heatpumpWh)
}

/** What the phone app can ask about one item. */
interface ItemHistory {
    suspend fun day(item: DayItem, date: LocalDate): DayPower
    /** Per day of the week or month around [date], or per month of its year. */
    suspend fun energy(item: DayItem, period: HistoryPeriod, date: LocalDate): List<ItemEnergy>
}

/** Averages per [POWER_STEP_SECONDS], and per step the energy above and below zero, counted per minute as in [buildEnergySql]. */
fun buildItemDaySql(database: String, item: DayItem, day: DateSpan): String {
    fun average(column: String) = "avgMerge($column)"
    val watts = when (item) {
        DayItem.SOLAR -> average("solar_power")
        DayItem.GRID -> average("grid_power")
        DayItem.BATTERY -> average("battery_power")
        DayItem.CHARGER -> average("charger_power")
        DayItem.HEAT_PUMP -> average("heatpump_power")
        DayItem.HOUSE -> houseSql(database, "grid_w", "solar_w", "battery_w")
    }
    val minutes = "FROM $database.power_1m WHERE ${window(day)} GROUP BY ts"
    val source = when (item) {
        DayItem.HOUSE -> "(SELECT ts, ${average("grid_power")} AS grid_w, ${average("solar_power")} AS solar_w, ${average("battery_power")} AS battery_w $minutes)"
        DayItem.SOLAR, DayItem.GRID, DayItem.BATTERY, DayItem.CHARGER, DayItem.HEAT_PUMP -> null
    }
    val perMinute = if (source == null) "SELECT ts, $watts AS w $minutes" else "SELECT ts, $watts AS w FROM $source"
    return """
        SELECT intDiv(toUnixTimestamp(ts), $POWER_STEP_SECONDS) * $POWER_STEP_SECONDS AS time, avg(w) AS watts,
            sumIf(w, w > 0) / 60 AS positive, sumIf(-w, w < 0) / 60 AS negative, countIf(isNull(w)) AS missing
        FROM ($perMinute)
        GROUP BY time ORDER BY time FORMAT JSONEachRow
    """.trimIndent()
}

private class Step(val time: Long, val watts: Int?, val positive: Double, val negative: Double, val missing: Int)

/** The rows of [buildItemDaySql], with every step of the [day]. */
fun parseItemDay(body: String, item: DayItem, day: DateSpan): DayPower {
    val steps = parseRows(body) { o: JsonObject ->
        Step(longField(o, "time"), intField(o, "watts"), doubleField(o, "positive") ?: 0.0, doubleField(o, "negative") ?: 0.0, intField(o, "missing") ?: 0)
    }.associateBy { it.time }
    val watts = (day.fromEpoch until day.untilEpoch step POWER_STEP_SECONDS).map { steps[it]?.watts }
    val known = watts.any { it != null }
    val positive = steps.values.sumOf { it.positive }
    val negative = steps.values.sumOf { it.negative }
    fun power(watts: List<Int?>, positiveWh: Double, negativeWh: Double, missingMinutes: Int = 0) = DayPower(
        day.fromEpoch, POWER_STEP_SECONDS.toInt(), watts,
        positiveWh.roundToInt().takeIf { known }, negativeWh.roundToInt().takeIf { known }, missingMinutes,
    )
    return when (item) {
        // The meters measure at slightly different moments, so that a quiet house can seem to produce a little.
        DayItem.HOUSE -> power(watts.map { it?.coerceAtLeast(0) }, (positive - negative).coerceAtLeast(0.0), 0.0, steps.values.sumOf { it.missing })
        DayItem.SOLAR, DayItem.GRID, DayItem.BATTERY, DayItem.CHARGER, DayItem.HEAT_PUMP -> power(watts, positive, negative)
    }
}
