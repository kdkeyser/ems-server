package io.konektis.dashboards

import io.konektis.api
import io.konektis.WebFixture
import io.konektis.assertError
import io.konektis.assertWebFixtures
import io.konektis.config.ClickHouseConfig
import io.konektis.ocpp.freshTestDb
import io.konektis.users.Role
import io.konektis.users.TestAccounts
import io.konektis.users.configureUserApi
import io.konektis.users.testSecurity
import io.konektis.webSignIn
import io.ktor.client.HttpClient
import io.ktor.client.engine.mock.MockEngine
import io.ktor.client.engine.mock.respond
import io.ktor.client.request.header
import io.ktor.client.request.post
import io.ktor.client.statement.HttpResponse
import io.ktor.client.statement.bodyAsText
import io.ktor.http.HttpHeaders
import io.ktor.http.HttpMethod
import io.ktor.http.HttpStatusCode
import io.ktor.serialization.kotlinx.json.json
import io.ktor.server.application.install
import io.ktor.server.plugins.contentnegotiation.ContentNegotiation
import io.ktor.server.engine.embeddedServer
import io.ktor.server.netty.Netty
import io.ktor.server.testing.ApplicationTestBuilder
import io.ktor.server.testing.testApplication
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import kotlinx.serialization.json.*
import org.jetbrains.exposed.v1.core.eq
import org.jetbrains.exposed.v1.jdbc.selectAll
import org.jetbrains.exposed.v1.jdbc.transactions.transaction
import org.jetbrains.exposed.v1.jdbc.update
import java.net.Socket
import kotlin.test.*

class DashboardApiTest {
    private val db = freshTestDb()
    private val accounts = TestAccounts(db)

    private fun server(clickhouse: (sql: String) -> String = { "" }, test: suspend ApplicationTestBuilder.() -> Unit) = testApplication {
        application {
            install(ContentNegotiation) { json() }
            testSecurity(accounts)
            configureUserApi(accounts.users, accounts.sessions)
            configureDashboards(db, ClickHouseConfig(enabled = true), HttpClient(MockEngine { respond(clickhouse(it.url.parameters["query"]!!)) }))
        }
        test()
    }

    private suspend fun ApplicationTestBuilder.family() = webSignIn("family", "family-pw")
    private suspend fun ApplicationTestBuilder.admin() = webSignIn("admin", "secret")

    private val chart = """{"id":1,"title":"","wide":false,"period":null,"content":{"type":"heatmap","measurement":"solar","calculation":"average"}}"""
    private fun body(name: String = "Winter", shared: Boolean = false, charts: String = chart) =
        """{"name":"$name","shared":$shared,"period":{"type":"relative","range":"today"},"charts":[$charts]}"""

    private suspend fun HttpClient.create(body: String = body()): Int {
        val response = api(HttpMethod.Post, "/api/dashboards", body)
        assertEquals(HttpStatusCode.Created, response.status, response.bodyAsText())
        return response.json()["id"]!!.jsonPrimitive.int
    }
    private suspend fun HttpResponse.json() = Json.parseToJsonElement(bodyAsText()).jsonObject
    private suspend fun HttpClient.names() = Json.parseToJsonElement(api(HttpMethod.Get, "/api/dashboards").bodyAsText()).jsonArray
        .map { it.jsonObject.let { d -> "${d["name"]!!.jsonPrimitive.content} ${d["owner"]!!.jsonPrimitive.content} ${d["mine"]}" } }

    @Test fun `a query nobody waits for any more is stopped`() = runBlocking {
        val asked = CompletableDeferred<Unit>()
        val stopped = CompletableDeferred<Unit>()
        val slow = HttpClient(MockEngine {
            asked.complete(Unit)
            try { awaitCancellation() } finally { stopped.complete(Unit) }
        })
        val server = embeddedServer(Netty, port = 0, host = "127.0.0.1") {
            install(ContentNegotiation) { json() }
            testSecurity(accounts)
            configureDashboards(db, ClickHouseConfig(enabled = true), slow)
        }.start()
        try {
            val query = """{"content":{"type":"heatmap","measurement":"solar","calculation":"average"},"period":{"type":"relative","range":"today"}}"""
            Socket("127.0.0.1", server.engine.resolvedConnectors().single().port).use { browser ->
                browser.outputStream.write(listOf("POST /api/dashboards/query HTTP/1.1", "Host: ems:8080", "Origin: http://ems:8080",
                    "Cookie: ems_session=" + accounts.sessions.create(accounts.admin), "Content-Type: application/json",
                    "Content-Length: ${query.length}", "", query).joinToString("\r\n").toByteArray())
                withTimeout(5_000) { asked.await() }
                assertFalse(stopped.isCompleted)
            }
            withTimeout(5_000) { stopped.await() }
        } finally {
            server.stop(0, 0)
        }
    }

