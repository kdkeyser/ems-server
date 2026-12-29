package io.konektis.ocpp

import io.klogging.Klogging
import io.konektis.GlobalTimeSource
import io.konektis.config.OcppConfig
import io.konektis.ocpp.db.*
import io.ktor.websocket.*
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.*
import java.time.Instant
import java.time.ZoneOffset
import java.time.format.DateTimeFormatter
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicInteger
import kotlin.time.ComparableTimeMark
import kotlin.time.Duration.Companion.seconds

// ---- Live (in-memory) state ----

/** A power sample plus the monotonic moment it arrived, for staleness checks. */
data class PowerReading(val watts: Int, val at: ComparableTimeMark)

/** What one connector last reported. Never changed, only replaced: the control loop reads it from other threads. */
data class ConnectorState(
    val connectorId: Int,
    /** Null until the charge point reports it on this connection. */
    val status: ChargePointStatus? = null,
    val currentTransactionId: Int? = null,
    /** Of the last transaction that began on this connection. */
    val transactionStartedAt: ComparableTimeMark? = null,
    val lastPower: PowerReading? = null,
)

private enum class Question { STATUS, CAPABILITIES }

/** One connection of a charge point. Written by its socket's thread and read by the control loop. */
private class ChargePointSession(
    val chargePointId: String,
    val session: DefaultWebSocketSession,
    @Volatile var vendor: String? = null,
    @Volatile var model: String? = null,
    @Volatile var smartChargingSupported: Boolean = false,
    @Volatile var powerImportSeen: Boolean = false,
    @Volatile var registrationStatus: RegistrationStatus = RegistrationStatus.Pending,
) {
    val connectors = ConcurrentHashMap<Int, ConnectorState>()
    /** What to ask once the charge point's current message is answered. See [OcppService.answered]. */
    @Volatile var askNext: Question? = Question.STATUS
    /** Meter readings sent before the end of a transaction can arrive after it. */
    @Volatile var lastEndedTransactionId: Int? = null

    fun changeConnector(connectorId: Int, change: (ConnectorState) -> ConnectorState) {
        connectors.compute(connectorId) { id, state -> change(state ?: ConnectorState(id)) }
    }
}

// ---- Serializable view models pushed to the webpage ----

@Serializable
data class OcppState(val chargePoints: List<OcppChargePointView>)

@Serializable
data class OcppChargePointView(
    val chargePointId: String,
    val online: Boolean,
    val vendor: String?,
    val model: String?,
    val smartChargingSupported: Boolean,
    val powerReadable: Boolean,
    val connectors: List<OcppConnectorView>,
)

@Serializable
data class OcppConnectorView(val connectorId: Int, val status: ChargePointStatus?, val powerW: Int?, val transactionId: Int?)

