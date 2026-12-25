package io.konektis.users

import io.konektis.ChargerControl
import io.konektis.ChargerMode
import io.konektis.config.*
import io.konektis.configureStatusPage
import io.konektis.ems.EnergyManager
import io.konektis.ems.SurplusPriorityStrategy
import io.konektis.history.HistoryRepository
import io.konektis.history.configureHistoryAuthenticated
import io.konektis.ocpp.*
import io.konektis.ocpp.db.*
import io.ktor.client.request.*
import io.ktor.client.statement.*
import io.ktor.http.*
import io.ktor.serialization.kotlinx.json.json
import io.ktor.server.application.install
import io.ktor.server.plugins.contentnegotiation.ContentNegotiation
import io.ktor.server.testing.ApplicationTestBuilder
import io.ktor.server.testing.testApplication
import io.ktor.server.websocket.WebSockets
import io.mockk.mockk
import kotlinx.coroutines.flow.emptyFlow
import kotlin.test.*

/** The roles table of the design, over HTTP: every row for an admin, a normal user and nobody. */
class RolesTest {
    private val db = freshTestDb()
    private val ocpp = OcppService(
        ChargePointStore(db), IdTagStore(db), TransactionStore(db), OcppConfig(true, 300, 60, autoProbeOnBoot = false),
    ).also { it.initStores() }
    private val energyManager = EnergyManager(
        io.konektis.devices.World(mockk(relaxed = true), null, emptyMap(), null, null),
        mockk(relaxed = true), SurplusPriorityStrategy(), SqlChargerControlStore(db),
    )
    private val fileConfig = Config(
        grid = Grid(GridMeterType.P1HomeWizard, "192.168.1.1"),
        devices = Devices(),
        ocpp = OcppConfig(true, 300, 60),
        websocket = WebSocketConfig("yaml-user", "yaml-password"),
        clickhouse = ClickHouseConfig(password = "ch-password"),
        configSource = ConfigSource.database,
    )
    private val config = ConfigService(fileConfig, ConfigStore(db).also { it.init() }).also { it.resolve() }

    private fun server(test: suspend ApplicationTestBuilder.() -> Unit) = testApplication {
        application {
            install(ContentNegotiation) { json() }
            install(WebSockets)
            testSecurity(TestAccounts(db))
            configureStatusPage(emptyFlow())
            configureHistoryAuthenticated(ClickHouseConfig(enabled = false), HistoryRepository(ClickHouseConfig(), mockk()))
            configureOcppWebUi(ocpp, energyManager)
            configureConfigApi(config)
        }
        test()
    }

    private suspend fun ApplicationTestBuilder.call(
        method: HttpMethod, path: String, body: String?, login: Pair<String, String>?,
    ): HttpResponse = client.request(path) {
        this.method = method
        login?.let { basicAuth(it.first, it.second) }
        body?.let { contentType(ContentType.Application.Json); setBody(it) }
    }

    private val admin = "admin" to "secret"
    private val family = "family" to "family-pw"

    private class Endpoint(val method: HttpMethod, val path: String, val body: String? = null)

    private val everyone = listOf(
        Endpoint(HttpMethod.Get, "/status"),
        Endpoint(HttpMethod.Get, "/history"),
        Endpoint(HttpMethod.Get, "/ocpp-ui"),
        Endpoint(HttpMethod.Get, "/ocpp-ui/api/state"),
        Endpoint(HttpMethod.Get, "/ocpp-ui/api/chargepoints"),
        Endpoint(HttpMethod.Get, "/ocpp-ui/api/transactions"),
        Endpoint(HttpMethod.Get, "/ocpp-ui/api/chargepoints/CP1/charger-control"),
        Endpoint(HttpMethod.Post, "/ocpp-ui/api/chargepoints/CP1/charger-control", """{"mode":"SOLAR","fixedAmps":16,"charging":true}"""),
        Endpoint(HttpMethod.Post, "/ocpp-ui/api/chargepoints/CP1/start", "{}"),
        Endpoint(HttpMethod.Post, "/ocpp-ui/api/chargepoints/CP1/stop", "{}"),
        Endpoint(HttpMethod.Post, "/ocpp-ui/api/chargepoints/CP1/set-current", """{"amps":10.0}"""),
    )
    private val adminsOnly = listOf(
        Endpoint(HttpMethod.Post, "/ocpp-ui/api/chargepoints/CP1/reset", "{}"),
        Endpoint(HttpMethod.Post, "/ocpp-ui/api/chargepoints/CP1/clear-profile", "{}"),
        Endpoint(HttpMethod.Post, "/ocpp-ui/api/chargepoints/CP1/accepted", """{"accepted":true}"""),
        Endpoint(HttpMethod.Get, "/ocpp-ui/api/idtags"),
        Endpoint(HttpMethod.Post, "/ocpp-ui/api/idtags", """{"idTag":"NEW","status":"Accepted"}"""),
        Endpoint(HttpMethod.Delete, "/ocpp-ui/api/idtags/KEEP"),
        Endpoint(HttpMethod.Get, "/config-ui"),
        Endpoint(HttpMethod.Get, "/api/config"),
        Endpoint(HttpMethod.Get, "/api/config/schema"),
        Endpoint(HttpMethod.Get, "/api/config/grid"),
        Endpoint(HttpMethod.Get, "/api/config/settings"),
        Endpoint(HttpMethod.Get, "/api/config/devices"),
        Endpoint(HttpMethod.Get, "/api/config/devices/solar"),
        Endpoint(HttpMethod.Put, "/api/config/grid", """{"type":"P1HomeWizard","host":"6.6.6.6"}"""),
        Endpoint(HttpMethod.Delete, "/api/config/devices/solar/Roof"),
    )

