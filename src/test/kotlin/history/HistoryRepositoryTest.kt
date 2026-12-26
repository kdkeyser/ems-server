package io.konektis.history

import io.konektis.config.ClickHouseConfig
import io.ktor.client.HttpClient
import io.ktor.client.engine.mock.MockEngine
import io.ktor.client.engine.mock.respond
import io.ktor.http.HttpHeaders
import io.ktor.http.HttpStatusCode
import kotlinx.coroutines.test.runTest
import java.time.LocalDate
import kotlin.test.*

class HistoryRepositoryTest {
    private val day = LocalDate.parse("2026-12-26")
    private val asked = mutableListOf<Pair<String?, String?>>()

    private fun repo(body: String, status: HttpStatusCode = HttpStatusCode.OK) =
        HistoryRepository(ClickHouseConfig(enabled = true, user = "ems", password = "s3cret"), HttpClient(MockEngine { req ->
            asked += req.url.parameters["query"] to req.headers[HttpHeaders.Authorization]
            respond(body, status)
        }))

    @Test fun `asks ClickHouse with the SQL and the configured login`() = runTest {
        val power = repo("""{"time":1798239900,"grid_power":-1200.4}""").power(day)
        assertEquals(listOf(null, -1200, null), power.points.take(3).map { it.gridPower })
        val (sql, login) = asked.single()
        assertEquals(buildDayPowerSql("ems", HistoryPeriod.DAY.spanAround(day)), sql)
        assertEquals("Basic " + java.util.Base64.getEncoder().encodeToString("ems:s3cret".toByteArray()), login)
    }

    @Test fun `an error of ClickHouse, a row it shouldn't send and no answer at all are the same failure`() = runTest {
        assertFailsWith<HistoryQueryException> { repo("Code: 60. Unknown table", HttpStatusCode.InternalServerError).power(day) }
        assertFailsWith<HistoryQueryException> { repo("""{"time":"soon"}""").power(day) }
        assertFailsWith<HistoryQueryException> { repo("""{"solar":1}""").energy(HistoryPeriod.DAY, day) }
        val down = HistoryRepository(ClickHouseConfig(enabled = true), HttpClient(MockEngine { throw java.io.IOException("down") }))
        assertFailsWith<HistoryQueryException> { down.energy(HistoryPeriod.DAY, day) }
    }
}
