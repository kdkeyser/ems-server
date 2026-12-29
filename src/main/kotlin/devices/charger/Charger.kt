package io.konektis.devices.charger

import io.konektis.devices.Device
import io.konektis.devices.Watt
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable

/** Whether a car is plugged in / charging, derived from OCPP connector status where available. */
@Serializable
enum class ChargerConnection { NotConnected, Connected, Charging, Unknown }

/** What is on its way: both can take a minute. */
@Serializable
enum class ChargerChange {
    /** A session has just begun, and the car takes no power yet. */
    @SerialName("starting") STARTING,
    /** The charger was asked to end the session, and hasn't yet. */
    @SerialName("stopping") STOPPING,
}

data class ChargerState(
    val currentPower: Watt,
    val connection: ChargerConnection = ChargerConnection.Unknown,
    /** Only for showing to people. */
    val change: ChargerChange? = null,
)

interface Charger : Device<ChargerState> {
    suspend fun apply(cmd: ChargerCommand)
}
