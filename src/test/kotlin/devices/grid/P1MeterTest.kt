package io.konektis.devices.grid

import io.konektis.devices.Volt
import io.konektis.devices.Watt
import io.ktor.client.HttpClient
import io.ktor.client.engine.mock.MockEngine
import io.ktor.client.engine.mock.respond
import io.ktor.http.HttpHeaders
import io.ktor.http.HttpStatusCode
import io.ktor.http.headersOf
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

class P1MeterTest {
    private var status = HttpStatusCode.OK
    private var body = ""
    private val asked = mutableListOf<String>()

    private val meter = P1Meter("meter.lan") { configure ->
        HttpClient(MockEngine { request ->
            asked += request.url.toString()
            respond(body, status, headersOf(HttpHeaders.ContentType, "application/json"))
        }, configure)
    }

    private suspend fun read(json: String): GridState? {
        body = json
        meter.update()
        return meter.getState()?.update
    }

    @Test fun `importing is positive, exporting negative`() = runTest {
        val threePhases = """"active_voltage_l1_v":231.4,"active_voltage_l2_v":229.9,"active_voltage_l3_v":230.2"""
        assertEquals(GridState(Watt(1234), Volt(231u)), read("""{"wifi_ssid":"x","active_power_w":1234.0,$threePhases}"""))
        assertEquals(GridState(Watt(-2500), Volt(231u)), read("""{"active_power_w":-2500.6,$threePhases}"""))
        assertEquals("http://meter.lan/api/v1/data", asked.first())
    }

    @Test fun `a meter with one phase, or without voltages, is read too`() = runTest {
        assertEquals(GridState(Watt(400), Volt(228u)), read("""{"active_power_w":400,"active_voltage_l1_v":228.0}"""))
        assertEquals(GridState(Watt(400), null), read("""{"active_power_w":400}"""))
    }

    @Test fun `an answer that is not OK leaves no reading, until the meter answers again`() = runTest {
        assertEquals(Watt(400), read("""{"active_power_w":400}""")?.power)
        status = HttpStatusCode.ServiceUnavailable
        assertNull(read("busy"), "the reading before it is not the grid of now")
        status = HttpStatusCode.OK
        assertEquals(Watt(500), read("""{"active_power_w":500}""")?.power)
    }
}
