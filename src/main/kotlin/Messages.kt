package io.konektis

import io.konektis.devices.Ampere
import io.konektis.ems.AmpRange
import kotlinx.serialization.*
import kotlinx.serialization.json.*

// NOTE: every sealed subclass below pins an explicit @SerialName. kotlinx-serialization
// otherwise defaults the polymorphic "type" discriminator to the fully-qualified class name,
// which differs between this server (io.konektis) and the Android app
// (io.konektis.ems.data.model) and would make cross-process control messages fail to decode.
// These names MUST stay in sync with the app's WsMessage.kt.

@Serializable
enum class ChargerMode { SOLAR, FIXED }

@Serializable
data class ChargerControl(
    val mode: ChargerMode = ChargerMode.SOLAR,
    val fixedAmps: Ampere = Ampere(16),
    val charging: Boolean = true,
)

@Serializable
enum class ManagerMode { AUTO, MANUAL }

@Serializable
sealed class Message {
    // Messages from server
    @Serializable @SerialName("Authenticated")
    /** [canChangeMode]: whether this user may switch between automatic and manual. */
    data class Authenticated(val username: String, val canChangeMode: Boolean) : Message()
    @Serializable @SerialName("Unauthorized")
    data class Unauthorized(val username: String) : Message()
    @Serializable @SerialName("ModeUpdate")
    data class ModeUpdate(val mode: ManagerMode) : Message()
    @Serializable @SerialName("ChargerControlUpdate")
    /** [amps]: what the fixed current may be; null without a charger. */
    data class ChargerControlUpdate(val control: ChargerControl, val amps: AmpRange? = null) : Message()
    @Serializable @SerialName("CarStateUpdate")
    /** [updatedAt]: when the car measured it, in epoch milliseconds. The level can be days old. */
    data class CarStateUpdate(val soc: Int?, val updatedAt: Long? = null) : Message()
}

@Serializable
sealed class ClientMessage {
    // Messages from client
    @Serializable @SerialName("SetCharging")
    data class SetCharging(val control: ChargerControl) : ClientMessage()
    @Serializable @SerialName("Authenticate")
    data class Authenticate(val username : String, val password: String) : ClientMessage()
    @Serializable @SerialName("SetMode")
    data class SetMode(val mode: ManagerMode) : ClientMessage()
}

fun deserializeClientMessage(json: String): ClientMessage {
    return Json.decodeFromString<ClientMessage>(json)
}
