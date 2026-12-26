package io.konektis.ocpp

import io.konektis.config.OcppConfig
import io.konektis.ocpp.db.*
import io.ktor.websocket.*
import io.mockk.*
import kotlinx.coroutines.*
import kotlinx.coroutines.test.*
import kotlinx.serialization.json.*
import kotlin.test.*

class OcppCorrelationTest {

    private fun newService(timeoutSec: Int = 1): OcppService {
        val db = freshTestDb()
        val cfg = OcppConfig(true, 300, 60, callTimeoutSeconds = timeoutSec, acceptUnknownChargePoints = true)
        return OcppService(ChargePointStore(db), IdTagStore(db), TransactionStore(db), cfg)
            .also { it.initStores() }
    }

    @Test
    fun callResolvesWhenChargerReplies() = runTest {
        val svc = newService()
        val sent = mutableListOf<Frame>()
        val session = mockk<DefaultWebSocketSession>(relaxed = true)
        coEvery { session.send(any()) } answers { sent.add(firstArg()) }
        svc.registerSession("CP1", session)

        val deferred = async { svc.sendCall("CP1", OutboundAction.Reset, buildJsonObject { put("type", "Soft") }) }
        runCurrent() // let the async coroutine run far enough to send the CALL frame

        val sentArray = Json.parseToJsonElement((sent.single() as Frame.Text).readText()).jsonArray
        val uniqueId = sentArray[1].jsonPrimitive.content
        svc.completeCall(uniqueId, buildJsonObject { put("status", "Accepted") })

        assertEquals(CallResult.Answered(buildJsonObject { put("status", "Accepted") }), deferred.await())
    }

    @Test
    fun callReportsTimeout() = runTest {
        val svc = newService(timeoutSec = 1)
        svc.registerSession("CP2", mockk(relaxed = true))
        val result = svc.sendCall("CP2", OutboundAction.Reset, buildJsonObject { put("type", "Soft") })
        assertEquals(CallResult.TimedOut, result)
    }

    @Test
    fun callReportsAChargePointThatIsNotConnected() = runTest {
        val svc = newService()
        assertEquals(CallResult.NotConnected, svc.sendCall("NOPE", OutboundAction.Reset, buildJsonObject { put("type", "Soft") }))
    }

    @Test
    fun callReportsAConnectionThatBreaksWhileSending() = runTest {
        val svc = newService()
        for (broken in listOf(java.io.IOException("reset"), kotlinx.coroutines.CancellationException("closed"))) {
            val session = mockk<DefaultWebSocketSession>(relaxed = true)
            coEvery { session.send(any()) } throws broken
            svc.registerSession("CP1", session)
            assertEquals(CallResult.NotConnected, svc.sendCall("CP1", OutboundAction.Reset, buildJsonObject {}))
        }
    }
}
