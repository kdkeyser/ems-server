package io.konektis

import io.konektis.devices.Watt
import io.konektis.devices.Ampere
import io.konektis.config.*
import io.konektis.devices.World
import io.konektis.ems.EnergyManager
import io.konektis.ems.FakeControlStore
import io.konektis.ems.SurplusPriorityStrategy
import io.konektis.users.TestAccounts
import io.konektis.users.configureUserApi
import io.konektis.users.testSecurity
import io.ktor.client.HttpClient
import io.ktor.client.plugins.websocket.DefaultClientWebSocketSession
import io.ktor.client.plugins.websocket.WebSockets as ClientWebSockets
import io.ktor.client.plugins.websocket.webSocket
import io.ktor.client.request.*
import io.ktor.http.*
import io.ktor.serialization.kotlinx.json.json
import io.ktor.server.application.install
import io.ktor.server.engine.embeddedServer
import io.ktor.server.netty.Netty
import io.ktor.server.plugins.contentnegotiation.ContentNegotiation
import io.ktor.server.testing.ApplicationTestBuilder
import io.ktor.server.testing.testApplication
import io.ktor.server.websocket.WebSockets
import io.ktor.websocket.*
import io.mockk.every
import io.mockk.mockk
import io.mockk.spyk
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import kotlinx.serialization.json.*
import java.net.Socket
import java.net.SocketTimeoutException
import java.util.Base64
import java.util.concurrent.atomic.AtomicInteger
import kotlin.test.*
import kotlin.time.Duration
import kotlin.time.Duration.Companion.milliseconds
import kotlin.time.Duration.Companion.minutes

class LiveFeedTest {
    private var now = System.currentTimeMillis()
    private val accounts = TestAccounts(now = { now })
    private val status = MutableStateFlow<StatusState?>(null)
    private val energyManager = EnergyManager(
        World(mockk(relaxed = true), null, emptyMap(), null, null), webTestConfig(), SurplusPriorityStrategy(), FakeControlStore(),
    )

    private fun server(
        resendAfter: Duration = 10.minutes, checkSessionEvery: Duration = 10.minutes, test: suspend ApplicationTestBuilder.() -> Unit,
    ) = testApplication {
        application {
            install(ContentNegotiation) { json() }
            install(WebSockets)
            testSecurity(accounts)
            configureUserApi(accounts.users, accounts.sessions)
            configureLiveFeed(energyManager, status, accounts.users, accounts.sessions, resendAfter, checkSessionEvery)
        }
        test()
    }

    private suspend fun HttpClient.live(origin: String? = "http://ems:8080", block: suspend DefaultClientWebSocketSession.() -> Unit) =
        webSocket("/api/live", request = {
            header(HttpHeaders.Host, "ems:8080")
            origin?.let { header(HttpHeaders.Origin, it) }
        }) { withTimeout(5_000) { block() } }

    private suspend fun DefaultClientWebSocketSession.next(): JsonObject =
        Json.parseToJsonElement((incoming.receive() as Frame.Text).readText()).jsonObject

    private suspend fun DefaultClientWebSocketSession.awaitState(what: (JsonObject) -> Boolean) {
        while (!what(next())) {}
    }

    private suspend fun DefaultClientWebSocketSession.assertRefused() {
        for (frame in incoming) {}
        assertEquals(CloseReason.Codes.VIOLATED_POLICY.code, closeReason.await()?.code)
    }

    @Test fun `sends the whole state at once, then again on every change`() = server {
        webSignIn("family", "family-pw").live {
            assertEquals(
                Json.parseToJsonElement(
                    """{"status":null,"charging":{"mode":"SOLAR","fixedAmps":32,"charging":true},"mode":"AUTO","car":null,"storingHeat":false,"amps":{"min":6,"max":32}}"""
                ), next(),
            )
            energyManager.setMode(ManagerMode.MANUAL)
            awaitState { it["mode"]!!.jsonPrimitive.content == "MANUAL" }
            energyManager.setCharging(ChargerControl(ChargerMode.FIXED, Ampere(10), false))
            awaitState { it["charging"]!!.jsonObject["fixedAmps"]!!.jsonPrimitive.int == 10 }
            status.value = StatusState(emptyList(), Watt(3200), Watt(-1100), null, null, null, null)
            awaitState { (it["status"] as? JsonObject)?.get("gridW")?.jsonPrimitive?.int == -1100 }
        }
    }

    @Test fun `repeats the state when nothing changes`() = server(resendAfter = 50.milliseconds) {
        webSignIn("family", "family-pw").live {
            val first = next()
            repeat(3) { assertEquals(first, next()) }
        }
    }

