package io.konektis

import io.konektis.cardata.CarDataConfig
import io.konektis.cardata.CarDataService
import io.konektis.cardata.SqlCarBatteryStore
import io.konektis.config.ClickHouseConfig
import io.konektis.config.ConfigService
import io.konektis.config.ConfigStore
import io.konektis.devices.World
import io.konektis.ems.EnergyManager
import io.konektis.ems.SurplusPriorityStrategy
import io.konektis.history.HistoryRepository
import io.konektis.logs.LogReader
import io.konektis.ocpp.OcppService
import io.konektis.ocpp.db.ChargePointStore
import io.konektis.ocpp.db.IdTagStore
import io.konektis.ocpp.db.SqlControlStore
import io.konektis.ocpp.db.TransactionStore
import io.konektis.ocpp.freshTestDb
import io.konektis.users.TestAccounts
import io.ktor.server.auth.AuthenticationRouteSelector
import io.ktor.server.routing.RoutingNode
import io.ktor.server.routing.getAllRoutes
import io.ktor.server.routing.routing
import io.ktor.server.testing.testApplication
import io.mockk.mockk
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.flowOf
import kotlin.test.Test
import kotlin.test.assertEquals

/**
 * Every address of the real server needs a sign-in, except the ones listed here on purpose. RolesTest
 * checks what each role may do on the routes it lists; this finds the route that nobody listed.
 * The dashboards are added next to `module`, and checked by their own DashboardRoutesTest.
 */
class OpenRoutesTest {
    /** Without the `(method:GET)` and other parts that are no part of the address. */
    private val open = setOf(
        // The phone app: /ws asks for a login in its first message, /status-ws is read-only on purpose.
        "/ws", "/status-ws",
        // Chargers dial in without a password; an admin accepts each one before it may do anything.
        "/ocpp/{chargePointId}", "/ocpp/1.6/{chargePointId}",
        "/api/login",
        // The web app's pages hold no data: they include the login page, and ask the API for everything.
        "/", "/energy", "/dashboards", "/login", "/users", "/account", "/charger", "/configuration", "/logs",
        "/status", "/ocpp-ui", "/config-ui",
        "/assets/{...}",
    )

    @Test fun `every route needs a sign-in, or is open on purpose`() = testApplication {
        lateinit var routes: List<RoutingNode>
        application {
            val db = freshTestDb()
            val accounts = TestAccounts(db)
            val config = webTestConfig()
            val configService = ConfigService(config, ConfigStore(db).also { it.init() }).also { it.resolve() }
            val ocpp = OcppService(ChargePointStore(db), IdTagStore(db), TransactionStore(db), config.ocpp).also { it.initStores() }
            val energyManager = EnergyManager(
                World(mockk(relaxed = true), null, emptyMap(), null, null), config, SurplusPriorityStrategy(), SqlControlStore(db),
            )
            val car = CarDataService(flowOf(CarDataConfig()), SqlCarBatteryStore(db), { _, _ -> io.konektis.cardata.CarConnection { awaitCancellation() } })
            module(
                energyManager, MutableStateFlow(null), ocpp, HistoryRepository(ClickHouseConfig(), mockk()), ClickHouseConfig(),
                configService, accounts.users, accounts.sessions, car, LogReader(ClickHouseConfig(), mockk()),
            )
            routes = routing {}.getAllRoutes()
        }
        startApplication()

        val unprotected = routes.addressesWithoutSignIn()
        assertEquals(open, unprotected, "open without being listed: ${unprotected - open}; listed but gone or protected: ${open - unprotected}")
    }
}

/** The addresses among [this] that answer without a sign-in, without `(method:GET)` and other parts that are no address. */
fun List<RoutingNode>.addressesWithoutSignIn(): Set<String> =
    filterNot { route -> generateSequence(route) { it.parent }.any { it.selector is AuthenticationRouteSelector } }
        .map { route -> route.toString().split("/").filterNot { it.startsWith("(") || "Selector@" in it }.joinToString("/").ifEmpty { "/" } }
        .toSet()