class OcppService(
    private val chargePoints: ChargePointStore,
    private val idTags: IdTagStore,
    private val transactions: TransactionStore,
    /** Read at every use, so a saved change applies from the next message on. */
    private val options: () -> OcppConfig,
) : Klogging {
    /** Fixed options, for callers without a changing configuration. */
    constructor(chargePoints: ChargePointStore, idTags: IdTagStore, transactions: TransactionStore, options: OcppConfig) :
        this(chargePoints, idTags, transactions, { options })

    private val config: OcppConfig get() = options()

    private val sessions = ConcurrentHashMap<String, ChargePointSession>()
    private class PendingCall(val connection: DefaultWebSocketSession, val answer: CompletableDeferred<CallResult>)
    private val pending = ConcurrentHashMap<String, PendingCall>()
    private val transactionIdCounter = AtomicInteger(1)
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)

    private val _stateFlow = MutableStateFlow(OcppState(emptyList()))
    val stateFlow: StateFlow<OcppState> = _stateFlow.asStateFlow()

    /**
     * Reads what chargers really send: unknown fields are skipped, and an unknown value in a field with a
     * default becomes that default. Writes what the OCPP schema allows: no nulls.
     */
    val json = Json { ignoreUnknownKeys = true; coerceInputValues = true; explicitNulls = false }

    fun initStores() {
        chargePoints.init(); idTags.init(); transactions.init()
        transactionIdCounter.set(transactions.maxTransactionId() + 1)
        // The EMS authorises its own RemoteStartTransactions with this tag; seed it so charging
        // keeps working even when acceptUnknownIdTags is turned off.
        runBlocking { if (idTags.get(EMS_ID_TAG) == null) idTags.put(EMS_ID_TAG, AuthorizationStatus.Accepted) }
    }

    suspend fun registerSession(chargePointId: String, session: DefaultWebSocketSession) {
        // Restore persisted facts: a charge point reconnecting without a fresh BootNotification
        // (OCPP only requires one per reboot) must not lose its SmartCharging capability — the
        // EMS would keep opening transactions but silently stop sending charging profiles.
        val persisted = chargePoints.get(chargePointId)
        sessions[chargePointId] = ChargePointSession(chargePointId, session).apply {
            if (persisted != null) {
                vendor = persisted.vendor
                model = persisted.model
                smartChargingSupported = persisted.smartChargingSupported
                powerImportSeen = persisted.powerImportSeen
            }
        }
        logger.info("Registered charge point $chargePointId")
        recomputeState()
    }

    /**
     * A message of the charge point on [session] was answered. Only now may we ask something: OCPP wants the
     * BootNotification settled first, and a Webasto Unite that was asked earlier kept dropping the connection.
     */
    suspend fun answered(chargePointId: String, session: DefaultWebSocketSession) {
        val current = sessions[chargePointId]?.takeIf { it.session === session } ?: return
        val question = current.askNext ?: return
        current.askNext = null
        when (question) {
            Question.CAPABILITIES -> probeCapabilities(chargePointId)
            // After a boot it reports its status by itself, after a lost connection it may not.
            Question.STATUS ->
                if (current.connectors.values.none { it.status != null } && isCallAllowed(chargePointId)) scope.launch { requestStatus(chargePointId) }
        }
    }

    suspend fun unregisterSession(chargePointId: String, session: DefaultWebSocketSession) {
        // No answer can come any more; don't let the control loop wait for one.
        pending.values.filter { it.connection === session }.forEach { it.answer.complete(CallResult.NotConnected) }
        // Only evict the session this connection registered: on a quick reconnect the new
        // connection has already replaced the map entry, and the old handler's close must
        // not remove it — that would leave a connected charger invisible to the EMS.
        val current = sessions[chargePointId]
        if (current?.session !== session) {
            logger.info("Ignoring close of a superseded connection for $chargePointId")
            return
        }
        sessions.remove(chargePointId, current)
        logger.info("Unregistered charge point $chargePointId")
        recomputeState()
    }

    suspend fun handleBootNotification(chargePointId: String, request: BootNotificationRequest): BootNotificationResponse {
        logger.info("BootNotification $chargePointId vendor=${request.chargePointVendor} model=${request.chargePointModel}")
        val known = chargePoints.get(chargePointId) != null
        chargePoints.recordBoot(chargePointId, request.chargePointVendor, request.chargePointModel)
        val existing = chargePoints.get(chargePointId)
        val accepted = when {
            existing?.accepted == true -> true
            // Only for one never seen before: an admin may have revoked a known one.
            !known && config.acceptUnknownChargePoints -> { chargePoints.setAccepted(chargePointId, true); true }
            else -> false
        }
        val status = if (accepted) RegistrationStatus.Accepted else RegistrationStatus.Pending
        sessions[chargePointId]?.apply {
            vendor = request.chargePointVendor
            model = request.chargePointModel
            registrationStatus = status
            smartChargingSupported = existing?.smartChargingSupported ?: false
            powerImportSeen = existing?.powerImportSeen ?: false
            askNext = Question.CAPABILITIES.takeIf { accepted && config.autoProbeOnBoot }
        }
        recomputeState()
        return BootNotificationResponse(status, currentTimestamp(), config.heartbeatInterval)
    }

    fun handleHeartbeat(): HeartbeatResponse = HeartbeatResponse(currentTimestamp())

    suspend fun handleAuthorize(request: AuthorizeRequest): AuthorizeResponse =
        AuthorizeResponse(IdTagInfo(status = authorizeTag(request.idTag)))

    private suspend fun authorizeTag(idTag: String): AuthorizationStatus {
        if (idTag.isBlank()) return AuthorizationStatus.Invalid
        val record = idTags.get(idTag)
        return when {
            record != null && record.status == AuthorizationStatus.Accepted && record.expiresAt?.isBefore(Instant.now()) == true ->
                AuthorizationStatus.Expired
            record != null -> record.status
            config.acceptUnknownIdTags -> AuthorizationStatus.Accepted
            else -> AuthorizationStatus.Invalid
        }
    }

    suspend fun handleStartTransaction(chargePointId: String, request: StartTransactionRequest): StartTransactionResponse {
        val transactionId = transactionIdCounter.getAndIncrement()
        val auth = authorizeTag(request.idTag)
        // Per OCPP 1.6 a transactionId is always returned, but a non-Accepted idTagInfo means the
        // charge point must not deliver energy — so don't track it as a live charging session either.
        if (auth == AuthorizationStatus.Accepted) {
            // Stored now, not at the stop: the stop may arrive on another connection, or after a restart.
            transactions.start(transactionId, chargePointId, request.connectorId, request.idTag, request.meterStart, System.currentTimeMillis())
            sessions[chargePointId]?.changeConnector(request.connectorId) {
                // The last reading is of an earlier session. Its age would make the charger look like it stopped reporting.
                it.copy(currentTransactionId = transactionId, status = ChargePointStatus.Charging, transactionStartedAt = GlobalTimeSource.source.markNow(), lastPower = null)
            }
            recomputeState()
        }
        return StartTransactionResponse(transactionId, IdTagInfo(status = auth))
    }

    suspend fun handleStopTransaction(chargePointId: String, request: StopTransactionRequest): StopTransactionResponse {
        // Clear the connector's live transaction whether or not we recorded its start: a transaction
        // recovered from MeterValues (one we never issued) still set currentTransactionId, and must be
        // cleared so a fresh session can start later.
        sessions[chargePointId]?.let { s ->
            s.lastEndedTransactionId = request.transactionId
            s.connectors.values.filter { it.currentTransactionId == request.transactionId }.forEach { connector ->
                // The car is still there until the charge point says otherwise.
                s.changeConnector(connector.connectorId) {
                    it.copy(
                        currentTransactionId = null,
                        status = if (it.status == ChargePointStatus.Charging) ChargePointStatus.Finishing else it.status,
                    )
                }
            }
        }
        if (!transactions.stop(request.transactionId, chargePointId, request.meterStop, System.currentTimeMillis(), request.reason))
            logger.info("StopTransaction {tx} from {cp}: its start was never recorded", request.transactionId, chargePointId)
        recomputeState()
        return StopTransactionResponse(IdTagInfo(status = AuthorizationStatus.Accepted))
    }

    suspend fun handleStatusNotification(chargePointId: String, request: StatusNotificationRequest): EmptyResponse {
        sessions[chargePointId]?.let { s ->
            if (request.status == ChargePointStatus.Available) {
                // Free, so nothing is running, also when the end was never reported.
                s.connectors[request.connectorId]?.currentTransactionId?.let { s.lastEndedTransactionId = it }
                s.changeConnector(request.connectorId) { it.copy(status = request.status, currentTransactionId = null) }
            } else s.changeConnector(request.connectorId) { it.copy(status = request.status) }
        }
        recomputeState()
        return EmptyResponse
    }

    suspend fun handleMeterValues(chargePointId: String, request: MeterValuesRequest): EmptyResponse {
        val s = sessions[chargePointId]
        val powerW = activePowerW(request)
        // Recover a transaction the charger never re-announced: when it was already running while this
        // server (re)started or the socket reconnected, StartTransaction is not replayed, but MeterValues
        // still carry the id. Without this, currentTransactionId stays null and the EMS keeps (uselessly)
        // retrying RemoteStartTransaction — rejected by the charger — while the car charges fine.
        s?.changeConnector(request.connectorId) {
            it.copy(
                currentTransactionId = request.transactionId?.takeIf { id -> id != s.lastEndedTransactionId } ?: it.currentTransactionId,
                lastPower = powerW?.let { watts -> PowerReading(watts, GlobalTimeSource.source.markNow()) } ?: it.lastPower,
            )
        }
        // A recovered (charger-issued) id may be at/above our counter; bump it so the next
        // StartTransaction cannot hand out a duplicate id.
        request.transactionId?.let { txId -> transactionIdCounter.updateAndGet { maxOf(it, txId + 1) } }

        if (powerW != null && s != null && !s.powerImportSeen) {
            s.powerImportSeen = true
            chargePoints.setPowerImportSeen(chargePointId, true)
        }
        recomputeState()
        return EmptyResponse
    }

    /** We know no vendor's own messages. */
    fun handleDataTransfer(): DataTransferResponse = DataTransferResponse(DataTransferStatus.UnknownVendorId)

    suspend fun recentTransactions(limit: Int): List<TransactionRecord> = transactions.recent(limit)

    /** Latest active-power reading with its arrival time, for staleness checks. */
    fun latestPowerReading(chargePointId: String, connectorId: Int): PowerReading? =
        sessions[chargePointId]?.connectors?.get(connectorId)?.lastPower

    /** Latest known OCPP connector status, or null if the charge point/connector is unknown. */
    fun connectorStatus(chargePointId: String, connectorId: Int): ChargePointStatus? =
        sessions[chargePointId]?.connectors?.get(connectorId)?.status

    /** Open transaction id on a connector, or null when no transaction is running. */
    fun activeTransactionId(chargePointId: String, connectorId: Int): Int? =
        sessions[chargePointId]?.connectors?.get(connectorId)?.currentTransactionId

    /** When the last transaction began, or null when it already ran before the charge point connected. */
    fun transactionStartedAt(chargePointId: String, connectorId: Int): ComparableTimeMark? =
        sessions[chargePointId]?.connectors?.get(connectorId)?.transactionStartedAt

    /** True when the charge point is connected and advertised SmartCharging support. */
    fun isPowerControlCapable(chargePointId: String): Boolean =
        sessions[chargePointId]?.smartChargingSupported == true

    /** True when actions beyond BootNotification/Heartbeat may be processed: the charge point was
     *  accepted in this session, or is persisted as accepted (covers reconnects without a fresh boot). */
    suspend fun isCallAllowed(chargePointId: String): Boolean {
        if (sessions[chargePointId]?.registrationStatus == RegistrationStatus.Accepted) return true
        return chargePoints.get(chargePointId)?.accepted == true
    }

    suspend fun listChargePoints() = chargePoints.all()
    suspend fun setChargePointAccepted(id: String, accepted: Boolean) {
        chargePoints.setAccepted(id, accepted)
        sessions[id]?.registrationStatus = if (accepted) RegistrationStatus.Accepted else RegistrationStatus.Pending
    }
    /** Whether idTags that are not listed may charge too. */
    val acceptsUnknownIdTags: Boolean get() = config.acceptUnknownIdTags

    suspend fun listIdTags() = idTags.all()
    /** [expiresAt]: from then on the tag is answered as expired. */
    suspend fun putIdTag(idTag: String, status: AuthorizationStatus, expiresAt: Instant? = null) = idTags.put(idTag, status, expiresAt)
    suspend fun deleteIdTag(idTag: String) = idTags.delete(idTag)

    /** Update SmartCharging support from a GetConfiguration reply (SupportedFeatureProfiles). */
    suspend fun applyCapabilityProbe(chargePointId: String, response: GetConfigurationResponse) {
        val profiles = response.configurationKey
            ?.firstOrNull { it.key == "SupportedFeatureProfiles" }?.value ?: ""
        val smartCharging = profiles.contains("SmartCharging", ignoreCase = true)
        val s = sessions[chargePointId]
        s?.smartChargingSupported = smartCharging
        chargePoints.setSmartChargingSupported(chargePointId, smartCharging)
        recomputeState()
    }

    /** Probe SmartCharging support in the background after boot. */
    fun probeCapabilities(chargePointId: String) {
        scope.launch {
            val resp = getConfiguration(chargePointId, listOf("SupportedFeatureProfiles"))
            if (resp != null) applyCapabilityProbe(chargePointId, resp)
        }
    }

    private fun recomputeState() {
        _stateFlow.value = OcppState(
            sessions.values.map { s ->
                OcppChargePointView(
                    chargePointId = s.chargePointId,
                    online = true,
                    vendor = s.vendor,
                    model = s.model,
                    smartChargingSupported = s.smartChargingSupported,
                    powerReadable = s.powerImportSeen,
                    connectors = s.connectors.values.map { c ->
                        OcppConnectorView(c.connectorId, c.status, c.lastPower?.watts, c.currentTransactionId)
                    }.sortedBy { it.connectorId },
                )
            }.sortedBy { it.chargePointId },
        )
    }

    /** Send a CALL to a charge point and await the answer. */
    suspend fun sendCall(chargePointId: String, action: OutboundAction, payload: JsonObject): CallResult {
        val session = sessions[chargePointId] ?: run {
            logger.warn("sendCall: no session for {cp}", chargePointId); return CallResult.NotConnected
        }
        val uniqueId = UUID.randomUUID().toString()
        val answer = CompletableDeferred<CallResult>()
        pending[uniqueId] = PendingCall(session.session, answer)
        val frame = buildJsonArray {
            add(MessageType.CALL.value); add(uniqueId); add(action.name); add(payload)
        }.toString()
        return try {
            session.session.send(Frame.Text(frame))
            logger.debug("Sent {action} to {cp}", action.name, chargePointId)
            val result = withTimeoutOrNull(config.callTimeoutSeconds.seconds) { answer.await() } ?: CallResult.TimedOut
            when (result) {
                is CallResult.Answered -> Unit
                is CallResult.Failed -> logger.error("{action} to {cp} failed: {err}", action.name, chargePointId, result.reason)
                CallResult.TimedOut -> logger.warn("{action} to {cp} timed out", action.name, chargePointId)
                CallResult.NotConnected -> logger.warn("{action} to {cp}: not connected", action.name, chargePointId)
            }
            result
        } catch (e: CancellationException) {
            // A socket that closes while sending also reports a cancellation; only pass on our own.
            currentCoroutineContext().ensureActive()
            CallResult.NotConnected
        } catch (e: Exception) {
            logger.error("sendCall {action} to {cp} failed: {err}", action.name, chargePointId, e.message)
            CallResult.NotConnected
        } finally {
            pending.remove(uniqueId)
        }
    }

    fun completeCall(uniqueId: String, payload: JsonObject) {
        pending[uniqueId]?.answer?.complete(CallResult.Answered(payload))
    }

    fun failCall(uniqueId: String, reason: String) {
        pending[uniqueId]?.answer?.complete(CallResult.Failed(reason))
    }

    // ---- Outbound command helpers ----

    private inline fun <reified T> body(request: T): JsonObject = json.encodeToJsonElement(request).jsonObject

    /** An answer without a status we know counts as a refusal. */
    private suspend inline fun <reified T> sendCommand(
        chargePointId: String, action: OutboundAction, request: T, success: Set<CommandStatus> = setOf(CommandStatus.Accepted),
    ): CommandResult =
        when (val result = sendCall(chargePointId, action, body(request))) {
            is CallResult.Answered -> {
                val status = runCatching { json.decodeFromJsonElement<CommandResponse>(result.payload).status }.getOrNull()
                if (status in success) CommandResult.Accepted else CommandResult.Refused
            }
            is CallResult.Failed -> CommandResult.Refused
            CallResult.NotConnected -> CommandResult.NotConnected
            CallResult.TimedOut -> CommandResult.TimedOut
        }

    /** Apply a charging limit to a connector. limit is in the given unit (A or W). */
    suspend fun setChargingProfile(chargePointId: String, connectorId: Int, limit: Double, unit: ChargingRateUnitType): CommandResult {
        val profile = ChargingProfile(
            chargingProfileId = 1,
            stackLevel = 0,
            chargingProfilePurpose = ChargingProfilePurposeType.TxDefaultProfile,
            chargingProfileKind = ChargingProfileKindType.Absolute,
            chargingSchedule = ChargingSchedule(
                chargingRateUnit = unit,
                chargingSchedulePeriod = listOf(ChargingSchedulePeriod(startPeriod = 0, limit = limit)),
            ),
        )
        return sendCommand(chargePointId, OutboundAction.SetChargingProfile, SetChargingProfileRequest(connectorId, profile))
    }

    /**
     * Clear charging profiles on a connector (or all of them when [connectorId] is null). Used to
     * unstick a charger left at a 0 A limit.
     */
    suspend fun clearChargingProfile(chargePointId: String, connectorId: Int? = null): CommandResult = sendCommand(
        chargePointId, OutboundAction.ClearChargingProfile, ClearChargingProfileRequest(connectorId),
        // "Unknown" means there was no limit to clear.
        success = setOf(CommandStatus.Accepted, CommandStatus.Unknown),
    )

    /** Null when the charge point did not answer, or not with something we can read. */
    private suspend fun getConfiguration(chargePointId: String, keys: List<String>): GetConfigurationResponse? =
        when (val result = sendCall(chargePointId, OutboundAction.GetConfiguration, body(GetConfigurationRequest(keys)))) {
            is CallResult.Answered -> runCatching { json.decodeFromJsonElement<GetConfigurationResponse>(result.payload) }.getOrNull()
            is CallResult.Failed, CallResult.NotConnected, CallResult.TimedOut -> null
        }

    private suspend fun requestStatus(chargePointId: String): CommandResult =
        sendCommand(chargePointId, OutboundAction.TriggerMessage, TriggerMessageRequest(InboundAction.StatusNotification))

    suspend fun remoteStart(chargePointId: String, idTag: String, connectorId: Int? = null): CommandResult =
        sendCommand(chargePointId, OutboundAction.RemoteStartTransaction, RemoteStartTransactionRequest(connectorId, idTag))

    suspend fun remoteStop(chargePointId: String, transactionId: Int): CommandResult =
        sendCommand(chargePointId, OutboundAction.RemoteStopTransaction, RemoteStopTransactionRequest(transactionId))

    suspend fun reset(chargePointId: String, type: ResetType): CommandResult =
        sendCommand(chargePointId, OutboundAction.Reset, ResetRequest(type))

    private fun currentTimestamp(): String =
        Instant.now().atOffset(ZoneOffset.UTC).format(DateTimeFormatter.ISO_OFFSET_DATE_TIME)

    companion object {
        /** idTag the EMS uses for transactions it starts itself. Seeded as Accepted at startup. */
        const val EMS_ID_TAG = "EMS"
    }
}

/**
 * Power.Active.Import in W, from the first reading that has it: the total when the charge point gives
 * one, otherwise its phases added up.
 */
internal fun activePowerW(request: MeterValuesRequest): Int? = request.meterValue.firstNotNullOfOrNull { reading ->
    val samples = reading.sampledValue.filter { it.measurand == Measurand.PowerActiveImport }.mapNotNull { sample ->
        sample.value.toDoubleOrNull()?.let { sample.phase to if (sample.unit == UnitOfMeasure.kW) it * 1000 else it }
    }
    val total = samples.firstOrNull { (phase, _) -> phase == null }?.second
    // L1 and L1-N name the same conductor: count each once.
    val phases = samples.filter { (phase, _) -> phase?.line != null }.distinctBy { (phase, _) -> phase?.line }
    total ?: phases.takeIf { it.isNotEmpty() }?.sumOf { it.second }
}?.toInt()
