package io.konektis.ems

import androidx.datastore.preferences.core.PreferenceDataStoreFactory
import io.konektis.ems.data.ConnectionState
import io.konektis.ems.data.ControlState
import io.konektis.ems.data.model.ChargerControl
import io.konektis.ems.data.model.ClientMessage
import io.konektis.ems.data.model.DayItem
import io.konektis.ems.data.model.ManagerMode
import io.konektis.ems.data.model.Message
import io.konektis.ems.data.settings.Settings
import io.konektis.ems.data.settings.SettingsRepository
import io.konektis.ems.data.ws.ControlWsClient
import io.konektis.ems.data.ws.StatusWsClient
import io.ktor.client.HttpClient
import io.ktor.client.engine.okhttp.OkHttp
import io.ktor.client.plugins.websocket.WebSockets
import io.ktor.server.application.install
import io.ktor.server.cio.CIO
import io.ktor.server.engine.embeddedServer
import io.ktor.server.routing.routing
import io.ktor.server.websocket.DefaultWebSocketServerSession
import io.ktor.server.websocket.webSocket
import io.ktor.websocket.Frame
import io.ktor.websocket.readText
import io.ktor.websocket.send
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.async
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.atomic.AtomicInteger
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/** Both connections against a real server, which may be newer than the app and may go away. */
class ServerConnectionTest {
    @get:Rule
    val folder = TemporaryFolder()

    private val connections = AtomicInteger()
    /** For things that happen at once on an idle computer; generous, as it only ends a test that hangs. */
    private val LIMIT = 15_000L
    private val received = CopyOnWriteArrayList<String>()
    private val ended = AtomicInteger()
    private val authenticated = """{"type":"Authenticated","username":"anna","canChangeMode":true}"""

    /** Runs [test] with a server whose `/ws` and `/status-ws` both do [serve]; its argument is the number of the connection. */
    private fun withServer(serve: suspend DefaultWebSocketServerSession.(Int) -> Unit, test: suspend CoroutineScope.(SettingsRepository) -> Unit) {
        val server = embeddedServer(CIO, port = 0) {
            install(io.ktor.server.websocket.WebSockets)
            routing { listOf("/ws", "/status-ws").forEach { path -> webSocket(path) { serve(connections.incrementAndGet()) } } }
        }.start()
        try {
            runBlocking {
                val port = server.engine.resolvedConnectors().first().port
                val repo = SettingsRepository(PreferenceDataStoreFactory.create { folder.root.resolve("s.preferences_pb") })
                repo.save(Settings("127.0.0.1:$port", username = "anna", password = "secret"))
                test(repo)
            }
        } finally {
            server.stop(0, 0)
        }
    }

    private fun http() = HttpClient(OkHttp) { install(WebSockets) }

    private suspend fun DefaultWebSocketServerSession.record() {
        try {
            for (frame in incoming) if (frame is Frame.Text) received += frame.readText()
        } finally {
            ended.incrementAndGet()
        }
    }

    @Test
    fun `messages and values of a newer server are skipped, and the connection stays`() = withServer({
        send("""{"type":"TariffUpdate","centsPerKwh":31}""")
        send(authenticated)
        send("""{"type":"ModeUpdate","mode":"ECO"}""")
        send("""{"type":"ChargerControlUpdate","control":{"mode":"SCHEDULED","fixedAmps":16,"charging":true}}""")
        send("""{"type":"ModeUpdate","mode":"MANUAL"}""")
        record()
    }) { repo ->
        val client = ControlWsClient(repo, http())
        withTimeout(LIMIT) { client.mode.first { it == ManagerMode.MANUAL } }
        assertEquals<ControlState>(ControlState.Authenticated, client.connectionState.value)
        assertEquals(1, connections.get())
    }

    @Test
    fun `a server that keeps ending the connection is asked less and less often`() = withServer({
        send("""{"type":"TariffUpdate","centsPerKwh":31}""")
    }) { repo ->
        val waits = longArrayOf(100, 60_000)
        val control = ControlWsClient(repo, http(), waits)
        val status = StatusWsClient(repo, http(), waits)
        val collecting = launch { status.statusFlow.collect {} }
        delay(2_000)
        collecting.cancel()
        // Each connects at once and 0.1 s later. Then it waits a minute, instead of 0.1 s again and again.
        assertTrue(connections.get() <= 4, "connected ${connections.get()} times in 2 s")
        assertTrue(control.connectionState.value !is ControlState.Authenticated)
    }

