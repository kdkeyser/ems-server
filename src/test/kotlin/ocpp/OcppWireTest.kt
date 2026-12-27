package io.konektis.ocpp

import io.konektis.config.OcppConfig
import io.konektis.ocpp.db.ChargePointStore
import io.konektis.ocpp.db.IdTagStore
import io.konektis.ocpp.db.TransactionStore
import io.ktor.client.plugins.websocket.DefaultClientWebSocketSession
import io.ktor.client.plugins.websocket.webSocket
import io.ktor.client.request.header
import io.ktor.http.HttpHeaders
import io.ktor.server.application.install
import io.ktor.server.testing.testApplication
import io.ktor.server.websocket.WebSockets
import io.ktor.websocket.DefaultWebSocketSession
import io.ktor.websocket.Frame
import io.ktor.websocket.readText
import io.mockk.coEvery
import io.mockk.mockk
import kotlinx.coroutines.async
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.int
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.jetbrains.exposed.v1.jdbc.Database
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import io.ktor.client.plugins.websocket.WebSockets as ClientWebSockets

/** The JSON exchanged with a charger, as text: what real chargers send, and exactly what we send them. */
class OcppWireTest {
    private fun service(db: Database = freshTestDb()) = OcppService(
        ChargePointStore(db), IdTagStore(db), TransactionStore(db),
        OcppConfig(heartbeatInterval = 300, callTimeoutSeconds = 1,
            acceptUnknownChargePoints = true, autoProbeOnBoot = false),
    ).also { it.initStores() }

    private class Charger(private val socket: DefaultClientWebSocketSession) {
        private var calls = 0

        /** The raw answer to one call. */
        suspend fun callText(action: String, payload: String): String {
            socket.send(Frame.Text("""[2,"${++calls}","$action",$payload]"""))
            return (socket.incoming.receive() as Frame.Text).readText()
        }

        suspend fun call(action: String, payload: String): JsonArray = Json.parseToJsonElement(callText(action, payload)).jsonArray
    }

    /** A charger that has connected to [service] as CP1 and was accepted. */
    private fun charger(service: OcppService, test: suspend Charger.() -> Unit) = testApplication {
        application { install(WebSockets); configureOcppServer(service) }
        createClient { install(ClientWebSockets) }
            .webSocket("/ocpp/CP1", request = { header(HttpHeaders.SecWebSocketProtocol, "ocpp1.6") }) {
                val charger = Charger(this)
                charger.call("BootNotification", """{"chargePointVendor":"V","chargePointModel":"M"}""")
                charger.test()
            }
    }

    private fun meterValues(vararg samples: String) =
        """{"connectorId":1,"meterValue":[{"timestamp":"2026-12-26T10:00:00Z","sampledValue":[${samples.joinToString(",")}]}]}"""

    private fun power(value: String, more: String = "") = """{"value":"$value","measurand":"Power.Active.Import","unit":"W"$more}"""

    @Test fun `values this version does not know leave the power readable`() {
        val service = service()
        charger(service) {
            val answer = call("MeterValues", meterValues(
                """{"value":"1","measurand":"Vendor.Special","context":"Vendor.Context","unit":"bananas","phase":"L9","format":"Odd","location":"Roof"}""",
                power("2300"),
            ))
            assertEquals(3, answer[0].jsonPrimitive.int, answer.toString())
            assertEquals(2300, service.latestPowerReading("CP1", 1)?.watts)
        }
    }

