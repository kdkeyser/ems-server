package io.konektis

import io.konektis.devices.Watt
import io.konektis.ems.GridPeak
import io.konektis.ems.Spare
import io.ktor.server.application.*
import io.ktor.server.testing.*
import io.ktor.server.websocket.*
import io.ktor.client.plugins.websocket.WebSockets as ClientWebSockets
import io.ktor.client.plugins.websocket.webSocket
import io.ktor.websocket.*
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue
import kotlin.time.Duration.Companion.seconds
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.flowOf
import kotlinx.serialization.json.Json

private fun ApplicationTestBuilder.installStatusFeed(flow: kotlinx.coroutines.flow.Flow<StatusState?>) {
    application {
        install(WebSockets) {
            pingPeriod = 30.seconds
            timeout = 30.seconds
            maxFrameSize = Long.MAX_VALUE
            masking = false
        }
        configureStatusFeed(flow)
    }
}

class StatusFeedTest {

    @Test
    fun `WS slash status-ws sends StatusState JSON when flow emits`() = testApplication {
        val state = StatusState(
            devices = listOf(
                DeviceStatus("Grid meter", DeviceHealth.Online(1748000000000L, Watt(-800)), DeviceCategory.GRID),
                DeviceStatus("Webasto", DeviceHealth.Offline(null, "Connection refused"), DeviceCategory.CHARGER)
            ),
            totalSolarW = null,
            gridW = Watt(-800),
            batteryW = null,
            batteryCharge = null,
            chargerW = null,
            heatpumpW = null
        )
        installStatusFeed(flowOf(state))

        val wsClient = createClient { install(ClientWebSockets) }
        wsClient.webSocket("/status-ws") {
            val frame = incoming.receive() as Frame.Text
            val received = Json.decodeFromString<StatusState>(frame.readText())
            assertEquals(state, received)
        }
    }

    @Test
    fun `WS slash status-ws skips null values from flow`() = testApplication {
        installStatusFeed(flowOf(null))

        val wsClient = createClient { install(ClientWebSockets) }
        wsClient.webSocket("/status-ws") {
            val result = runCatching { incoming.receive() }
            assertTrue(result.isFailure || result.getOrNull() is Frame.Close)
        }
    }

    @Test
    fun `the power to spare and the peak go along, and are left out when there is nothing to say`() = testApplication {
        val spare = MutableStateFlow<Spare?>(null)
        val peak = MutableStateFlow<GridPeak?>(null)
        val storingHeat = MutableStateFlow(false)
        installStatusFeed(withAdvice(flowOf(StatusState(emptyList(), null, null, null, null, null, null)), spare, peak, storingHeat))

        createClient { install(ClientWebSockets) }.webSocket("/status-ws") {
            assertFalse("spare" in (incoming.receive() as Frame.Text).readText())
            spare.value = Spare.Unknown
            assertTrue((incoming.receive() as Frame.Text).readText().endsWith(""","spare":{"type":"unknown"}}"""))
            peak.value = GridPeak(Watt(3_900), null)
            assertTrue((incoming.receive() as Frame.Text).readText().endsWith(""","peak":{"monthW":3900}}"""))
            storingHeat.value = true
            assertTrue((incoming.receive() as Frame.Text).readText().endsWith(""","storingHeat":true}"""))
        }
    }
}
