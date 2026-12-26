package io.konektis

import io.konektis.devices.Watt
import io.konektis.devices.charger.ChargerConnection
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable

/** The kinds of device in the status feed. */
@Serializable
enum class DeviceCategory {
    @SerialName("grid") GRID,
    @SerialName("solar") SOLAR,
    @SerialName("charger") CHARGER,
    @SerialName("battery") BATTERY,
    @SerialName("heatpump") HEAT_PUMP,
}

@Serializable
sealed class DeviceHealth {
    @Serializable
    @SerialName("online")
    data class Online(
        val lastSeenAt: Long,
        val powerW: Watt,
        /** Only for showing to people. */
        val extraInfo: String? = null,
        val batterySoc: Int? = null,
    ) : DeviceHealth()

    @Serializable
    @SerialName("offline")
    data class Offline(
        val lastSeenAt: Long? = null,
        val lastError: String? = null
    ) : DeviceHealth()
}

@Serializable
data class DeviceStatus(
    val name: String,
    val health: DeviceHealth,
    val category: DeviceCategory
)

@Serializable
data class StatusState(
    val devices: List<DeviceStatus>,
    val totalSolarW: Watt?,
    val gridW: Watt?,
    val batteryW: Watt?,
    val batteryCharge: Int?,
    val chargerW: Watt?,
    val heatpumpW: Watt?,
    val chargerConnection: ChargerConnection? = null
)
