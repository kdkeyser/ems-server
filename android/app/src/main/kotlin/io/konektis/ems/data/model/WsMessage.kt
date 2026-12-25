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

/** The car's charge level in %, and when the car measured it (epoch ms; null from an older server). */
data class CarBattery(val soc: Int, val updatedAt: Long?)

@Serializable
enum class Devices { SOLAR, BATTERY, CAR_CHARGER, HEATPUMP, GRID }

@Serializable
enum class ManagerMode { AUTO, MANUAL }

@Serializable
data class Update(val device: Devices, val power: Int)

@Serializable
sealed class Message {
    @Serializable @SerialName("PowerUsageUpdate") data class PowerUsageUpdate(val updates: List<Update>) : Message()
    @Serializable @SerialName("Authenticated") data class Authenticated(val username: String, val canChangeMode: Boolean = true) : Message()
    @Serializable @SerialName("Unauthorized") data class Unauthorized(val username: String) : Message()
    @Serializable @SerialName("ModeUpdate") data class ModeUpdate(val mode: ManagerMode) : Message()
    @Serializable @SerialName("ChargerControlUpdate") data class ChargerControlUpdate(val control: ChargerControl) : Message()
    @Serializable @SerialName("CarStateUpdate") data class CarStateUpdate(val soc: Int?, val updatedAt: Long? = null) : Message()
}

@Serializable
sealed class ClientMessage {
    @Serializable @SerialName("SetCharging") data class SetCharging(val control: ChargerControl) : ClientMessage()
    @Serializable @SerialName("Authenticate") data class Authenticate(val username: String, val password: String) : ClientMessage()
    @Serializable @SerialName("SetMode") data class SetMode(val mode: ManagerMode) : ClientMessage()
}