    private val someReadings = { sql: String ->
        if ("AS time" in sql) """{"time":"%d","v0":1500,"v1":2750.4,"house_missing":"0"}""".format(1768431600) else """{"day":4,"hour":0,"v0":1500}"""
    }

    @Test fun `the web app's tests answer with what is sent today`() = server(someReadings) {
        val me = family()
        val charts = """{"id":2,"title":"Sun and house","wide":true,"period":{"type":"fixed","from":"2026-12-01","to":"2026-12-31"},""" +
            """"content":{"type":"over_time","measurements":["solar","house"],"calculation":"energy","step":"auto","style":"bars","stacked":false}},$chart"""
        val id = me.create(body(shared = true, charts = charts))
        suspend fun query(content: String, period: String) =
            me.api(HttpMethod.Post, "/api/dashboards/query", """{"content":$content,"period":$period}""").also { assertEquals(HttpStatusCode.OK, it.status) }.bodyAsText()
        assertWebFixtures(
            "web/src/dashboards/test/wire.ts", "DashboardApiTest in the package dashboards",
            listOf("import type { Wire } from '../../wire';", "import type { ChartData, Dashboard, Summary } from '../types';"),
            listOf(
                WebFixture("list", "Summary[]", me.api(HttpMethod.Get, "/api/dashboards").bodyAsText()),
                WebFixture("dashboard", "Dashboard", me.api(HttpMethod.Get, "/api/dashboards/$id").bodyAsText()),
                // From midnight on 15 January 2026, a Thursday, for an hour and a half: the second hour is cut off.
                WebFixture("overTime", "ChartData", query(
                    """{"type":"over_time","measurements":["solar","house"],"calculation":"energy","step":"hour","style":"bars","stacked":false}""",
                    """{"type":"exact","from":1768431600,"to":1768437000}""",
                )),
                WebFixture("heatmap", "ChartData", query("""{"type":"heatmap","measurement":"solar","calculation":"average"}""", """{"type":"fixed","from":"2026-01-12","to":"2026-01-18"}""")),
            ),
        )
    }

    @Test fun `a dashboard is kept, whole`() = server {
        val me = family()
        val id = me.create()
        val saved = me.api(HttpMethod.Get, "/api/dashboards/$id").json()
        assertEquals(Json.parseToJsonElement(body()), JsonObject(saved.filterKeys { it in setOf("name", "shared", "period", "charts") }))
        assertEquals("$id 1 true family", listOf("id", "version", "mine", "owner").joinToString(" ") { saved[it]!!.jsonPrimitive.content })
        assertEquals(HttpStatusCode.OK, me.api(HttpMethod.Put, "/api/dashboards/$id?version=1", body("Summer", charts = "")).status)
        assertEquals("Summer 2", me.api(HttpMethod.Get, "/api/dashboards/$id").json().let { "${it["name"]!!.jsonPrimitive.content} ${it["version"]}" })
        assertEquals(HttpStatusCode.NoContent, me.api(HttpMethod.Delete, "/api/dashboards/$id").status)
        assertEquals(emptyList(), me.names())
        assertError(HttpStatusCode.NotFound, "dashboard_not_found", me.api(HttpMethod.Get, "/api/dashboards/$id"))
    }

    @Test fun `a private dashboard does not exist for others, not even for an admin`() = server {
        val id = family().create()
        val other = admin()
        assertEquals(emptyList(), other.names())
        for ((method, body) in listOf(HttpMethod.Get to null, HttpMethod.Put to body(), HttpMethod.Delete to null))
            assertError(HttpStatusCode.NotFound, "dashboard_not_found", other.api(method, "/api/dashboards/$id?version=1", body))
    }

