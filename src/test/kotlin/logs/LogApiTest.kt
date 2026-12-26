package io.konektis.logs

import io.konektis.WebFixture
import io.konektis.api
import io.konektis.assertError
import io.konektis.assertWebFixtures
import io.konektis.config.ClickHouseConfig
import io.konektis.users.TestAccounts
import io.konektis.users.configureUserApi
import io.konektis.users.testSecurity
import io.konektis.webSignIn
import io.ktor.client.HttpClient
import io.ktor.client.engine.mock.MockEngine
import io.ktor.client.engine.mock.respond
import io.ktor.client.statement.bodyAsText
import io.ktor.http.HttpHeaders
import io.ktor.http.HttpMethod
import io.ktor.http.HttpStatusCode
import io.ktor.serialization.kotlinx.json.json
import io.ktor.server.application.install
import io.ktor.server.plugins.contentnegotiation.ContentNegotiation
import io.ktor.server.testing.testApplication
import kotlin.test.Test
import kotlin.test.assertContains
import kotlin.test.assertEquals

class LogApiTest {
    private val asked = mutableListOf<Map<String, String?>>()
    private val rows = """{"at":"1798320664000002","level":"ERROR","part":"io.konektis.ControlLoop","message":"A control cycle failed","details":"java.io.IOException: no answer\n\tat x"}
{"at":"1798320664000001","level":"INFO","part":"io.konektis.Main","message":"EMS server starting","details":""}
"""

    private fun server(
        enabled: Boolean = true, status: HttpStatusCode = HttpStatusCode.OK, body: String = rows,
        user: Pair<String, String> = "admin" to "secret", test: suspend (HttpClient) -> Unit,
    ) = testApplication {
        val accounts = TestAccounts()
        val config = ClickHouseConfig(enabled = enabled)
        val http = HttpClient(MockEngine { request ->
            asked += request.url.parameters.names().associateWith { request.url.parameters[it] }
            respond(body, status)
        })
        application {
            install(ContentNegotiation) { json() }
            testSecurity(accounts)
            configureUserApi(accounts.users, accounts.sessions)
            configureLogApi(config, LogReader(config, http))
        }
        test(webSignIn(user.first, user.second))
    }

    private suspend fun HttpClient.get(path: String) = api(HttpMethod.Get, path)

    @Test fun `an admin sees the log, and the web app's tests answer with what is sent`() {
        var page = ""
        var parts = ""
        server { web -> page = web.get("/api/logs?level=INFO").bodyAsText() }
        server(body = """{"part":"io.konektis.ControlLoop"}""" + "\n" + """{"part":"io.konektis.Main"}""") { web -> parts = web.get("/api/logs/parts").bodyAsText() }
        assertWebFixtures(
            "web/src/test/logsWire.ts", "LogApiTest", listOf("import type { LogPage } from '../api';", "import type { Wire } from '../wire';"),
            listOf(WebFixture("logPage", "LogPage", page), WebFixture("logParts", "string[]", parts)),
        )
    }

    @Test fun `the choices reach the database`() = server { web ->
        web.get("/api/logs?level=WARN&from=5&until=9&part=io.konektis.Main&search=a%5Cb%09c")
        val (sql, part, search) = asked.single().let { Triple(it["query"]!!, it["param_part"], it["param_search"]) }
        for (condition in listOf("level IN ('WARN','ERROR')", "toInt64(5)", "toInt64(9)", "{part:String}", "{search:String}")) assertContains(sql, condition)
        assertEquals("io.konektis.Main", part)
        assertEquals("a\\\\b\\tc", search, "as ClickHouse wants it")
    }

    @Test fun `a download is a text file with the oldest line first, in the time at home`() = server { web ->
        val response = web.get("/api/logs/download?level=DEBUG")
        assertContains(response.headers[HttpHeaders.ContentDisposition]!!, "attachment; filename=ems-log-")
        assertContains(response.headers[HttpHeaders.ContentType]!!, "text/plain")
        assertEquals(
            "2026-12-26 22:31:04.000 INFO  io.konektis.Main: EMS server starting\n" +
                "2026-12-26 22:31:04.000 ERROR io.konektis.ControlLoop: A control cycle failed\njava.io.IOException: no answer\n\tat x\n",
            response.bodyAsText(),
        )
    }

    @Test fun `only for admins`() {
        for (path in listOf("/api/logs?level=INFO", "/api/logs/parts", "/api/logs/download?level=INFO"))
            server(user = "family" to "family-pw") { web -> assertError(HttpStatusCode.Forbidden, "forbidden", web.get(path)) }
        assertEquals(emptyList(), asked)
    }

    @Test fun `refuses what it can't read`() = server { web ->
        for (query in listOf("", "level=LOUD", "level=INFO&from=yesterday", "level=INFO&until=-1", "level=INFO&search=${"x".repeat(201)}"))
            assertError(HttpStatusCode.UnprocessableEntity, "invalid_input", web.get("/api/logs?$query"))
    }

    @Test fun `says why there is no log`() {
        server(enabled = false) { web -> assertError(HttpStatusCode.ServiceUnavailable, "logs_off", web.get("/api/logs?level=INFO")) }
        server(status = HttpStatusCode.InternalServerError) { web ->
            assertError(HttpStatusCode.BadGateway, "logs_unavailable", web.get("/api/logs?level=INFO"))
        }
    }
}
