package io.konektis.grafana

import io.konektis.config.ClickHouseConfig
import io.konektis.history.clickHouseClient
import io.konektis.history.withClickHouse
import io.ktor.client.request.post
import io.ktor.client.request.setBody
import io.ktor.client.statement.bodyAsText
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import java.io.File
import kotlin.test.*

/** Runs the queries of the dashboards themselves, as Grafana does: the `rawSql` in deploy/grafana/dashboards. */
class EnergyQueriesTest {
    private val client = clickHouseClient()

    private suspend fun exec(clickhouse: ClickHouseConfig, sql: String): String =
        client.post("http://${clickhouse.host}:${clickhouse.port}/") { setBody(sql) }.bodyAsText()

    /** Every query of every dashboard, by the title of its panel. */
    private val queries: Map<String, String> = File("deploy/grafana/dashboards").listFiles { f -> f.extension == "json" }!!
        .flatMap { Json.parseToJsonElement(it.readText()).jsonObject.getValue("panels").jsonArray }
        .associate { panel ->
            panel.jsonObject.getValue("title").jsonPrimitive.content to
                panel.jsonObject.getValue("targets").jsonArray.single().jsonObject.getValue("rawSql").jsonPrimitive.content
        }

    /** The first row of the panel called [title], over all time. */
    private suspend fun firstRow(clickhouse: ClickHouseConfig, title: String): List<String> {
        val sql = queries.getValue(title).replace("\$__timeFilter(ts)", "1")
        val answer = exec(clickhouse, "$sql FORMAT TabSeparated")
        return answer.lineSequence().first { it.isNotBlank() }.split('\t').also { row -> assertNotNull(row[1].toDoubleOrNull(), answer) }
    }

    private suspend fun seed(
        clickhouse: ClickHouseConfig, minutes: Int,
        grid: Int? = null, solar: Int? = null, charger: Int? = null, heatpump: Int? = null, battery: Int? = null, level: Int? = null,
    ) {
        fun v(x: Int?) = x?.toString() ?: "NULL"
        val rows = (0 until minutes).joinToString(",") { m ->
            "(toDateTime('2026-01-01 00:00:00') + INTERVAL $m MINUTE,${v(grid)},${v(solar)},${v(charger)},${v(heatpump)},${v(battery)},${v(level)})"
        }
        exec(clickhouse, "INSERT INTO ems.power_raw (ts,grid_power,solar_power,charger_power,heatpump_power,battery_power,battery_charge) VALUES $rows")
    }

    @Test fun `every panel's query runs, and the energy per day adds up`() = withClickHouse { clickhouse ->
        // An hour from 1:00 at home on New Year's Day; the battery charges for the first half of it and discharges after.
        seed(clickhouse, minutes = 30, grid = 2000, solar = 1000, charger = 3680, heatpump = 800, battery = 1500, level = 40)
        exec(clickhouse, "INSERT INTO ems.power_raw (ts,grid_power,solar_power,charger_power,heatpump_power,battery_power,battery_charge) " +
            "SELECT ts + INTERVAL 30 MINUTE, -500, solar_power, charger_power, heatpump_power, -600, 41 FROM ems.power_raw")

        fun kWh(row: List<String>) = row.drop(1).map { it.toDouble() }
        assertEquals(listOf("2026-01-01", "1", "0.25"), firstRow(clickhouse, "Grid energy per day (kWh)"))
        assertEquals(listOf(1.0), kWh(firstRow(clickhouse, "Solar produced per day (kWh)")))
        assertEquals(listOf(0.75, 0.3), kWh(firstRow(clickhouse, "Battery throughput per day (kWh)")))
        assertEquals(listOf(3.68, 0.8), kWh(firstRow(clickhouse, "Device energy per day (kWh)")))
        assertEquals(listOf("2026-01-01 00:00:00", "2000", "1000", "3680", "800", "1500"), firstRow(clickhouse, "Power (W)"))
        assertEquals(listOf("2026-01-01 00:00:00", "40"), firstRow(clickhouse, "Battery SoC (%)"))
        assertEquals(listOf("2026-01-01 00:00:00", "1500", "40"), firstRow(clickhouse, "Battery power (W) and SoC (%)"))
        assertEquals(7, queries.size, "a new panel needs a line here")
    }

    @Test fun `a day is a day at home`() = withClickHouse { clickhouse ->
        // 23:30 UTC on 31 December is 0:30 on New Year's Day in Belgium.
        exec(clickhouse, "INSERT INTO ems.power_raw (ts, grid_power) VALUES ('2025-12-31 23:30:00', 6000)")
        assertEquals(listOf("2026-01-01", "0.1", "0"), firstRow(clickhouse, "Grid energy per day (kWh)"))
    }
}
