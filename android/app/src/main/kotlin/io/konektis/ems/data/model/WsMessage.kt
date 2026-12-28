package io.konektis.ems.data.model

import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable

// NOTE: @SerialName on every sealed subclass MUST match the server's Messages.kt. Without it,
// kotlinx-serialization derives the polymorphic "type" discriminator from the fully-qualified
// class name, which differs between this package (io.konektis.ems.data.model) and the server
// (io.konektis) — control messages would then fail to decode server-side.

@Serializable enum class ChargerMode { SOLAR, FIXED }

@Serializable
data class ChargerControl(
    val mode: ChargerMode = ChargerMode.SOLAR,
    val fixedAmps: Int = 16,
    val charging: Boolean = true,
)

/** What the fixed current may be, in whole amps. An older server doesn't say; it then is what most chargers can do. */
@Serializable
data class AmpRange(val min: Int = 6, val max: Int = 32)

/** The car's charge level in %, and when the car measured it (epoch ms; null from an older server). */
data class CarBattery(val soc: Int, val updatedAt: Long?)

/** [name]: null when nobody gave the car one. [linkLost]: its maker can't be reached, so no new level comes. An older server tells neither. */
data class Car(val name: String? = null, val battery: CarBattery? = null, val linkLost: Boolean = false)

@Serializable
enum class ManagerMode { AUTO, MANUAL }

/** What Home shows a circle of, by its name on the server. */
@Serializable
enum class DayItem {
    @SerialName("solar") SOLAR,
    @SerialName("grid") GRID,
    @SerialName("battery") BATTERY,
    @SerialName("house") HOUSE,
    @SerialName("charger") CHARGER,
    @SerialName("heatpump") HEAT_PUMP,
}

/** What History shows at once, by its name on the server. */
@Serializable
enum class HistoryPeriod {
    @SerialName("day") DAY,
    @SerialName("week") WEEK,
    @SerialName("month") MONTH,
    @SerialName("year") YEAR,
}

/** One item during the day, or month of a year, that starts on [date]. */
@Serializable
data class ItemEnergy(
    val date: String,
    /** What was produced, imported, charged or used. Null: no readings, or no such device. */
    val positiveWh: Int?,
    /** What was exported or discharged. Null for the items that go one way. */
    val negativeWh: Int? = null,
    /** Above 0, the house used more than [positiveWh]: it wasn't known all the time. */
    val missingMinutes: Int = 0,
)

/** One item during one day: average watts per step, from midnight at home. Signs are those of [StatusState]. */
@Serializable
data class DayPower(
    /** Seconds since 1970. */
    val from: Long,
    val stepSeconds: Int,
    /** Null: no reading, or not yet. */
    val watts: List<Int?>,
    /** Everything above zero, such as import. Null without a single reading. */
    val positiveWh: Int?,
    /** Everything below zero, such as export; itself a positive number. */
    val negativeWh: Int?,
    /** Above 0, the house used more than [positiveWh]: it wasn't known all the time. */
    val missingMinutes: Int = 0,
)

@Serializable
sealed class Message {
    @Serializable @SerialName("Authenticated") data class Authenticated(val username: String, val canChangeMode: Boolean = false, val hasHistory: Boolean = false, val hasPeriods: Boolean = false) : Message()
    @Serializable @SerialName("Unauthorized") data class Unauthorized(val username: String) : Message()
    @Serializable @SerialName("ModeUpdate") data class ModeUpdate(val mode: ManagerMode) : Message()
    @Serializable @SerialName("ChargerControlUpdate") data class ChargerControlUpdate(val control: ChargerControl, val amps: AmpRange? = null) : Message()
    @Serializable @SerialName("CarStateUpdate") data class CarStateUpdate(val soc: Int?, val updatedAt: Long? = null, val name: String? = null, val linkLost: Boolean = false) : Message()
    /** [day] is null when the server can't read its history. */
    @Serializable @SerialName("DayUpdate") data class DayUpdate(val item: DayItem, val date: String, val day: DayPower?) : Message()
    /** [bars] is null when the server can't read its history. */
    @Serializable @SerialName("EnergyUpdate") data class EnergyUpdate(val item: DayItem, val period: HistoryPeriod, val date: String, val bars: List<ItemEnergy>?) : Message()
}

@Serializable
sealed class ClientMessage {
    @Serializable @SerialName("SetCharging") data class SetCharging(val control: ChargerControl) : ClientMessage()
    @Serializable @SerialName("Authenticate") data class Authenticate(val username: String, val password: String) : ClientMessage()
    @Serializable @SerialName("SetMode") data class SetMode(val mode: ManagerMode) : ClientMessage()
    /** Only for a server with [Message.Authenticated.hasHistory]; an older one ends the connection. */
    @Serializable @SerialName("GetDay") data class GetDay(val item: DayItem, val date: String) : ClientMessage()
    /** Only for a server with [Message.Authenticated.hasPeriods]. */
    @Serializable @SerialName("GetEnergy") data class GetEnergy(val item: DayItem, val period: HistoryPeriod, val date: String) : ClientMessage()
}
