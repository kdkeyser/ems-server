package io.konektis.devices.charger

import io.konektis.devices.Ampere
import io.klogging.Klogging
import io.konektis.GlobalTimeSource
import io.konektis.devices.DeviceUpdate
import io.konektis.devices.Watt
import io.konektis.ocpp.ChargePointStatus
import io.konektis.ocpp.ChargingRateUnitType
import io.konektis.ocpp.CommandResult
import io.konektis.ocpp.OcppService
import kotlin.time.ComparableTimeMark
import kotlin.time.Duration
import kotlin.time.Duration.Companion.minutes
import kotlin.time.Duration.Companion.seconds
import kotlin.time.TimeMark
import kotlin.time.TimeSource

/** Maps an OCPP connector status to the app-facing ChargerConnection. */
internal fun chargerConnectionFrom(status: ChargePointStatus?): ChargerConnection = when (status) {
    ChargePointStatus.Available,
    ChargePointStatus.Reserved,
    ChargePointStatus.Unavailable -> ChargerConnection.NotConnected
    ChargePointStatus.Preparing,
    ChargePointStatus.SuspendedEV,
    ChargePointStatus.SuspendedEVSE,
    ChargePointStatus.Finishing -> ChargerConnection.Connected
    ChargePointStatus.Charging -> ChargerConnection.Charging
    ChargePointStatus.Faulted, null -> ChargerConnection.Unknown
}

/**
 * A car charger reached over OCPP 1.6J. Power is read from MeterValues (pushed by the charger)
 * and throttled via SetChargingProfile. When the charge point does not support SmartCharging,
 * no limit is sent, and the car charges at the charger's own maximum.
 *
 * SetChargingProfile only *limits* a transaction — it never starts one — so a car only draws power
 * once a transaction is open. This charger therefore opens/closes the OCPP transaction to match
 * the [ChargerCommand]: [ChargerCommand.Charge] ensures a transaction is open,
 * [ChargerCommand.Stop] stops any open transaction. [idTag] authorises the EMS-started transaction;
 * it must be accepted by the charge point (allow-list or acceptUnknownIdTags).
 */
