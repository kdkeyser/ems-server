package io.konektis.ems.data.model

import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable

@Serializable
sealed class DeviceHealth {
    @Serializable @SerialName("online")
    data class Online(
        val lastSeenAt: Long,
        val powerW: Int,
        val extraInfo: String? = null,
        /** Battery SoC as a typed percentage. Mirrors the server field; null for non-battery devices. */
        val batterySoc: Int? = null
    ) : DeviceHealth()

    @Serializable @SerialName("offline")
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

/** Solar power compared with what the house uses. */
@Serializable
enum class SpareLevel {
    @SerialName("excess") EXCESS,
    @SerialName("balanced") BALANCED,
    @SerialName("short") SHORT,
}

/** Whether there is solar power to spare for starting a machine. The server decides. */
@Serializable
sealed class Spare {
    @Serializable @SerialName("known")
    data class Known(
        val watts: Int,
        val enough: Boolean,
        /** Server 1.4.0 only told whether there is enough. */
        val level: SpareLevel = if (enough) SpareLevel.EXCESS else SpareLevel.BALANCED,
    ) : Spare()

    @Serializable @SerialName("unknown")
    data object Unknown : Spare()
}

/** The highest quarter-hour of import this month. The server decides when there is an [expectedW]: only while a new peak is coming. */
@Serializable
data class GridPeak(val monthW: Int, val monthAt: Long? = null, val expectedW: Int? = null)

/** What is on its way: both can take a minute. */
@Serializable
enum class ChargerChange {
    /** A session has just begun, and the car takes no power yet. */
    @SerialName("starting") STARTING,
    /** The charger was asked to end the session, and hasn't yet. */
    @SerialName("stopping") STOPPING,
}

@Serializable
data class StatusState(
    val devices: List<DeviceStatus>,
    val totalSolarW: Int?,
    val gridW: Int?,
    val batteryW: Int?,
    val batteryCharge: Int?,
    val chargerW: Int?,
    val heatpumpW: Int?,
    val chargerConnection: ChargerConnection? = null,
    /** Null without solar panels, or from a server that is older than this. */
    val spare: Spare? = null,
    /** Null when the grid meter doesn't keep it, or from an older server. */
    val peak: GridPeak? = null,
    /** The heat pump is asked to use left-over sun for hot water. An older server never says so. */
    val storingHeat: Boolean = false,
    /** Null while nothing is on its way, or from an older server. */
    val chargerChange: ChargerChange? = null,
)
