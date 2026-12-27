package io.konektis.ocpp

import io.konektis.config.OcppConfig
import io.konektis.ocpp.db.ChargePointStore
import io.konektis.ocpp.db.IdTagStore
import io.konektis.ocpp.db.TransactionStore
import io.ktor.client.plugins.websocket.DefaultClientWebSocketSession
import io.ktor.client.plugins.websocket.WebSockets as ClientWebSockets
import io.ktor.client.plugins.websocket.webSocket
import io.ktor.client.request.header
import io.ktor.http.HttpHeaders
import io.ktor.server.application.install
import io.ktor.server.testing.testApplication
import io.ktor.server.websocket.WebSockets
import io.ktor.websocket.Frame
import io.ktor.websocket.readText
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeoutOrNull
import kotlin.test.Test
import kotlin.test.assertContains
import kotlin.test.assertNull
import kotlin.time.Duration.Companion.milliseconds
import kotlin.time.Duration.Companion.seconds

/**
 * A Webasto Unite that was asked something before its BootNotification was answered dropped the connection, and
 * did so again after every reconnect.
 */
class ChargerSpeaksFirstTest {
    private val boot = """[2,"b","BootNotification",{"chargePointVendor":"WEBASTO","chargePointModel":"UNITE"}]"""
    private val status = """[2,"s","StatusNotification",{"connectorId":1,"errorCode":"NoError","status":"Available"}]"""

    /** A new connection of a charger that was accepted before. */
    private fun reconnected(test: suspend DefaultClientWebSocketSession.() -> Unit) = testApplication {
        val db = freshTestDb()
        val service = OcppService(ChargePointStore(db), IdTagStore(db), TransactionStore(db), OcppConfig(heartbeatInterval = 300, acceptUnknownChargePoints = true)).also { it.initStores() }
        runBlocking { service.handleBootNotification("CP1", BootNotificationRequest("WEBASTO", "UNITE")) }
        application { install(WebSockets); configureOcppServer(service) }
        createClient { install(ClientWebSockets) }
            .webSocket("/ocpp/CP1", request = { header(HttpHeaders.SecWebSocketProtocol, "ocpp1.6") }) { test() }
    }

    private suspend fun DefaultClientWebSocketSession.next() = withTimeoutOrNull(5.seconds) { (incoming.receive() as Frame.Text).readText() } ?: "nothing"
    private suspend fun DefaultClientWebSocketSession.assertSilence() = assertNull(withTimeoutOrNull(500.milliseconds) { (incoming.receive() as Frame.Text).readText() })

    @Test fun `is asked nothing before its boot is answered`() = repeat(5) {
        reconnected {
            assertSilence()
            send(Frame.Text(boot))
            assertContains(next(), """[3,"b",""")
            assertContains(next(), "GetConfiguration")
            assertSilence() // after a boot it reports its status by itself
        }
    }

    @Test fun `without a boot it is asked for its status after its first message`() = reconnected {
        assertSilence()
        send(Frame.Text("""[2,"h","Heartbeat",{}]"""))
        assertContains(next(), """[3,"h",""")
        assertContains(next(), """"TriggerMessage",{"requestedMessage":"StatusNotification"}""")
        send(Frame.Text("""[2,"h2","Heartbeat",{}]"""))
        assertContains(next(), """[3,"h2",""")
        assertSilence()
    }

    @Test fun `a status it reports by itself is not asked for`() = reconnected {
        send(Frame.Text(status))
        assertContains(next(), """[3,"s",""")
        assertSilence()
    }
}
