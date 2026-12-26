package io.konektis.users

import io.konektis.ManagerMode
import io.konektis.api
import io.konektis.config.*
import io.konektis.configureControlApi
import io.konektis.ems.EnergyManager
import io.konektis.ems.SurplusPriorityStrategy
import io.konektis.history.HistoryRepository
import io.konektis.history.configureHistoryAuthenticated
import io.konektis.ocpp.*
import io.konektis.ocpp.db.*
import io.konektis.webSignIn
import io.konektis.webTestConfig
import io.ktor.client.statement.*
import io.ktor.http.*
import io.ktor.serialization.kotlinx.json.json
import io.ktor.server.application.install
import io.ktor.server.plugins.contentnegotiation.ContentNegotiation
import io.ktor.server.testing.ApplicationTestBuilder
import io.ktor.server.testing.testApplication
import io.ktor.server.websocket.WebSockets
import io.mockk.mockk
import kotlin.test.*

/** The roles table of the design, over HTTP: every row for an admin, a normal user and nobody. */
class RolesTest {
    private val db = freshTestDb()
    private val ocpp = OcppService(
        ChargePointStore(db), IdTagStore(db), TransactionStore(db), OcppConfig(true, 300, 60, autoProbeOnBoot = false),
    ).also { it.initStores() }
    private val energyManager = EnergyManager(
        io.konektis.devices.World(mockk(relaxed = true), null, emptyMap(), null, null),
        webTestConfig(), SurplusPriorityStrategy(), SqlChargerControlStore(db),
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
            val accounts = TestAccounts(db)
            testSecurity(accounts)
            configureUserApi(accounts.users, accounts.sessions)
            configureHistoryAuthenticated(ClickHouseConfig(enabled = false), HistoryRepository(ClickHouseConfig(), mockk()))
            configureControlApi(energyManager)
            configureChargerSetupApi(ocpp)
            configureConfigApi(config)
        }
        test()
    }

    private suspend fun ApplicationTestBuilder.call(
        method: HttpMethod, path: String, body: String?, login: Pair<String, String>?,
    ): HttpResponse = (login?.let { webSignIn(it.first, it.second) } ?: client).api(method, path, body)

    private val admin = "admin" to "secret"
    private val family = "family" to "family-pw"

    private class Endpoint(val method: HttpMethod, val path: String, val body: String? = null)

    private val everyone = listOf(
        Endpoint(HttpMethod.Get, "/history"),
        Endpoint(HttpMethod.Get, "/api/me"),
        Endpoint(HttpMethod.Put, "/api/charging", """{"mode":"SOLAR","fixedAmps":16,"charging":true}"""),
        Endpoint(HttpMethod.Put, "/api/charging", """{"mode":"FIXED","fixedAmps":10,"charging":false}"""),
    )
    private val adminsOnly = listOf(
        Endpoint(HttpMethod.Put, "/api/mode", """{"mode":"MANUAL"}"""),
        Endpoint(HttpMethod.Get, "/api/chargers"),
        Endpoint(HttpMethod.Put, "/api/chargers/CP1/accepted", """{"accepted":true}"""),
        Endpoint(HttpMethod.Post, "/api/chargers/CP1/reset"),
        Endpoint(HttpMethod.Post, "/api/chargers/CP1/clear-profiles"),
        Endpoint(HttpMethod.Get, "/api/idtags"),
        Endpoint(HttpMethod.Put, "/api/idtags/NEW"),
        Endpoint(HttpMethod.Delete, "/api/idtags/KEEP"),
        Endpoint(HttpMethod.Get, "/api/sessions"),
        Endpoint(HttpMethod.Get, "/config-ui"),
        Endpoint(HttpMethod.Get, "/api/config"),
        Endpoint(HttpMethod.Get, "/api/config/schema"),
        Endpoint(HttpMethod.Get, "/api/config/grid"),
        Endpoint(HttpMethod.Get, "/api/config/car-state"),
        Endpoint(HttpMethod.Post, "/api/config/car-state/retry"),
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
            assertTrue(status.isSuccess() || e.path == "/history" && status == HttpStatusCode.ServiceUnavailable,
                "${login.first}: ${e.method} ${e.path} -> $status")
        }
    }

    @Test fun `setup endpoints refuse a normal user and change nothing`() = server {
        startApplication()
        ocpp.putIdTag("KEEP", AuthorizationStatus.Accepted)
        ChargePointStore(db).recordBoot("CP1", "Acme", "X1", null)
        for (e in adminsOnly)
            assertEquals(HttpStatusCode.Forbidden, call(e.method, e.path, e.body, family).status, "${e.method} ${e.path}")
        assertEquals(ManagerMode.AUTO, energyManager.modeFlow.value)
        assertFalse(ocpp.listChargePoints().single().accepted)
        assertEquals(setOf("KEEP"), ocpp.listIdTags().map { it.idTag }.toSet() - OcppService.EMS_ID_TAG)
        assertEquals("192.168.1.1", config.current().grid.host)
    }

    @Test fun `setup endpoints let an admin through`() = server {
        startApplication()
        ChargePointStore(db).recordBoot("CP1", "Acme", "X1", null)
        for (e in adminsOnly) {
            val status = call(e.method, e.path, e.body, admin).status
            // 502: no charger is connected to act on the command.
            assertTrue(status.isSuccess() || status == HttpStatusCode.BadGateway, "${e.method} ${e.path} -> $status")
        }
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
