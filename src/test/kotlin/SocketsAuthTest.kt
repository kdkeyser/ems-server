package io.konektis

import io.konektis.devices.World
import io.konektis.ems.EnergyManager
import io.konektis.ems.FakeControlStore
import io.konektis.ems.SurplusPriorityStrategy
import io.konektis.ocpp.freshTestDb
import io.konektis.users.PasswordHasher
import io.konektis.users.Role
import io.konektis.users.TestAccounts
import io.konektis.users.UserService
import io.ktor.client.plugins.websocket.DefaultClientWebSocketSession
import io.ktor.client.plugins.websocket.WebSockets as ClientWebSockets
import io.ktor.client.plugins.websocket.webSocket
import io.ktor.server.testing.*
import io.ktor.websocket.*
import io.mockk.mockk
import kotlinx.coroutines.async
import kotlinx.coroutines.withTimeout
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import kotlin.test.*
import kotlin.time.Duration
import kotlin.time.Duration.Companion.milliseconds
import kotlin.time.Duration.Companion.seconds

class SocketsAuthTest {
    private val accounts = TestAccounts()
    private lateinit var energyManager: EnergyManager

    private fun phone(
        users: UserService = accounts.users, loginWithin: Duration = 10.seconds, test: suspend DefaultClientWebSocketSession.() -> Unit,
    ) = testApplication {
        application {
            energyManager = EnergyManager(
                World(mockk(relaxed = true), null, emptyMap(), null, null),
                mockk(relaxed = true), SurplusPriorityStrategy(), FakeControlStore(),
            )
            configureSockets(energyManager, users, loginWithin)
        }
        createClient { install(ClientWebSockets) }.webSocket("/ws") { withTimeout(5_000) { test() } }
    }

    private suspend fun DefaultClientWebSocketSession.sendJson(text: String) = send(Frame.Text(text))

    private suspend fun DefaultClientWebSocketSession.login(username: String, password: String) =
        sendJson("""{"type":"Authenticate","username":"$username","password":"$password"}""")

    private suspend fun DefaultClientWebSocketSession.next(): String = (incoming.receive() as Frame.Text).readText()