    @Test fun `nobody gets in without signing in`() = server {
        for (e in everyone + adminsOnly)
            assertEquals(HttpStatusCode.Unauthorized, call(e.method, e.path, e.body, null).status, "${e.method} ${e.path}")
    }

    @Test fun `everyday endpoints work for both roles`() = server {
        for (login in listOf(admin, family)) for (e in everyone) {
            val status = call(e.method, e.path, e.body, login).status
            // 503: history answers, but ClickHouse is off in this test.
            assertTrue(status == HttpStatusCode.OK || e.path == "/history" && status == HttpStatusCode.ServiceUnavailable,
                "${login.first}: ${e.method} ${e.path} -> $status")
        }
    }

    @Test fun `setup endpoints refuse a normal user and change nothing`() = server {
        startApplication()
        ocpp.putIdTag("KEEP", "Accepted")
        for (e in adminsOnly)
            assertEquals(HttpStatusCode.Forbidden, call(e.method, e.path, e.body, family).status, "${e.method} ${e.path}")
        assertEquals(setOf("KEEP"), ocpp.listIdTags().map { it.idTag }.toSet() - OcppService.EMS_ID_TAG)
        assertEquals("192.168.1.1", config.current().grid.host)
    }

    @Test fun `setup endpoints let an admin through`() = server {
        for (e in adminsOnly) {
            val status = call(e.method, e.path, e.body, admin).status
            // 502: no charger is connected to act on the command.
            assertTrue(status == HttpStatusCode.OK || status == HttpStatusCode.BadGateway, "${e.method} ${e.path} -> $status")
        }
    }

    @Test fun `a normal user starts and stops charging`() = server {
        startApplication()
        call(HttpMethod.Post, "/ocpp-ui/api/chargepoints/CP1/stop", "{}", family)
        assertFalse(energyManager.chargerControlFlow.value.charging)
        call(HttpMethod.Post, "/ocpp-ui/api/chargepoints/CP1/start", "{}", family)
        assertTrue(energyManager.chargerControlFlow.value.charging)
        call(HttpMethod.Post, "/ocpp-ui/api/chargepoints/CP1/set-current", """{"amps":10.0}""", family)
        assertEquals(ChargerControl(ChargerMode.FIXED, 10, true), energyManager.chargerControlFlow.value)
    }

    @Test fun `only an admin sees which charge card a session used`() = server {
        TransactionStore(db).record(1, "CP1", 1, "CARD-123", 0, 500, 0, 1, null)
        assertContains(call(HttpMethod.Get, "/ocpp-ui/api/transactions", null, admin).bodyAsText(), "CARD-123")
        val seen = call(HttpMethod.Get, "/ocpp-ui/api/transactions", null, family).bodyAsText()
        assertFalse("CARD-123" in seen)
        assertContains(seen, """"meterStop":500""")
    }

    @Test fun `config responses hold no passwords and can be saved back`() = server {
        val shown = call(HttpMethod.Get, "/api/config", null, admin).bodyAsText()
        assertFalse("yaml-password" in shown || "ch-password" in shown || "websocket" in shown || "\"password\"" in shown, shown)

        val document = kotlinx.serialization.json.Json.parseToJsonElement(shown)
            .let { it as kotlinx.serialization.json.JsonObject }["config"].toString()
        val saved = call(HttpMethod.Put, "/api/config", document.replace("192.168.1.1", "10.0.0.9"), admin)
        assertEquals(HttpStatusCode.OK, saved.status)
        assertFalse("yaml-password" in saved.bodyAsText() || "ch-password" in saved.bodyAsText())
        assertEquals("10.0.0.9", config.current().grid.host)
        assertEquals("yaml-password", config.current().websocket.password)
        assertEquals("ch-password", config.current().clickhouse.password)
    }
}
