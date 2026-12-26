package io.konektis.cardata

import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable

/** How the connection to the car's maker is doing, for the Configuration page. */
@Serializable
sealed interface CarState {
    @Serializable @SerialName("off")
    data object Off : CarState

    @Serializable @SerialName("connecting")
    data object Connecting : CarState

    /** Someone must open [url], when BMW gave a safe one, and enter [code] before [expiresAt] (epoch ms). */
    @Serializable @SerialName("approval_needed")
    data class ApprovalNeeded(val url: String?, val code: String, val expiresAt: Long) : CarState

    @Serializable @SerialName("connected")
    data object Connected : CarState

    /** The last attempt failed or the connection dropped; the next attempt follows by itself. */
    @Serializable @SerialName("retrying")
    data object Retrying : CarState

    /** Stopped until someone asks to try again or the car's settings change. */
    @Serializable @SerialName("failed")
    data class Failed(val reason: CarFailure) : CarState
}

@Suppress("EnumEntryName")
@Serializable
enum class CarFailure { approval_expired, login_refused, error }

/** Trying again by ourselves won't help: this needs a person. */
class CarLoginException(val reason: CarFailure, message: String) : Exception(message)

/** One connection for one set of settings. [run] keeps it going by itself, and only ends by throwing. */
fun interface CarConnection {
    suspend fun run(onMessage: suspend (String) -> Unit)
}