    @Test
    fun `status of a newer server that can't be read is skipped, and the next one is shown`() = withServer({
        send("""{"devices":[{"name":"x","health":{"type":"sleeping"},"category":"grid"}],"totalSolarW":null,"gridW":1,"batteryW":null,"batteryCharge":null,"chargerW":null,"heatpumpW":null}""")
        send("""{"devices":[],"totalSolarW":null,"gridW":250,"batteryW":null,"batteryCharge":null,"chargerW":null,"heatpumpW":null}""")
        record()
    }) { repo ->
        val state = withTimeout(LIMIT) { StatusWsClient(repo, http()).statusFlow.first() }
        assertEquals(250, state.gridW)
        assertEquals(1, connections.get())
    }

    @Test
    fun `while the app is not on screen both connections are closed, and they return with it`() = withServer({
        send(authenticated)
        send("""{"devices":[],"totalSolarW":null,"gridW":250,"batteryW":null,"batteryCharge":null,"chargerW":null,"heatpumpW":null}""")
        record()
    }) { repo ->
        val visible = MutableStateFlow(true)
        val control = ControlWsClient(repo, http(), visible = visible)
        val status = StatusWsClient(repo, http(), visible = visible)
        val collecting = launch { status.statusFlow.collect {} }
        withTimeout(LIMIT) { control.connectionState.first { it is ControlState.Authenticated } }
        withTimeout(LIMIT) { status.connectionState.first { it is ConnectionState.Connected } }

        visible.value = false
        withTimeout(LIMIT) { while (ended.get() < 2) delay(20) }
        assertEquals(false, control.send(ClientMessage.SetMode(ManagerMode.MANUAL)))
        delay(1_500) // longer than the first wait before a new attempt
        assertEquals(2, connections.get())

        visible.value = true
        withTimeout(LIMIT) { control.connectionState.first { it is ControlState.Authenticated } }
        withTimeout(LIMIT) { status.connectionState.first { it is ConnectionState.Connected } }
        withTimeout(LIMIT) { while (connections.get() < 4) delay(20) } // the server counts a moment after the app is connected
        assertEquals(4, connections.get())
        collecting.cancel()
    }

    @Test
    fun `a command given while there is no connection is dropped, not sent after the next sign-in`() {
        val signIn = CompletableDeferred<Unit>()
        withServer({ number ->
            if (number == 1) return@withServer // ends at once
            signIn.await()
            send(authenticated)
            record()
        }) { repo ->
            val client = ControlWsClient(repo, http(), longArrayOf(100))
            withTimeout(LIMIT) { while (connections.get() < 2) delay(20) } // connected again, not yet signed in
            assertEquals(false, client.send(ClientMessage.SetCharging(ChargerControl(charging = false))))
            signIn.complete(Unit)
            withTimeout(LIMIT) { client.connectionState.first { it is ControlState.Authenticated } }
            assertEquals(true, client.send(ClientMessage.SetMode(ManagerMode.MANUAL)))
            withTimeout(LIMIT) { while (received.none { "SetMode" in it }) delay(20) }
            assertEquals(listOf("Authenticate", "SetMode"), received.map { Regex(""""type":"(\w+)"""").find(it)!!.groupValues[1] })
        }
    }

    @Test
    fun `knows whether the server has history, and hands on the days it sends`() = withServer({
        send("""{"type":"Authenticated","username":"anna","canChangeMode":false,"hasHistory":true}""")
        for (frame in incoming) if (frame is Frame.Text && "GetDay" in frame.readText())
            send("""{"type":"DayUpdate","item":"solar","date":"2026-12-26","day":null}""")
    }) { repo ->
        val client = ControlWsClient(repo, http())
        withTimeout(LIMIT) { client.hasHistory.first { it } }
        val answer = async(start = CoroutineStart.UNDISPATCHED) { client.days.first() }
        withTimeout(LIMIT) { client.connectionState.first { it is ControlState.Authenticated } }
        client.send(ClientMessage.GetDay(DayItem.SOLAR, "2026-12-26"))
        assertEquals(Message.DayUpdate(DayItem.SOLAR, "2026-12-26", null), withTimeout(LIMIT) { answer.await() })
    }

    @Test
    fun `an older server doesn't say that it has history`() = withServer({ send(authenticated); record() }) { repo ->
        val client = ControlWsClient(repo, http())
        withTimeout(LIMIT) { client.connectionState.first { it is ControlState.Authenticated } }
        assertEquals(false, client.hasHistory.value)
    }
}
