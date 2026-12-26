package io.konektis.history

import kotlin.test.*

class HistorySqlTest {
    @Test fun parsesNewlineDelimitedRows() {
        val body = """
            {"time":1749456000,"grid_power":-1200,"solar_power":-3400,"charger_power":1100,"heatpump_power":800,"battery_power":-1300,"battery_charge":72}
            {"time":1749456005,"grid_power":-1100,"solar_power":-3300,"charger_power":1100,"heatpump_power":810,"battery_power":-1200,"battery_charge":72}
        """.trimIndent()
        val points = parsePowerPoints(body)
        assertEquals(2, points.size)
        assertEquals(1749456000L, points[0].ts)
        assertEquals(-1200, points[0].gridPower)
        assertEquals(72, points[1].batteryCharge)
    }

    @Test fun parseHandlesNullsAndBlankLines() {
        val body = "{\"time\":1749456000,\"grid_power\":null,\"solar_power\":0,\"charger_power\":0,\"heatpump_power\":0,\"battery_power\":0,\"battery_charge\":50}\n\n"
        val points = parsePowerPoints(body)
        assertEquals(1, points.size)
        assertNull(points[0].gridPower)
        assertEquals(0, points[0].solarPower)
    }

    @Test fun `the time is read whole, also as text and beyond 2038`() {
        assertEquals(listOf(1798239600L, 4102444800L), parsePowerPoints("{\"time\":\"1798239600\"}\n{\"time\":4102444800}").map { it.ts })
    }

    @Test fun `a row that can't be read is a failing database, not a crash`() {
        for (body in listOf("""{"grid_power":5}""", """{"time":null}""", """{"time":"soon"}""", """{"time":1798239600,"grid_power":"much"}""", """{"time":1798239600,"grid_power":[1]}""", "Code: 241. DB::Exception", "[1]"))
            assertFailsWith<HistoryQueryException>(body) { parsePowerPoints(body) }
        assertFailsWith<HistoryQueryException> { parseEnergy("""{"solar":5}""", HistoryPeriod.DAY, HistoryPeriod.DAY.spanAround(java.time.LocalDate.parse("2026-12-26"))) }
    }

    @Test fun parseEmptyBodyReturnsEmpty() {
        assertTrue(parsePowerPoints("").isEmpty())
        assertTrue(parsePowerPoints("   \n  ").isEmpty())
    }

    @Test fun insertValuesFormatsTimestampAndNulls() {
        val rows = listOf(
            TimestampedEmsState(
                java.time.Instant.ofEpochSecond(1749456000),
                io.konektis.ems.emsStateOf(
                    gridPower = -1200, gridVoltage = 230, chargerPower = 1100,
                    heatpumpPower = 800, solarPower = -3400, batteryPower = -1300,
                    batteryCharge = 72,
                ),
            ),
            TimestampedEmsState(
                java.time.Instant.ofEpochSecond(1749456005),
                io.konektis.ems.emsStateOf(
                    gridPower = null, gridVoltage = null, chargerPower = null,
                    heatpumpPower = null, solarPower = null, batteryPower = null,
                    batteryCharge = null,
                ),
            ),
        )
        val sql = buildInsertSql("ems", rows)
        assertTrue(sql.startsWith("INSERT INTO ems.power_raw"), sql)
        assertTrue(sql.contains("FORMAT Values"), sql)
        // First row: epoch wrapped in toDateTime, columns in schema order, NULL spelled out.
        assertTrue(sql.contains("(toDateTime(1749456000),-1200,-3400,1100,800,-1300,72)"), sql)
        assertTrue(sql.contains("(toDateTime(1749456005),NULL,NULL,NULL,NULL,NULL,NULL)"), sql)
    }

    @Test fun insertValuesEmptyRowsIsBlank() {
        assertTrue(buildInsertSql("ems", emptyList()).isEmpty())
    }
}
