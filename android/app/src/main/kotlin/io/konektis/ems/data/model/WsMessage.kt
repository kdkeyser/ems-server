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

@Serializable
enum class ManagerMode { AUTO, MANUAL }

@Serializable
sealed class Message {
    @Serializable @SerialName("Authenticated") data class Authenticated(val username: String, val canChangeMode: Boolean = false) : Message()
    @Serializable @SerialName("Unauthorized") data class Unauthorized(val username: String) : Message()
    @Serializable @SerialName("ModeUpdate") data class ModeUpdate(val mode: ManagerMode) : Message()
    @Serializable @SerialName("ChargerControlUpdate") data class ChargerControlUpdate(val control: ChargerControl, val amps: AmpRange? = null) : Message()
    @Serializable @SerialName("CarStateUpdate") data class CarStateUpdate(val soc: Int?, val updatedAt: Long? = null) : Message()
}

@Serializable
sealed class ClientMessage {
    @Serializable @SerialName("SetCharging") data class SetCharging(val control: ChargerControl) : ClientMessage()
    @Serializable @SerialName("Authenticate") data class Authenticate(val username: String, val password: String) : ClientMessage()
    @Serializable @SerialName("SetMode") data class SetMode(val mode: ManagerMode) : ClientMessage()
}
