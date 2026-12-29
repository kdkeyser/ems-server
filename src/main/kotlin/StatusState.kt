package io.konektis

import io.konektis.devices.Watt
import io.konektis.devices.charger.ChargerChange
import io.konektis.devices.charger.ChargerConnection
import io.konektis.ems.GridPeak
import io.konektis.ems.Spare
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.combine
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
    val chargerConnection: ChargerConnection? = null,
    /** Null without solar panels. */
    val spare: Spare? = null,
    /** Null when the grid meter doesn't keep it. */
    val peak: GridPeak? = null,
    /** The heat pump is asked to use left-over sun for hot water. Whether it does shows in its power. */
    val storingHeat: Boolean = false,
    /** Null while nothing is on its way. */
    val chargerChange: ChargerChange? = null,
)

/** Adds what the energy manager says about the power to spare, the peak of the month and storing heat; the readings themselves come from the DataCollector. */
fun withAdvice(status: Flow<StatusState?>, spare: Flow<Spare?>, peak: Flow<GridPeak?>, storingHeat: Flow<Boolean>): Flow<StatusState?> =
    combine(status, spare, peak, storingHeat) { statusNow, spareNow, peakNow, storingNow -> statusNow?.copy(spare = spareNow, peak = peakNow, storingHeat = storingNow) }
