package io.konektis

import io.konektis.devices.Watt
import io.ktor.server.application.*
import io.ktor.server.testing.*
import io.ktor.server.websocket.*
import io.ktor.client.plugins.websocket.WebSockets as ClientWebSockets
import io.ktor.client.plugins.websocket.webSocket
import io.ktor.websocket.*
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue
import kotlin.time.Duration.Companion.seconds
import kotlinx.coroutines.flow.emptyFlow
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
}