    @Test fun `a shared dashboard can only be looked at`() = server {
        val me = family(); val other = admin()
        val id = me.create(body(shared = true))
        other.create(body("Alone"))
        assertEquals(listOf("Alone admin true", "Winter family false"), other.names())
        assertEquals("false", other.api(HttpMethod.Get, "/api/dashboards/$id").json()["mine"].toString())
        assertError(HttpStatusCode.Forbidden, "not_yours", other.api(HttpMethod.Put, "/api/dashboards/$id?version=1", body()))
        assertError(HttpStatusCode.Forbidden, "not_yours", other.api(HttpMethod.Delete, "/api/dashboards/$id"))
        assertEquals(listOf("Winter family true"), me.names())
    }

    @Test fun `an older version can't undo a newer one`() = server {
        val me = family(); val id = me.create()
        assertEquals(HttpStatusCode.OK, me.api(HttpMethod.Put, "/api/dashboards/$id?version=1", body("Laptop")).status)
        assertError(HttpStatusCode.Conflict, "dashboard_changed", me.api(HttpMethod.Put, "/api/dashboards/$id?version=1", body("Phone")))
        assertEquals(listOf("Laptop family true"), me.names())
        assertError(HttpStatusCode.UnprocessableEntity, "invalid_input", me.api(HttpMethod.Put, "/api/dashboards/$id", body()))
    }

    @Test fun `what can't be right is refused`() = server {
        val me = family()
        for ((code, body) in listOf("name_required" to body(" "), "invalid_input" to "{", "invalid_input" to body(charts = chart.replace("solar", "1; DROP TABLE x")), "too_many_charts" to body(charts = (1..13).joinToString { chart.replace("\"id\":1", "\"id\":$it") })))
            assertError(HttpStatusCode.UnprocessableEntity, code, me.api(HttpMethod.Post, "/api/dashboards", body))
        assertEquals(emptyList(), me.names())
        assertError(HttpStatusCode.NotFound, "dashboard_not_found", me.api(HttpMethod.Get, "/api/dashboards/x"))
        repeat(50) { me.create() }
        assertError(HttpStatusCode.Conflict, "too_many_dashboards", me.api(HttpMethod.Post, "/api/dashboards", body()))
    }

    @Test fun `the data of a chart that was not saved`() = server {
        val query = """{"content":{"type":"over_time","measurements":["solar"],"calculation":"average","step":"hour","style":"lines","stacked":false},"period":{"type":"fixed","from":"2026-12-26","to":"2026-12-26"}}"""
        val data = family().api(HttpMethod.Post, "/api/dashboards/query", query).json()
        assertEquals("over_time hour 24", "${data["type"]!!.jsonPrimitive.content} ${data["step"]!!.jsonPrimitive.content} ${data["times"]!!.jsonArray.size}")
        assertError(HttpStatusCode.UnprocessableEntity, "mixed_units", family().api(HttpMethod.Post, "/api/dashboards/query", query.replace("\"solar\"", "\"solar\",\"battery_level\"")))
    }

    @Test fun `nobody gets in without signing in, or from another site`() = server {
        for ((method, path) in listOf(HttpMethod.Get to "", HttpMethod.Post to "", HttpMethod.Get to "/1", HttpMethod.Put to "/1?version=1", HttpMethod.Delete to "/1", HttpMethod.Post to "/query"))
            assertError(HttpStatusCode.Unauthorized, "not_signed_in", client.api(method, "/api/dashboards$path", if (method == HttpMethod.Get) null else body()))
        val elsewhere = family().post("/api/dashboards") { header(HttpHeaders.Host, "ems:8080"); header(HttpHeaders.Origin, "http://evil.example") }
        assertError(HttpStatusCode.Forbidden, "wrong_origin", elsewhere)
    }

    @Test fun `dashboards of a removed user are gone, also from the database after a start`() {
        server {
            family().create(body(shared = true))
            accounts.users.remove(accounts.admin.id, accounts.family.id)
            assertEquals(emptyList(), admin().names())
        }
        fun stored() = transaction(db) { Dashboards.selectAll().count() }
        assertEquals(1, stored())
        DashboardStore(db).init()
        assertEquals(0, stored())
    }

    @Test fun `a dashboard this version can't read says so and can be removed`() = server {
        val me = family(); val id = me.create()
        transaction(db) { Dashboards.update({ Dashboards.id eq id }) { it[content] = """{"period":{"type":"from the future"}}""" } }
        assertEquals(listOf("Winter family true"), me.names())
        assertError(HttpStatusCode.InternalServerError, "unreadable", me.api(HttpMethod.Get, "/api/dashboards/$id"))
        assertEquals(HttpStatusCode.NoContent, me.api(HttpMethod.Delete, "/api/dashboards/$id").status)
    }
}
