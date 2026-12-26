package io.konektis.devices.charger

import io.konektis.devices.Device
import io.konektis.devices.Watt
import kotlinx.serialization.Serializable

/** Whether a car is plugged in / charging, derived from OCPP connector status where available. */
@Serializable
enum class ChargerConnection { NotConnected, Connected, Charging, Unknown }

data class ChargerState(
    val currentPower: Watt,
    val connection: ChargerConnection = ChargerConnection.Unknown
)

interface Charger : Device<ChargerState> {
    suspend fun apply(cmd: ChargerCommand)
}
