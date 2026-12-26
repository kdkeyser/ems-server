// src/test/kotlin/StatusStateTest.kt
package io.konektis

import io.konektis.devices.Watt
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class StatusStateTest {

    @Test
    fun `DeviceHealth Online round-trips through JSON with type discriminator`() {
        val health = DeviceHealth.Online(lastSeenAt = 1748000000000L, powerW = Watt(1800), extraInfo = "62% SoC")
        val json = Json.encodeToString<DeviceHealth>(health)
        assertTrue(json.contains("\"type\":\"online\""), "Expected type discriminator in: $json")
        val decoded = Json.decodeFromString<DeviceHealth>(json)
        assertEquals(health, decoded)
    }

    @Test
    fun `DeviceHealth Offline with null lastSeenAt round-trips through JSON`() {
        val health = DeviceHealth.Offline(lastSeenAt = null, lastError = "Connection refused")
        val json = Json.encodeToString<DeviceHealth>(health)
        assertTrue(json.contains("\"type\":\"offline\""), "Expected type discriminator in: $json")
        val decoded = Json.decodeFromString<DeviceHealth>(json)
        assertEquals(health, decoded)
    }

    @Test
    fun `DeviceHealth Offline with lastSeenAt round-trips through JSON`() {
        val health = DeviceHealth.Offline(lastSeenAt = 1748000000000L, lastError = "Timeout")
        assertEquals(health, Json.decodeFromString<DeviceHealth>(Json.encodeToString<DeviceHealth>(health)))
    }

    @Test
    fun `StatusState with mixed online and offline devices round-trips through JSON`() {
        val state = StatusState(
            devices = listOf(
                DeviceStatus("Grid meter", DeviceHealth.Online(1748000000000L, Watt(-800)), DeviceCategory.GRID),
                DeviceStatus("Webasto", DeviceHealth.Offline(null, "Connection refused"), DeviceCategory.CHARGER)
            ),
            totalSolarW = Watt(3400),
            gridW = Watt(-800),
            batteryW = Watt(300),
            batteryCharge = 62,
            chargerW = Watt(0),
            heatpumpW = Watt(1200)
        )
        assertEquals(state, Json.decodeFromString<StatusState>(Json.encodeToString(state)))
    }

    @Test
    fun `StatusState round-trips a non-null chargerConnection`() {
        val state = StatusState(
            devices = emptyList(),
            totalSolarW = null, gridW = null, batteryW = null,
            batteryCharge = null, chargerW = Watt(0), heatpumpW = null,
            chargerConnection = io.konektis.devices.charger.ChargerConnection.Connected
        )
        assertEquals(state, Json.decodeFromString<StatusState>(Json.encodeToString(state)))
    }
}
