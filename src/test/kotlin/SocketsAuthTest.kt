package io.konektis

import io.konektis.devices.World
import io.konektis.ems.EnergyManager
import io.konektis.ems.FakeControlStore
import io.konektis.ems.SurplusPriorityStrategy
import io.konektis.history.DayItem
import io.konektis.history.DayPower
import io.konektis.history.HistoryPeriod
import io.konektis.history.HistoryQueryException
import io.konektis.history.ItemEnergy
import io.konektis.history.ItemHistory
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
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.withTimeout
import io.konektis.cardata.CarBattery
import io.konektis.cardata.CarDataService
import io.konektis.cardata.CarView
import io.mockk.every
import java.time.Instant
import java.time.LocalDate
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
        users: UserService = accounts.users, loginWithin: Duration = 10.seconds, car: CarDataService? = null,
        days: (suspend (DayItem, LocalDate) -> DayPower)? = null,
        energy: (suspend (DayItem, HistoryPeriod, LocalDate) -> List<ItemEnergy>)? = null, test: suspend DefaultClientWebSocketSession.() -> Unit,
    ) = testApplication {
        application {
            energyManager = EnergyManager(
                World(mockk(relaxed = true), null, emptyMap(), null, null),
                mockk(relaxed = true), SurplusPriorityStrategy(), FakeControlStore(), car,
            )
            val history = object : ItemHistory {
                override suspend fun day(item: DayItem, date: LocalDate) = days!!(item, date)
                override suspend fun energy(item: DayItem, period: HistoryPeriod, date: LocalDate) = energy!!(item, period, date)
            }
            configureSockets(energyManager, users, history.takeIf { days != null || energy != null }, loginWithin)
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
        assertEquals("""{"type":"Authenticated","username":"family","canChangeMode":false,"hasHistory":false,"hasPeriods":false}""", next())
        assertContains(next(), """"type":"ModeUpdate"""")
        assertContains(next(), """"type":"ChargerControlUpdate"""")
        assertContains(next(), """"type":"CarStateUpdate"""")
    }

    @Test fun `tells about the car on signing in, and when its link is lost`() {
        val view = MutableStateFlow(CarView("BMW iX1", CarBattery(62, Instant.ofEpochMilli(5))))
        val car = mockk<CarDataService> {
            every { viewFlow } returns view
            every { batteryFlow } returns MutableStateFlow(null)
        }
        phone(car = car) {
            login("family", "family-pw")
            assertEquals("""{"type":"CarStateUpdate","soc":62,"updatedAt":5,"name":"BMW iX1"}""", awaitType("CarStateUpdate"))
            view.update { it.copy(linkLost = true) }
            while ("\"linkLost\":true" !in awaitType("CarStateUpdate")) { /* the first one can come twice */ }
        }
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
        assertEquals("""{"type":"Authenticated","username":"admin","canChangeMode":true,"hasHistory":false,"hasPeriods":false}""", next())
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

    // --- the day of one item ---

    private fun ask(item: String, date: String) = """{"type":"GetDay","item":"$item","date":"$date"}"""
    private val someDay = DayPower(1_798_239_600, 300, listOf(-1200, null), 100, 200)

    @Test fun `any user can ask for the day of an item`() = phone(days = { item, date ->
        assertEquals(DayItem.GRID to LocalDate.parse("2026-12-26"), item to date)
        someDay
    }) {
        login("family", "family-pw")
        assertContains(next(), """"hasHistory":true""")
        sendJson(ask("grid", "2026-12-26"))
        assertEquals(
            """{"type":"DayUpdate","item":"grid","date":"2026-12-26","day":{"from":1798239600,"stepSeconds":300,"watts":[-1200,null],"positiveWh":100,"negativeWh":200}}""",
            awaitType("DayUpdate"),
        )
    }

    @Test fun `any user can ask for the energy of an item`() = phone(energy = { item, period, date ->
        assertEquals(Triple(DayItem.HOUSE, HistoryPeriod.WEEK, LocalDate.parse("2026-12-26")), Triple(item, period, date))
        listOf(ItemEnergy("2026-12-21", 9_000, missingMinutes = 3), ItemEnergy("2026-12-22", null))
    }) {
        login("family", "family-pw")
        assertContains(next(), """"hasPeriods":true""")
        sendJson("""{"type":"GetEnergy","item":"house","period":"week","date":"2026-12-26"}""")
        assertEquals(
            """{"type":"EnergyUpdate","item":"house","period":"week","date":"2026-12-26","bars":[{"date":"2026-12-21","positiveWh":9000,"missingMinutes":3},{"date":"2026-12-22","positiveWh":null}]}""",
            awaitType("EnergyUpdate"),
        )
    }

    @Test fun `the energy of a period also needs signing in`() = phone(energy = { _, _, _ -> emptyList() }) {
        sendJson("""{"type":"GetEnergy","item":"house","period":"year","date":"2026-12-26"}""")
        assertClosed()
    }

    @Test fun `energy that can't be read is told too`() = phone(energy = { _, _, _ -> throw HistoryQueryException("down") }) {
        login("family", "family-pw")
        sendJson("""{"type":"GetEnergy","item":"grid","period":"month","date":"2026-12-26"}""")
        assertContains(awaitType("EnergyUpdate"), """"bars":null""")
    }

    @Test fun `nobody sees a day without signing in`() = phone(days = { _, _ -> someDay }) {
        sendJson(ask("house", "2026-12-26"))
        assertClosed()
    }

    @Test fun `a database that doesn't answer is told, and the connection stays`() = phone(days = { _, date ->
        if (date.dayOfMonth == 26) throw HistoryQueryException("down") else someDay
    }) {
        login("family", "family-pw")
        sendJson(ask("solar", "2026-12-26"))
        assertEquals("""{"type":"DayUpdate","item":"solar","date":"2026-12-26","day":null}""", awaitType("DayUpdate"))
        sendJson(ask("solar", "2026-12-27"))
        assertContains(awaitType("DayUpdate"), "2026-12-27")
    }

    @Test fun `a server that keeps no history says so`() = phone {
        login("family", "family-pw")
        sendJson(ask("solar", "2026-12-26"))
        assertContains(awaitType("DayUpdate"), """"day":null""")
    }

    @Test fun `a slow day holds up nothing, and the next question replaces it`() {
        val stopped = CompletableDeferred<Unit>()
        phone(days = { _, date ->
            if (date.dayOfMonth == 26) try { awaitCancellation() } finally { stopped.complete(Unit) } else someDay
        }) {
            login("family", "family-pw")
            awaitType("CarStateUpdate")
            sendJson(ask("solar", "2026-12-26"))
            sendJson("""{"type":"SetCharging","control":{"mode":"SOLAR","fixedAmps":16,"charging":false}}""")
            energyManager.awaitCharging(false)
            sendJson(ask("solar", "2026-12-27"))
            assertContains(awaitType("DayUpdate"), "2026-12-27")
            stopped.await()
        }
    }

    @Test fun `what is not a date ends the connection`() = phone(days = { _, _ -> someDay }) {
        login("family", "family-pw")
        sendJson(ask("solar", "0001-01-01"))
        assertEquals(CloseReason.Codes.PROTOCOL_ERROR.code, closeReason.await()?.code)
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
        assertEquals("""{"type":"Authenticated","username":"family","canChangeMode":false,"hasHistory":false,"hasPeriods":false}""", awaitType("Authenticated"))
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