    /**
     * Opens the feed on a real server the way a browser does, and returns the response's head and body.
     * The Ktor client can't: it reports a refused WebSocket only as an exception.
     */
    private fun withRealServer(test: (open: (List<String>) -> String) -> Unit) {
        val server = embeddedServer(Netty, port = 0, host = "127.0.0.1") {
            install(ContentNegotiation) { json() }
            install(WebSockets)
            testSecurity(accounts)
            configureLiveFeed(energyManager, status, accounts.users, accounts.sessions)
        }.start()
        try {
            val port = runBlocking { server.engine.resolvedConnectors().single().port }
            test { headers ->
                Socket("127.0.0.1", port).use { socket ->
                    socket.soTimeout = 5_000 // a busy computer can take a while to answer
                    val upgrade = listOf("GET /api/live HTTP/1.1", "Host: ems:8080", "Upgrade: websocket", "Connection: Upgrade",
                        "Sec-WebSocket-Version: 13", "Sec-WebSocket-Key: dGhlIHNhbXBsZSBub25jZQ==")
                    socket.outputStream.write((upgrade + headers + "\r\n").joinToString("\r\n").toByteArray())
                    buildString {
                        try {
                            while (true) {
                                append(socket.inputStream.read().takeIf { it >= 0 }?.toChar() ?: break)
                                socket.soTimeout = 500 // the rest comes at once, and the connection stays open
                            }
                        } catch (_: SocketTimeoutException) {}
                    }
                }
            }
        } finally {
            server.stop(0, 0)
        }
    }

    private fun assertRefusal(status: Int, code: String, response: String) {
        assertTrue(response.startsWith("HTTP/1.1 $status "), response)
        assertContains(response, """{"error":"$code"}""")
        assertFalse("WWW-Authenticate" in response, response)
        assertFalse("charging" in response, response)
    }

    private val ownOrigin = "Origin: http://ems:8080"
    private fun cookie() = "Cookie: ems_session=" + runBlocking { accounts.sessions.create(accounts.admin) }

    @Test fun `needs a web session`() = withRealServer { open ->
        assertRefusal(401, "not_signed_in", open(listOf(ownOrigin)))
        assertRefusal(401, "not_signed_in", open(listOf(ownOrigin, "Cookie: ems_session=made-up")))
        val basic = Base64.getEncoder().encodeToString("admin:secret".toByteArray())
        assertRefusal(401, "not_signed_in", open(listOf(ownOrigin, "Authorization: Basic $basic")))
    }

    @Test fun `refuses pages of other sites, and of other services on the same machine`() = withRealServer { open ->
        val cookie = cookie()
        assertRefusal(403, "wrong_origin", open(listOf(cookie)))
        for (origin in listOf("http://ems:3000", "http://evil.example", "null"))
            assertRefusal(403, "wrong_origin", open(listOf(cookie, "Origin: $origin")))
        val accepted = open(listOf(cookie, ownOrigin))
        assertTrue(accepted.startsWith("HTTP/1.1 101 "), accepted)
        assertContains(accepted, "charging")
    }

    @Test fun `closes when the user is removed`() = server {
        webSignIn("family", "family-pw").live {
            next()
            accounts.users.remove(accounts.admin.id, accounts.family.id)
            assertRefused()
        }
    }

    @Test fun `closes when an admin sets another password`() = server {
        webSignIn("family", "family-pw").live {
            next()
            accounts.users.setPassword(accounts.family.id, "another-password")
            assertRefused()
        }
    }

    @Test fun `closes when the web session expires`() = server(checkSessionEvery = 20.milliseconds) {
        webSignIn("family", "family-pw").live {
            next()
            now += 29L * 24 * 60 * 60 * 1000
            delay(100)
            energyManager.setMode(ManagerMode.MANUAL)
            awaitState { it["mode"]!!.jsonPrimitive.content == "MANUAL" }
            now += 2L * 24 * 60 * 60 * 1000
            assertRefused()
        }
    }

    @Test fun `a closed page is forgotten`() = runBlocking {
        val listening = AtomicInteger()
        fun counted(real: AutoCloseable) = listening.incrementAndGet().let { AutoCloseable { real.close(); listening.decrementAndGet() } }
        val users = spyk(accounts.users)
        val sessions = spyk(accounts.sessions)
        every { users.onAccessEnded(any(), any()) } answers { counted(callOriginal()) }
        every { sessions.onEnded(any(), any()) } answers { counted(callOriginal()) }
        testApplication {
            application {
                install(ContentNegotiation) { json() }
                install(WebSockets)
                testSecurity(accounts)
                configureUserApi(accounts.users, accounts.sessions)
                configureLiveFeed(energyManager, status, users, sessions)
            }
            webSignIn("family", "family-pw").live {
                next()
                assertEquals(2, listening.get())
            }
            withTimeout(5_000) { while (listening.get() > 0) delay(10) }
        }
    }

    @Test fun `signing out closes only that browser's feed`() = server {
        val laptop = webSignIn("family", "family-pw")
        val tablet = webSignIn("family", "family-pw")
        tablet.live {
            next()
            laptop.live {
                next()
                assertEquals(HttpStatusCode.NoContent, laptop.api(HttpMethod.Post, "/api/logout").status)
                assertRefused()
            }
            energyManager.setMode(ManagerMode.MANUAL)
            awaitState { it["mode"]!!.jsonPrimitive.content == "MANUAL" }
        }
    }
}

/** A config with one OCPP charger that takes 6 to 32 A. */
fun webTestConfig(charger: Boolean = true) = Config(
    grid = Grid(GridMeterType.P1HomeWizard, "127.0.0.1"),
    devices = Devices(charger = if (charger) listOf(Charger(ChargerType.OCPP, "Garage", chargingCurrent = ChargingCurrent(5.5, 32.9), chargePointId = "CP1")) else emptyList()),
    ocpp = OcppConfig(300),
)
