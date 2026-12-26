package io.konektis.ocpp

import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.JsonObject

/*
 * The part of OCPP 1.6J this server uses. Fields we never read are left out and ignored when a charge
 * point sends them. A value we don't know in a field with a default is read as that default, so one
 * vendor-specific sample can't make a whole message unreadable (see OcppService.json).
 */

enum class MessageType(val value: Int) {
    CALL(2),
    CALL_RESULT(3),
    CALL_ERROR(4);

    companion object {
        fun of(value: Int): MessageType? = entries.find { it.value == value }
    }
}

/** What a charge point can ask us. Anything else gets a NotSupported CALL_ERROR. */
enum class InboundAction {
    Authorize,
    BootNotification,
    DataTransfer,
    Heartbeat,
    MeterValues,
    StartTransaction,
    StatusNotification,
    StopTransaction;

    companion object {
        fun of(name: String): InboundAction? = entries.find { it.name == name }
    }
}

/** What we ask a charge point. */
enum class OutboundAction {
    GetConfiguration,
    RemoteStartTransaction,
    RemoteStopTransaction,
    Reset,
    ClearChargingProfile,
    SetChargingProfile,
    TriggerMessage,
}

/** How a call to a charge point ended. */
sealed interface CallResult {
    data class Answered(val payload: JsonObject) : CallResult
    /** The charge point replied with a CALL_ERROR. */
    data class Failed(val reason: String) : CallResult
    data object NotConnected : CallResult
    data object TimedOut : CallResult
}

/** How a command ended: calls whose answer is only a `status`. */
enum class CommandResult { Accepted, Refused, NotConnected, TimedOut }

/** The statuses a charge point answers our commands with. `Unknown`: there was no charging profile to clear. */
enum class CommandStatus { Accepted, Rejected, NotSupported, Unknown }

/** The answer to a command. A status outside [CommandStatus] is read as none, and counts as a refusal. */
@Serializable
data class CommandResponse(val status: CommandStatus? = null)

/** The error codes we answer with. */
enum class ErrorCode { NotSupported, InternalError, SecurityError }

/** The answer to messages that need none. */
@Serializable
data object EmptyResponse

// ---- From the charge point ----

@Serializable
data class BootNotificationRequest(val chargePointVendor: String, val chargePointModel: String)

@Serializable
data class BootNotificationResponse(val status: RegistrationStatus, val currentTime: String, val interval: Int)

enum class RegistrationStatus { Accepted, Pending }

@Serializable
data class HeartbeatResponse(val currentTime: String)

@Serializable
data class AuthorizeRequest(val idTag: String)

@Serializable
data class AuthorizeResponse(val idTagInfo: IdTagInfo)

@Serializable
data class IdTagInfo(val status: AuthorizationStatus)

enum class AuthorizationStatus { Accepted, Blocked, Expired, Invalid, ConcurrentTx }

@Serializable
data class StartTransactionRequest(val connectorId: Int, val idTag: String, val meterStart: Int)

@Serializable
data class StartTransactionResponse(val transactionId: Int, val idTagInfo: IdTagInfo)

@Serializable
data class StopTransactionRequest(val transactionId: Int, val meterStop: Int, val reason: Reason? = null)

@Serializable
data class StopTransactionResponse(val idTagInfo: IdTagInfo)

enum class Reason {
    EmergencyStop, EVDisconnected, HardReset, Local, Other, PowerLoss, Reboot, Remote, SoftReset, UnlockCommand, DeAuthorized,
}

@Serializable
data class StatusNotificationRequest(val connectorId: Int, val status: ChargePointStatus)

/** Also shown by the web app (WireNamesTest). */
enum class ChargePointStatus {
    Available, Preparing, Charging, SuspendedEVSE, SuspendedEV, Finishing, Reserved, Unavailable, Faulted,
}

@Serializable
data class MeterValuesRequest(val connectorId: Int, val transactionId: Int? = null, val meterValue: List<MeterValue>)

@Serializable
data class MeterValue(val sampledValue: List<SampledValue>)

/** Without a [measurand] OCPP means the energy register; without a [unit], Wh. Neither is power. */
@Serializable
data class SampledValue(
    val value: String,
    val measurand: Measurand? = null,
    val phase: Phase? = null,
    val unit: UnitOfMeasure? = null,
)

/** Only power is read. Every other measurand, standard or a vendor's own, is read as none. */
@Serializable
enum class Measurand {
    @SerialName("Power.Active.Import") PowerActiveImport,
}

/** [line]: the phase conductor a per-phase power sample belongs to; null for neutral and between two phases. */
@Serializable
enum class Phase(val line: Int?) {
    L1(1), L2(2), L3(3), N(null),
    @SerialName("L1-N") L1N(1),
    @SerialName("L2-N") L2N(2),
    @SerialName("L3-N") L3N(3),
    @SerialName("L1-L2") L1L2(null),
    @SerialName("L2-L3") L2L3(null),
    @SerialName("L3-L1") L3L1(null),
}

/** The units power comes in. Any other unit is read as none, which for power means W. */
enum class UnitOfMeasure { W, kW }

@Serializable
data class DataTransferResponse(val status: DataTransferStatus)

enum class DataTransferStatus { UnknownVendorId }

// ---- To the charge point ----

@Serializable
data class GetConfigurationRequest(val key: List<String>? = null)

@Serializable
data class GetConfigurationResponse(val configurationKey: List<ConfigurationKey>? = null)

@Serializable
data class ConfigurationKey(val key: String, val value: String? = null)

@Serializable
data class RemoteStartTransactionRequest(val connectorId: Int? = null, val idTag: String)

@Serializable
data class RemoteStopTransactionRequest(val transactionId: Int)

@Serializable
data class ResetRequest(val type: ResetType)

/** Asks for a message the charge point otherwise sends by itself, for all its connectors. */
@Serializable
data class TriggerMessageRequest(val requestedMessage: InboundAction)

enum class ResetType { Hard, Soft }

@Serializable
data class ChargingProfile(
    val chargingProfileId: Int,
    val stackLevel: Int,
    val chargingProfilePurpose: ChargingProfilePurposeType,
    val chargingProfileKind: ChargingProfileKindType,
    val chargingSchedule: ChargingSchedule,
)

@Serializable
data class ChargingSchedule(val chargingRateUnit: ChargingRateUnitType, val chargingSchedulePeriod: List<ChargingSchedulePeriod>)

@Serializable
data class ChargingSchedulePeriod(val startPeriod: Int, val limit: Double)

enum class ChargingProfilePurposeType { ChargePointMaxProfile, TxDefaultProfile, TxProfile }

enum class ChargingProfileKindType { Absolute, Recurring, Relative }

enum class ChargingRateUnitType { W, A }

@Serializable
data class SetChargingProfileRequest(val connectorId: Int, val csChargingProfiles: ChargingProfile)

/** Without a [connectorId]: every profile of the charge point. */
@Serializable
data class ClearChargingProfileRequest(val connectorId: Int? = null)
