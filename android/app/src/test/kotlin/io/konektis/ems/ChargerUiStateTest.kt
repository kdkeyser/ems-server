package io.konektis.ems

import io.konektis.ems.data.model.ChargerConnection
import io.konektis.ems.data.model.DeviceCategory
import io.konektis.ems.data.model.StatusState
import io.konektis.ems.ui.charger.ChargerUiState
import io.konektis.ems.ui.charger.chargerUiState
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

class ChargerUiStateTest {
    @Test fun `maps connection to ui state`() {
        assertEquals(ChargerUiState.NO_CAR, chargerUiState(ChargerConnection.NotConnected))
        assertEquals(ChargerUiState.CONNECTED_IDLE, chargerUiState(ChargerConnection.Connected))
        assertEquals(ChargerUiState.CHARGING, chargerUiState(ChargerConnection.Charging))
        assertEquals(ChargerUiState.CONTROLS_FALLBACK, chargerUiState(ChargerConnection.Unknown))
        assertEquals(ChargerUiState.CONTROLS_FALLBACK, chargerUiState(null))
    }

    @Test fun `parses connection names and tolerates junk`() {
        assertEquals(ChargerConnection.Charging, connection("\"Charging\""))
        assertEquals(ChargerConnection.Unknown, connection("\"bogus\""))
        assertNull(connection("null"))
    }

    private fun connection(json: String): ChargerConnection? =
        kotlinx.serialization.json.Json.decodeFromString<StatusState>(status("grid", json)).chargerConnection

    private fun status(category: String, connection: String) =
        """{"devices":[{"name":"X","health":{"type":"offline"},"category":"$category"}],"totalSolarW":null,"gridW":null,""" +
            """"batteryW":null,"batteryCharge":null,"chargerW":null,"heatpumpW":null,"chargerConnection":$connection}"""

    @Test fun `a kind of device added later does not break the connection`() {
        for ((name, expected) in DeviceCategory.entries.associateBy { it.wire } + ("windmill" to DeviceCategory.UNKNOWN))
            assertEquals(expected, kotlinx.serialization.json.Json.decodeFromString<StatusState>(status(name, "null")).devices.single().category)
    }
}