class OcppCharger(
    private val chargePointId: String,
    private val connectorId: Int,
    private val service: OcppService,
    private val idTag: String = OcppService.EMS_ID_TAG,
    private val meterStaleAfter: Duration = 90.seconds,
    private val profileRefresh: Duration = 60.seconds,
    private val retryBackoff: Duration = 30.seconds,
    /** A car can take a minute before it draws power. After this long it just doesn't. */
    private val startingFor: Duration = 3.minutes,
    private val time: TimeSource = GlobalTimeSource.source,
) : Charger, Klogging {

    // Last profile the charge point ACCEPTED, to avoid re-sending an identical limit every
    // 5 s tick (log noise, flash wear, and some chargers rate-limit). Refreshed periodically
    // anyway so a charger that lost its profile (e.g. rebooted) recovers within a minute.
    private var lastProfileAmps: Ampere? = null
    private var lastProfileAt: ComparableTimeMark? = null
    /** When a profile was last sent that the charge point has not accepted (yet). */
    private var unacceptedProfileAt: TimeMark? = null
    private var lastStartAttemptAt: TimeMark? = null
    /** The transaction that was last asked to stop, and when. */
    @Volatile private var lastStopAttempt: Pair<Int, TimeMark>? = null

    override suspend fun update() {
        // No polling: the charger pushes MeterValues. update() is a no-op so getState() stays cheap.
    }

    override suspend fun getState(): DeviceUpdate<ChargerState>? {
        val reading = service.latestPowerReading(chargePointId, connectorId)
        val connection = chargerConnectionFrom(service.connectorStatus(chargePointId, connectorId))
        // Return a state when we know either the power or the connection; only bail when both are absent
        // (so a connected-but-idle car still surfaces before any MeterValue arrives).
        if (reading == null && connection == ChargerConnection.Unknown) return null
        val transaction = service.activeTransactionId(chargePointId, connectorId)
        return when {
            // No transaction: the charger draws nothing; a leftover reading from the previous
            // session must not linger on the app's main screen.
            transaction == null -> DeviceUpdate(GlobalTimeSource.source.markNow(), ChargerState(Watt(0), connection))
            // Transaction just opened, no MeterValue yet: report 0 W rather than nothing.
            reading == null -> DeviceUpdate(GlobalTimeSource.source.markNow(), ChargerState(Watt(0), connection, change(transaction, 0)))
            // MeterValues stopped flowing mid-transaction (charger hiccup): the last value is
            // NOT current draw. Report unreadable so the EMS degrades instead of steering on it.
            reading.at.elapsedNow() > meterStaleAfter -> null
            else -> DeviceUpdate(GlobalTimeSource.source.markNow(), ChargerState(Watt(reading.watts), connection, change(transaction, reading.watts)))
        }
    }

    private fun change(transaction: Int, watts: Int): ChargerChange? = when {
        lastStopAttempt?.first == transaction -> ChargerChange.STOPPING
        watts == 0 && service.transactionStartedAt(chargePointId, connectorId)?.let { it.elapsedNow() < startingFor } == true -> ChargerChange.STARTING
        else -> null
    }

    override suspend fun apply(cmd: ChargerCommand) {
        // Open or close the transaction to match intent BEFORE (and regardless of) SmartCharging:
        // without a transaction the car never charges, no matter what profile we set.
        when (cmd) {
            is ChargerCommand.Stop -> {
                // Charging off: stopping the transaction is the off switch. A 0 A profile would just be
                // redundant chatter on every tick (and leaves a 0 A default behind), so skip it.
                ensureTransactionStopped()
            }
            is ChargerCommand.Charge -> {
                lastStopAttempt = null // a stop after this is a new request, and goes out at once
                ensureTransactionStarted()
                // It said nothing yet, so it may still be starting up: see OcppService.answered.
                if (service.activeTransactionId(chargePointId, connectorId) == null && service.connectorStatus(chargePointId, connectorId) == null) return
                if (!service.isPowerControlCapable(chargePointId)) {
                    logger.debug { "OcppCharger $chargePointId: SmartCharging unsupported, skipping setChargingProfile" }
                    return
                }
                val amps = cmd.current
                val refreshDue = lastProfileAt?.let { it.elapsedNow() >= profileRefresh } ?: true
                if (amps == lastProfileAmps && !refreshDue) return
                // As for RemoteStart: one that refuses or doesn't answer is not asked again every cycle.
                if (unacceptedProfileAt?.let { it.elapsedNow() < retryBackoff } == true) return
                unacceptedProfileAt = time.markNow()
                lastProfileAmps = null
                val result = service.setChargingProfile(chargePointId, connectorId, amps.value.toDouble(), ChargingRateUnitType.A)
                if (result == CommandResult.Accepted) {
                    unacceptedProfileAt = null
                    lastProfileAmps = amps
                    lastProfileAt = GlobalTimeSource.source.markNow()
                } else {
                    logger.warn { "OcppCharger $chargePointId: SetChargingProfile($amps) not accepted ($result)" }
                }
            }
        }
    }

    /** Start a transaction when a car is plugged in but none is open yet. Idempotent across ticks. */
    private suspend fun ensureTransactionStarted() {
        if (service.activeTransactionId(chargePointId, connectorId) != null) return
        val connection = chargerConnectionFrom(service.connectorStatus(chargePointId, connectorId))
        // Only when we positively know a car is there: Unknown covers Faulted connectors and
        // missing status, where a RemoteStart would just be rejected every tick.
        if (connection != ChargerConnection.Connected && connection != ChargerConnection.Charging) return
        // One attempt per backoff window: a charger that rejects RemoteStart (car full, local
        // auth, ...) must not be hammered every 5 s tick.
        if (lastStartAttemptAt?.let { it.elapsedNow() < retryBackoff } == true) return
        lastStartAttemptAt = time.markNow()
        logger.info { "OcppCharger $chargePointId: car connected, no transaction open — RemoteStartTransaction" }
        val result = service.remoteStart(chargePointId, idTag, connectorId)
        if (result != CommandResult.Accepted) logger.warn { "OcppCharger $chargePointId: RemoteStartTransaction not accepted ($result)" }
    }

    /** Stop the open transaction when charging is no longer wanted. Idempotent across ticks. */
    private suspend fun ensureTransactionStopped() {
        val txId = service.activeTransactionId(chargePointId, connectorId) ?: return
        // One attempt per backoff window, as for RemoteStart: a charger that refuses, or that takes a while
        // to end the transaction it accepted to stop, must not be asked again every 5 s tick.
        if (lastStopAttempt?.let { (id, at) -> id == txId && at.elapsedNow() < retryBackoff } == true) return
        lastStopAttempt = txId to time.markNow()
        logger.info { "OcppCharger $chargePointId: charging off — RemoteStopTransaction($txId)" }
        val result = service.remoteStop(chargePointId, txId)
        if (result != CommandResult.Accepted) logger.warn { "OcppCharger $chargePointId: RemoteStopTransaction($txId) not accepted ($result)" }
    }
}