    /** Skips state pushes until a message of [type], or fails when the connection closes first. */
    private suspend fun DefaultClientWebSocketSession.awaitType(type: String): String {
        while (true) next().let { if (""""type":"$type"""" in it) return it }
    }

    private suspend fun DefaultClientWebSocketSession.assertClosed() =
        assertEquals(CloseReason.Codes.VIOLATED_POLICY.code, closeReason.await()?.code)

    @Test fun `wrong password gets Unauthorized and is disconnected`() = phone {
        login("admin", "wrong")
        assertEquals("""{"type":"Unauthorized","username":"admin"}""", next())
        assertClosed()
    }

    @Test fun `any user gets Authenticated followed by the current state`() = phone {
        login("family", "family-pw")
        assertEquals("""{"type":"Authenticated","username":"family","canChangeMode":false}""", next())
        assertContains(next(), """"type":"ModeUpdate"""")
        assertContains(next(), """"type":"ChargerControlUpdate"""")
        assertContains(next(), """"type":"CarStateUpdate"""")
    }

    @Test fun `a normal user can start and stop charging`() = phone {
        login("family", "family-pw")
        awaitType("CarStateUpdate")
        for (charging in listOf(false, true)) {
            sendJson("""{"type":"SetCharging","control":{"mode":"SOLAR","fixedAmps":16,"charging":$charging}}""")
            energyManager.awaitCharging(charging)
        }
    }

    @Test fun `an admin may change the mode, and is told so`() = phone {
        login("admin", "secret")
        assertEquals("""{"type":"Authenticated","username":"admin","canChangeMode":true}""", next())
        awaitType("CarStateUpdate")
        sendJson("""{"type":"SetMode","mode":"MANUAL"}""")
        assertContains(awaitType("ModeUpdate"), "MANUAL")
        assertEquals(ManagerMode.MANUAL, energyManager.modeFlow.value)
    }

    @Test fun `a normal user cannot change the mode, is told the real one and stays connected`() = phone {
        login("family", "family-pw")
        awaitType("CarStateUpdate")
        sendJson("""{"type":"SetMode","mode":"MANUAL"}""")
        assertContains(awaitType("ModeUpdate"), "AUTO")
        assertEquals(ManagerMode.AUTO, energyManager.modeFlow.value)
        sendJson("""{"type":"SetCharging","control":{"mode":"SOLAR","fixedAmps":16,"charging":false}}""")
        energyManager.awaitCharging(false)
    }

    @Test fun `a message far larger than any real one ends the connection, also before login`() = phone {
        sendJson("x".repeat(200_000))
        assertEquals(CloseReason.Codes.TOO_BIG.code, closeReason.await()?.code)
    }

    @Test fun `commands before login are refused`() = phone {
        sendJson("""{"type":"SetMode","mode":"MANUAL"}""")
        assertClosed()
        assertEquals(ManagerMode.AUTO, energyManager.modeFlow.value)
    }

    @Test fun `a connection that does not log in is closed`() = phone(loginWithin = 100.milliseconds) {
        assertClosed()
    }

    @Test fun `a connection that logged in stays open`() = phone(loginWithin = 100.milliseconds) {
        login("family", "family-pw")
        awaitType("CarStateUpdate")
        kotlinx.coroutines.delay(300)
        sendJson("""{"type":"SetCharging","control":{"mode":"SOLAR","fixedAmps":16,"charging":false}}""")
        energyManager.awaitCharging(false)
    }

    @Test fun `logging in again on the same connection changes who it is`() = phone {
        login("admin", "secret")
        awaitType("CarStateUpdate")
        login("family", "family-pw")
        assertEquals("""{"type":"Authenticated","username":"family","canChangeMode":false}""", awaitType("Authenticated"))
        awaitType("CarStateUpdate")
        sendJson("""{"type":"SetMode","mode":"MANUAL"}""")
        assertContains(awaitType("ModeUpdate"), "AUTO")
        assertEquals(ManagerMode.AUTO, energyManager.modeFlow.value)
        // The first login no longer counts: its end leaves the connection alone, the second one's closes it.
        accounts.users.setPassword(accounts.admin.id, "another-password")
        sendJson("""{"type":"SetCharging","control":{"mode":"SOLAR","fixedAmps":16,"charging":false}}""")
        energyManager.awaitCharging(false)
        accounts.users.setPassword(accounts.family.id, "another-password")
        awaitType("Unauthorized")
        assertClosed()
    }

    @Test fun `a wrong second login ends the connection`() = phone {
        login("admin", "secret")
        awaitType("CarStateUpdate")
        login("admin", "wrong")
        awaitType("Unauthorized")
        assertClosed()
    }

    /** Not "Unauthorized": the app would take that for a wrong password. */
    @Test fun `a login while too many are being checked is asked to come back later`() {
        val release = CountDownLatch(1)
        val db = freshTestDb()
        TestAccounts(db)
        val hasher = PasswordHasher(iterations = 1, maxPending = 1) { _, _, _ -> release.await(5, TimeUnit.SECONDS); ByteArray(32) }
        val busy = UserService(db, hasher, failureDelayMs = 0)
        phone(busy) {
            val first = kotlinx.coroutines.CoroutineScope(kotlinx.coroutines.Dispatchers.IO).async { busy.verify("admin", "x") }
            while (hasher.pending == 0) kotlinx.coroutines.delay(5)
            login("family", "family-pw")
            assertEquals(CloseReason.Codes.TRY_AGAIN_LATER.code, closeReason.await()?.code)
            release.countDown()
            first.await()
        }
    }

    @Test fun `removing a user ends their open connection`() = phone {
        login("family", "family-pw")
        awaitType("CarStateUpdate")
        accounts.users.remove(accounts.admin.id, accounts.family.id)
        awaitType("Unauthorized")
        assertClosed()
    }

    @Test fun `a password change ends open connections`() = phone {
        login("family", "family-pw")
        awaitType("CarStateUpdate")
        accounts.users.changeOwnPassword(accounts.family.id, "family-pw", "password2")
        awaitType("Unauthorized")
        assertClosed()
    }

    @Test fun `another user's removal leaves the connection open`() = phone {
        login("admin", "secret")
        awaitType("CarStateUpdate")
        accounts.users.remove(accounts.admin.id, accounts.family.id)
        sendJson("""{"type":"SetMode","mode":"MANUAL"}""")
        awaitType("ModeUpdate")
    }

    @Test fun `a user removed while logging in does not get in`() {
        val checking = CountDownLatch(1); val removed = CountDownLatch(1)
        val db = freshTestDb()
        val accounts = TestAccounts(db)
        val slowLogin = UserService(db, PasswordHasher(iterations = 1) { password, salt, iterations ->
            checking.countDown()
            removed.await(5, TimeUnit.SECONDS)
            PasswordHasher.pbkdf2(password, salt, iterations)
        }, failureDelayMs = 0)
        phone(slowLogin) {
            login("family", "family-pw")
            kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) { checking.await(5, TimeUnit.SECONDS) }
            slowLogin.remove(accounts.admin.id, accounts.family.id)
            removed.countDown()
            assertContains(next(), "Unauthorized")
            assertClosed()
        }
    }
}

private suspend fun EnergyManager.awaitCharging(charging: Boolean) {
    while (chargerControlFlow.value.charging != charging) kotlinx.coroutines.delay(5)
}
