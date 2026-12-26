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

class ConnectorState(
    val connectorId: Int,
    var status: ChargePointStatus = ChargePointStatus.Available,
    var errorCode: ChargePointErrorCode = ChargePointErrorCode.NoError,
    var currentTransactionId: Int? = null,
    var lastPower: PowerReading? = null,
)

class ChargePointSession(
    val chargePointId: String,
    val session: DefaultWebSocketSession,
    var vendor: String? = null,
    var model: String? = null,
    var smartChargingSupported: Boolean = false,
    var powerImportSeen: Boolean = false,
    var registrationStatus: RegistrationStatus = RegistrationStatus.Pending,
    val connectors: MutableMap<Int, ConnectorState> = ConcurrentHashMap(),
    val activeTransactions: MutableMap<Int, ActiveTransaction> = ConcurrentHashMap(),
)

data class ActiveTransaction(
    val transactionId: Int, val connectorId: Int, val idTag: String, val startTime: Instant, val meterStart: Int,
)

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
data class OcppConnectorView(val connectorId: Int, val status: ChargePointStatus, val powerW: Int?, val transactionId: Int?)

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

    val json = Json { ignoreUnknownKeys = true; encodeDefaults = true; prettyPrint = false }

    fun initStores() {
        chargePoints.init(); idTags.init(); transactions.init()
        transactionIdCounter.set(transactions.maxTransactionId() + 1)
        // The EMS authorises its own RemoteStartTransactions with this tag; seed it so charging
        // keeps working even when acceptUnknownIdTags is turned off.
        runBlocking { if (idTags.get(EMS_ID_TAG) == null) idTags.put(EMS_ID_TAG, AuthorizationStatus.Accepted) }
    }

    fun getSession(id: String): ChargePointSession? = sessions[id]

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
        chargePoints.recordBoot(chargePointId, request.chargePointVendor, request.chargePointModel, request.firmwareVersion)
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
        }
        recomputeState()
        if (status == RegistrationStatus.Accepted && config.autoProbeOnBoot) probeCapabilities(chargePointId)
        return BootNotificationResponse(status, currentTimestamp(), config.heartbeatInterval)
    }

    fun handleHeartbeat(chargePointId: String): HeartbeatResponse = HeartbeatResponse(currentTimestamp())

    suspend fun handleAuthorize(chargePointId: String, request: AuthorizeRequest): AuthorizeResponse =
        AuthorizeResponse(IdTagInfo(status = authorizeTag(request.idTag)))

    private suspend fun authorizeTag(idTag: String): AuthorizationStatus {
        if (idTag.isBlank()) return AuthorizationStatus.Invalid
        val record = idTags.get(idTag)
        return when {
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
            sessions[chargePointId]?.let { s ->
                s.activeTransactions[transactionId] =
                    ActiveTransaction(transactionId, request.connectorId, request.idTag, Instant.now(), request.meterStart)
                s.connectors.getOrPut(request.connectorId) { ConnectorState(request.connectorId) }.apply {
                    currentTransactionId = transactionId
                    status = ChargePointStatus.Charging
                }
            }
            recomputeState()
        }
        return StartTransactionResponse(transactionId, IdTagInfo(status = auth))
    }

    suspend fun handleStopTransaction(chargePointId: String, request: StopTransactionRequest): StopTransactionResponse {
        val s = sessions[chargePointId]
        val tx = s?.activeTransactions?.remove(request.transactionId)
        // Clear the connector's live transaction whether or not we recorded its start: a transaction
        // recovered from MeterValues (server restarted mid-charge) has no ActiveTransaction entry but
        // still set currentTransactionId, and must be cleared so a fresh session can start later.
        val connectorId = tx?.connectorId
            ?: s?.connectors?.values?.firstOrNull { it.currentTransactionId == request.transactionId }?.connectorId
        if (connectorId != null) {
            s?.connectors?.get(connectorId)?.apply { currentTransactionId = null; status = ChargePointStatus.Available }
        }
        if (tx != null) {
            transactions.record(
                transactionId = tx.transactionId, chargePointId = chargePointId, connectorId = tx.connectorId,
                idTag = tx.idTag, meterStart = tx.meterStart, meterStop = request.meterStop,
                startTime = tx.startTime.toEpochMilli(), stopTime = Instant.now().toEpochMilli(),
                stopReason = request.reason,
            )
        }
        recomputeState()
        return StopTransactionResponse(IdTagInfo(status = AuthorizationStatus.Accepted))
    }

    suspend fun handleStatusNotification(chargePointId: String, request: StatusNotificationRequest): StatusNotificationResponse {
        sessions[chargePointId]?.connectors?.getOrPut(request.connectorId) { ConnectorState(request.connectorId) }?.apply {
            status = request.status; errorCode = request.errorCode
        }
        recomputeState()
        return StatusNotificationResponse()
    }

    suspend fun handleMeterValues(chargePointId: String, request: MeterValuesRequest): MeterValuesResponse {
        val s = sessions[chargePointId]
        val connector = s?.connectors?.getOrPut(request.connectorId) { ConnectorState(request.connectorId) }

        // Recover a transaction the charger never re-announced: when it was already running while this
        // server (re)started or the socket reconnected, StartTransaction is not replayed, but MeterValues
        // still carry the id. Without this, currentTransactionId stays null and the EMS keeps (uselessly)
        // retrying RemoteStartTransaction — rejected by the charger — while the car charges fine.
        request.transactionId?.let { txId ->
            if (connector != null && connector.currentTransactionId != txId) connector.currentTransactionId = txId
            // A recovered (charger-issued) id may be at/above our counter; bump it so the next
            // StartTransaction cannot hand out a duplicate id.
            transactionIdCounter.updateAndGet { maxOf(it, txId + 1) }
        }

        val powerW = extractActivePowerW(request)
        if (powerW != null) {
            connector?.lastPower = PowerReading(powerW, GlobalTimeSource.source.markNow())
            if (s != null && !s.powerImportSeen) {
                s.powerImportSeen = true
                chargePoints.setPowerImportSeen(chargePointId, true)
            }
        }
        recomputeState()
        return MeterValuesResponse()
    }

    /** Pull Power.Active.Import (W) from the sampled values, if present. */
    private fun extractActivePowerW(request: MeterValuesRequest): Int? {
        for (mv in request.meterValue) for (sv in mv.sampledValue) {
            if (sv.measurand == Measurand.PowerActiveImport) {
                val v = sv.value.toDoubleOrNull() ?: continue
                val watts = if (sv.unit == UnitOfMeasure.kW) v * 1000 else v
                return watts.toInt()
            }
        }
        return null
    }

    suspend fun handleDataTransfer(chargePointId: String, request: DataTransferRequest): DataTransferResponse =
        DataTransferResponse(status = DataTransferStatus.Accepted, data = null)

    suspend fun recentTransactions(limit: Int): List<TransactionRecord> = transactions.recent(limit)

    /** Latest active-power reading (W) for a connector, or null until one arrives. */
    fun latestPowerW(chargePointId: String, connectorId: Int): Int? =
        latestPowerReading(chargePointId, connectorId)?.watts

    /** Latest active-power reading with its arrival time, for staleness checks. */
    fun latestPowerReading(chargePointId: String, connectorId: Int): PowerReading? =
        sessions[chargePointId]?.connectors?.get(connectorId)?.lastPower

    /** Latest known OCPP connector status, or null if the charge point/connector is unknown. */
    fun connectorStatus(chargePointId: String, connectorId: Int): ChargePointStatus? =
        sessions[chargePointId]?.connectors?.get(connectorId)?.status

    /** Open transaction id on a connector, or null when no transaction is running. */
    fun activeTransactionId(chargePointId: String, connectorId: Int): Int? =
        sessions[chargePointId]?.connectors?.get(connectorId)?.currentTransactionId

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
    suspend fun putIdTag(idTag: String, status: AuthorizationStatus) = idTags.put(idTag, status)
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

    private suspend fun sendCommand(
        chargePointId: String, action: OutboundAction, payload: JsonObject, success: Set<String> = setOf("Accepted"),
    ): CommandResult =
        when (val result = sendCall(chargePointId, action, payload)) {
            is CallResult.Answered ->
                if (result.payload["status"]?.jsonPrimitive?.content in success) CommandResult.Accepted else CommandResult.Refused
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
        val payload = json.encodeToJsonElement(SetChargingProfileRequest(connectorId, profile)).jsonObject
        return sendCommand(chargePointId, OutboundAction.SetChargingProfile, payload)
    }

    /**
     * Clear charging profiles on a connector (or all of them when [connectorId] is null). Used to
     * unstick a charger left at a 0 A limit.
     */
    suspend fun clearChargingProfile(chargePointId: String, connectorId: Int? = null): CommandResult {
        val payload = buildJsonObject {
            if (connectorId != null) put("connectorId", connectorId)
        }
        // "Unknown" means there was no limit to clear.
        return sendCommand(chargePointId, OutboundAction.ClearChargingProfile, payload, success = setOf("Accepted", "Unknown"))
    }

    suspend fun getConfiguration(chargePointId: String, keys: List<String>? = null): GetConfigurationResponse? {
        val payload = json.encodeToJsonElement(GetConfigurationRequest(keys)).jsonObject
        return when (val result = sendCall(chargePointId, OutboundAction.GetConfiguration, payload)) {
            is CallResult.Answered -> runCatching { json.decodeFromJsonElement<GetConfigurationResponse>(result.payload) }.getOrNull()
            is CallResult.Failed, CallResult.NotConnected, CallResult.TimedOut -> null
        }
    }

    suspend fun remoteStart(chargePointId: String, idTag: String, connectorId: Int? = null): CommandResult {
        val payload = json.encodeToJsonElement(RemoteStartTransactionRequest(idTag = idTag, connectorId = connectorId)).jsonObject
        return sendCommand(chargePointId, OutboundAction.RemoteStartTransaction, payload)
    }

    suspend fun remoteStop(chargePointId: String, transactionId: Int): CommandResult {
        val payload = json.encodeToJsonElement(RemoteStopTransactionRequest(transactionId)).jsonObject
        return sendCommand(chargePointId, OutboundAction.RemoteStopTransaction, payload)
    }

    suspend fun reset(chargePointId: String, type: ResetType): CommandResult {
        val payload = json.encodeToJsonElement(ResetRequest(type)).jsonObject
        return sendCommand(chargePointId, OutboundAction.Reset, payload)
    }

    suspend fun triggerMessage(chargePointId: String, requestedMessage: String, connectorId: Int? = null): CommandResult {
        val payload = buildJsonObject {
            put("requestedMessage", requestedMessage)
            if (connectorId != null) put("connectorId", connectorId)
        }
        return sendCommand(chargePointId, OutboundAction.TriggerMessage, payload)
    }

    private fun currentTimestamp(): String =
        Instant.now().atOffset(ZoneOffset.UTC).format(DateTimeFormatter.ISO_OFFSET_DATE_TIME)

    companion object {
        /** idTag the EMS uses for transactions it starts itself. Seeded as Accepted at startup. */
        const val EMS_ID_TAG = "EMS"
    }
}
