package io.konektis.history

import io.konektis.api
import io.konektis.assertError
import io.konektis.config.ClickHouseConfig
import io.konektis.users.TestAccounts
import io.konektis.users.configureUserApi
import io.konektis.users.testSecurity
import io.konektis.webSignIn
import io.ktor.client.HttpClient
import io.ktor.client.engine.mock.MockEngine
import io.ktor.client.engine.mock.respond
import io.ktor.client.statement.bodyAsText
import io.ktor.http.HttpMethod
import io.ktor.http.HttpStatusCode
import io.ktor.serialization.kotlinx.json.json
import io.ktor.server.application.install
import io.ktor.server.plugins.contentnegotiation.ContentNegotiation
import io.ktor.server.testing.ApplicationTestBuilder
import io.ktor.server.testing.testApplication
import kotlin.test.*

class HistoryApiTest {
    private fun server(
        enabled: Boolean = true, status: HttpStatusCode = HttpStatusCode.OK, body: String = "",
        test: suspend ApplicationTestBuilder.(HttpClient) -> Unit,
    ) = testApplication {
        val accounts = TestAccounts()
        val config = ClickHouseConfig(enabled = enabled)
        application {
            install(ContentNegotiation) { json() }
            testSecurity(accounts)
            configureUserApi(accounts.users, accounts.sessions)
            configureHistoryApi(config, HistoryRepository(config, HttpClient(MockEngine { respond(body, status) })))
        }
        test(webSignIn("family", "family-pw"))
    }

    private suspend fun HttpClient.get(path: String) = api(HttpMethod.Get, path)

    @Test fun `a normal user sees the energy of a period`() = server(body = """{"date":"2026-12-26","solar":1500}""") { web ->
        val response = web.get("/api/history/energy?period=day&date=2026-12-26")
        assertEquals(HttpStatusCode.OK, response.status)
        assertEquals(
            """{"bars":[{"date":"2026-12-26","solarWh":1500,"gridImportWh":null,"gridExportWh":null,"chargerWh":null,"heatpumpWh":null,"batteryChargedWh":null,"batteryDischargedWh":null,"houseWh":null,"houseMissingMinutes":0}]}""",
            response.bodyAsText(),
        )
    }

    @Test fun `a normal user sees the power during a day`() =
        server(body = """{"time":1798239600,"grid_power":-1200.4,"battery_charge":50}""") { web ->
            val text = web.get("/api/history/power?date=2026-12-26").bodyAsText()
            assertContains(text, """{"from":1798239600,"to":1798326000,"points":[{"ts":1798239600,"gridPower":-1200,"solarPower":null,""")
        }

    @Test fun `nobody sees it without signing in`() = server {
        assertError(HttpStatusCode.Unauthorized, "not_signed_in", client.api(HttpMethod.Get, "/api/history/power?date=2026-12-26"))
        assertError(HttpStatusCode.Unauthorized, "not_signed_in", client.api(HttpMethod.Get, "/api/history/energy?period=day&date=2026-12-26"))
    }

    @Test fun `refuses what is not a period or a date`() = server { web ->
        for (query in listOf("period=decade&date=2026-12-26", "date=2026-12-26", "period=day", "period=day&date=26/12/2026", "period=day&date=0001-01-01", "period=day&date=%2B99999-01-01"))
            assertError(HttpStatusCode.UnprocessableEntity, "invalid_input", web.get("/api/history/energy?$query"))
        assertError(HttpStatusCode.UnprocessableEntity, "invalid_input", web.get("/api/history/power"))
    }

    @Test fun `says so when no history is kept`() = server(enabled = false) { web ->
        assertError(HttpStatusCode.ServiceUnavailable, "history_off", web.get("/api/history/power?date=2026-12-26"))
        assertError(HttpStatusCode.ServiceUnavailable, "history_off", web.get("/api/history/energy?period=day&date=2026-12-26"))
    }

    @Test fun `says so when the database does not answer`() = server(status = HttpStatusCode.InternalServerError) { web ->
        assertError(HttpStatusCode.BadGateway, "history_unavailable", web.get("/api/history/power?date=2026-12-26"))
    }

    @Test fun `says the same when the database sends what it shouldn't`() = server(body = """{"time":"soon"}""") { web ->
        assertError(HttpStatusCode.BadGateway, "history_unavailable", web.get("/api/history/power?date=2026-12-26"))
        assertError(HttpStatusCode.BadGateway, "history_unavailable", web.get("/api/history/energy?period=day&date=2026-12-26"))
    }
}