    @Test fun `power reported per phase is added up`() {
        val service = service()
        charger(service) {
            call("MeterValues", meterValues(power("1000", ""","phase":"L1""""), power("1100", ""","phase":"L2""""), power("1200", ""","phase":"L3"""")))
            assertEquals(3300, service.latestPowerReading("CP1", 1)?.watts)

            call("MeterValues", meterValues(power("900", ""","phase":"L1-N""""), power("800", ""","phase":"L2-N""""), power("700", ""","phase":"L3-N"""")))
            assertEquals(2400, service.latestPowerReading("CP1", 1)?.watts)
        }
    }

    @Test fun `a total next to the phases is not counted twice`() {
        val service = service()
        charger(service) {
            call("MeterValues", meterValues(power("1000", ""","phase":"L1""""), power("3100"), power("1100", ""","phase":"L2"""")))
            assertEquals(3100, service.latestPowerReading("CP1", 1)?.watts)
        }
    }

    @Test fun `answers without content are empty objects`() {
        charger(service()) {
            assertEquals("""[3,"2",{}]""", callText("StatusNotification", """{"connectorId":1,"errorCode":"NoError","status":"Available"}"""))
            assertEquals("""[3,"3",{}]""", callText("MeterValues", meterValues(power("2300"))))
        }
    }

    @Test fun `answers hold no nulls`() {
        charger(service()) {
            assertEquals("""[3,"2",{"idTagInfo":{"status":"Accepted"}}]""", callText("Authorize", """{"idTag":"EMS"}"""))
        }
    }

    @Test fun `a vendor's own message is answered as unknown`() {
        charger(service()) {
            assertEquals("""[3,"2",{"status":"UnknownVendorId"}]""", callText("DataTransfer", """{"vendorId":"Acme","data":"x"}"""))
        }
    }

    /** What [send] made the server send to the charger, answered with [answer]. */
    private fun <T> commandSent(answer: String = """{"status":"Accepted"}""", send: suspend OcppService.() -> T): Pair<String, T> {
        lateinit var result: Pair<String, T>
        runTest {
            val service = service()
            val sent = mutableListOf<Frame>()
            service.registerSession("CP1", mockk<DefaultWebSocketSession>(relaxed = true).also { coEvery { it.send(any()) } answers { sent.add(firstArg()) } })
            val command = async { service.send() }
            runCurrent()
            val frame = Json.parseToJsonElement((sent.single() as Frame.Text).readText()).jsonArray
            service.completeCall(frame[1].jsonPrimitive.content, Json.parseToJsonElement(answer) as JsonObject)
            result = frame[3].jsonObject.toString() to command.await()
        }
        return result
    }

    @Test fun `the exact commands sent to a charger`() {
        assertEquals(
            """{"connectorId":1,"csChargingProfiles":{"chargingProfileId":1,"stackLevel":0,"chargingProfilePurpose":"TxDefaultProfile",""" +
                """"chargingProfileKind":"Absolute","chargingSchedule":{"chargingRateUnit":"A","chargingSchedulePeriod":[{"startPeriod":0,"limit":16.0}]}}}""",
            commandSent { setChargingProfile("CP1", 1, 16.0, ChargingRateUnitType.A) }.first,
        )
        assertEquals("""{"connectorId":1,"idTag":"EMS"}""", commandSent { remoteStart("CP1", "EMS", 1) }.first)
        assertEquals("""{"idTag":"EMS"}""", commandSent { remoteStart("CP1", "EMS") }.first)
        assertEquals("""{"transactionId":7}""", commandSent { remoteStop("CP1", 7) }.first)
        assertEquals("""{"type":"Soft"}""", commandSent { reset("CP1", ResetType.Soft) }.first)
        assertEquals("""{}""", commandSent { clearChargingProfile("CP1") }.first)
        assertEquals("""{"connectorId":1}""", commandSent { clearChargingProfile("CP1", 1) }.first)
    }

    @Test fun `an answer that cannot be read is a refusal`() {
        assertEquals(CommandResult.Refused, commandSent("""{"status":{}}""") { reset("CP1", ResetType.Soft) }.second)
        assertEquals(CommandResult.Refused, commandSent("""{}""") { reset("CP1", ResetType.Soft) }.second)
        assertEquals(CommandResult.Refused, commandSent("""{"status":"Later"}""") { reset("CP1", ResetType.Soft) }.second)
    }

    @Test fun `an idTag stops working when it expires`() {
        val service = service()
        charger(service) {
            suspend fun statusOf(idTag: String) =
                call("Authorize", """{"idTag":"$idTag"}""")[2].jsonObject["idTagInfo"]!!.jsonObject["status"]!!.jsonPrimitive.content
            service.putIdTag("GUEST", AuthorizationStatus.Accepted, java.time.Instant.now().plusSeconds(3600))
            service.putIdTag("LEFT", AuthorizationStatus.Accepted, java.time.Instant.now().minusSeconds(3600))
            service.putIdTag("BANNED", AuthorizationStatus.Blocked, java.time.Instant.now().minusSeconds(3600))
            assertEquals(listOf("Accepted", "Expired", "Blocked"), listOf(statusOf("GUEST"), statusOf("LEFT"), statusOf("BANNED")))
            val start = call("StartTransaction", """{"connectorId":1,"idTag":"LEFT","meterStart":0,"timestamp":"2026-12-26T10:00:00Z"}""")
            assertEquals("Expired", start[2].jsonObject["idTagInfo"]!!.jsonObject["status"]!!.jsonPrimitive.content)
            assertNull(service.activeTransactionId("CP1", 1))
        }
    }

    @Test fun `a cancelled connection ends as cancelled and leaves the list of chargers`() = kotlinx.coroutines.runBlocking {
        val service = service()
        val socket = mockk<DefaultWebSocketSession>(relaxed = true)
        io.mockk.every { socket.incoming } returns kotlinx.coroutines.channels.Channel()
        io.mockk.every { socket.closeReason } returns kotlinx.coroutines.CompletableDeferred(value = null)
        var endedNormally = false
        val connection = launch { OcppMessageHandler(service).handleConnection("CP1", socket); endedNormally = true }
        kotlinx.coroutines.withTimeout(5_000) { service.stateFlow.first { it.chargePoints.size == 1 } }
        connection.cancelAndJoin()
        assertEquals(false, endedNormally)
        assertEquals(0, service.stateFlow.value.chargePoints.size)
    }

    @Test fun `a session that is open across a reconnect is recorded`() = runTest {
        val db = freshTestDb()
        val service = service(db)
        service.registerSession("CP1", mockk(relaxed = true))
        val id = service.handleStartTransaction("CP1", StartTransactionRequest(1, "TAG1", 1000)).transactionId
        assertNull(service.recentTransactions(1).single().meterStop, "a running session is listed as running")

        service.registerSession("CP1", mockk(relaxed = true)) // the socket dropped and came back
        service.handleStopTransaction("CP1", StopTransactionRequest(id, 8500))
        assertEquals(1000 to 8500, service.recentTransactions(5).single().let { it.meterStart to it.meterStop })

        // The same over a restart of the server, and the next session gets a number of its own.
        val second = service.handleStartTransaction("CP1", StartTransactionRequest(1, "TAG1", 8500)).transactionId
        val restarted = service(db)
        restarted.registerSession("CP1", mockk(relaxed = true))
        val third = restarted.handleStartTransaction("CP1", StartTransactionRequest(2, "TAG1", 0)).transactionId
        assertEquals(second + 1, third)
        restarted.handleStopTransaction("CP1", StopTransactionRequest(second, 9000))
        assertEquals(9000, restarted.recentTransactions(5).single { it.transactionId == second }.meterStop)
    }
}
