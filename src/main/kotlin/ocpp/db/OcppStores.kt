package io.konektis.ocpp.db

import io.konektis.db.dbQuery

import io.konektis.ChargerMode
import io.konektis.ManagerMode
import io.konektis.ocpp.AuthorizationStatus
import io.konektis.ocpp.Reason
import org.jetbrains.exposed.v1.core.*
import org.jetbrains.exposed.v1.jdbc.*
import org.jetbrains.exposed.v1.core.eq
import org.jetbrains.exposed.v1.jdbc.transactions.transaction
import java.time.Instant

data class ChargePointRecord(
    val chargePointId: String,
    val accepted: Boolean,
    val vendor: String?,
    val model: String?,
    val smartChargingSupported: Boolean,
    val powerImportSeen: Boolean,
)

class ChargePointStore(private val db: Database) {
    fun init() = transaction(db) { SchemaUtils.create(OcppChargePoints) }

    private fun row(r: ResultRow) = ChargePointRecord(
        chargePointId = r[OcppChargePoints.chargePointId],
        accepted = r[OcppChargePoints.accepted],
        vendor = r[OcppChargePoints.vendor],
        model = r[OcppChargePoints.model],
        smartChargingSupported = r[OcppChargePoints.smartChargingSupported],
        powerImportSeen = r[OcppChargePoints.powerImportSeen],
    )

    suspend fun get(id: String): ChargePointRecord? = dbQuery(db) {
        OcppChargePoints.selectAll().where { OcppChargePoints.chargePointId eq id }
            .singleOrNull()?.let(::row)
    }

    suspend fun all(): List<ChargePointRecord> = dbQuery(db) {
        OcppChargePoints.selectAll().map(::row)
    }

    suspend fun recordBoot(id: String, vendor: String?, model: String?) = dbQuery(db) {
        val exists = OcppChargePoints.selectAll()
            .where { OcppChargePoints.chargePointId eq id }.any()
        if (exists) {
            OcppChargePoints.update({ OcppChargePoints.chargePointId eq id }) {
                it[OcppChargePoints.vendor] = vendor
                it[OcppChargePoints.model] = model
            }
        } else {
            OcppChargePoints.insert {
                it[chargePointId] = id
                it[accepted] = false
                it[OcppChargePoints.vendor] = vendor
                it[OcppChargePoints.model] = model
            }
        }
        Unit
    }

    suspend fun setAccepted(id: String, value: Boolean) = dbQuery(db) {
        OcppChargePoints.update({ OcppChargePoints.chargePointId eq id }) { it[accepted] = value }
        Unit
    }

    suspend fun setSmartChargingSupported(id: String, value: Boolean) = dbQuery(db) {
        OcppChargePoints.update({ OcppChargePoints.chargePointId eq id }) { it[smartChargingSupported] = value }
        Unit
    }

    suspend fun setPowerImportSeen(id: String, value: Boolean) = dbQuery(db) {
        OcppChargePoints.update({ OcppChargePoints.chargePointId eq id }) { it[powerImportSeen] = value }
        Unit
    }
}

/** [expiresAt]: from then on the tag no longer lets anyone charge. */
data class IdTagRecord(val idTag: String, val status: AuthorizationStatus, val expiresAt: Instant?)

/** A status this version doesn't know must not let anyone charge. */
private fun storedStatus(name: String) = AuthorizationStatus.entries.find { it.name == name } ?: AuthorizationStatus.Invalid

/** Nor must an expiry date that can't be read: it counts as long past. */
private fun storedExpiry(text: String?): Instant? = text?.let { runCatching { Instant.parse(it) }.getOrDefault(Instant.EPOCH) }

class IdTagStore(private val db: Database) {
    fun init() = transaction(db) { SchemaUtils.create(OcppIdTags) }

    private fun row(r: ResultRow) =
        IdTagRecord(r[OcppIdTags.idTag], storedStatus(r[OcppIdTags.status]), storedExpiry(r[OcppIdTags.expiryDate]))

    suspend fun get(idTag: String): IdTagRecord? = dbQuery(db) {
        OcppIdTags.selectAll().where { OcppIdTags.idTag eq idTag }.singleOrNull()?.let(::row)
    }

    suspend fun all(): List<IdTagRecord> = dbQuery(db) { OcppIdTags.selectAll().map(::row) }

    suspend fun put(idTag: String, status: AuthorizationStatus, expiresAt: Instant? = null) = dbQuery(db) {
        OcppIdTags.upsert {
            it[OcppIdTags.idTag] = idTag
            it[OcppIdTags.status] = status.name
            it[expiryDate] = expiresAt?.toString()
        }
        Unit
    }

    suspend fun delete(idTag: String) = dbQuery(db) {
        OcppIdTags.deleteWhere { OcppIdTags.idTag eq idTag }; Unit
    }
}

/** Solar is the default, and the choice that uses the least power from the grid. */
private fun storedMode(name: String) = ChargerMode.entries.find { it.name == name } ?: ChargerMode.SOLAR

data class ChargerControlRecord(val chargePointId: String, val mode: ChargerMode, val fixedAmps: Int, val charging: Boolean)

/** What users chose, kept across restarts: the EMS mode, and the charging choice per charger. An interface so EnergyManager unit tests can fake it. */
interface ControlStore {
    fun init()
    suspend fun get(id: String): ChargerControlRecord?
    suspend fun put(id: String, mode: ChargerMode, fixedAmps: Int, charging: Boolean)
    /** Null when nobody chose a mode yet. */
    suspend fun getMode(): ManagerMode?
    suspend fun putMode(mode: ManagerMode)
}

class SqlControlStore(private val db: Database) : ControlStore {
    override fun init() = transaction(db) { SchemaUtils.create(OcppChargerControl, EmsMode) }

    override suspend fun get(id: String): ChargerControlRecord? = dbQuery(db) {
        OcppChargerControl.selectAll().where { OcppChargerControl.chargePointId eq id }.singleOrNull()?.let {
            ChargerControlRecord(
                it[OcppChargerControl.chargePointId], storedMode(it[OcppChargerControl.mode]),
                it[OcppChargerControl.fixedAmps], it[OcppChargerControl.charging],
            )
        }
    }

    override suspend fun put(id: String, mode: ChargerMode, fixedAmps: Int, charging: Boolean) = dbQuery(db) {
        OcppChargerControl.upsert {
            it[chargePointId] = id
            it[OcppChargerControl.mode] = mode.name
            it[OcppChargerControl.fixedAmps] = fixedAmps
            it[OcppChargerControl.charging] = charging
        }
        Unit
    }

    /** A mode this version doesn't know counts as no choice. */
    override suspend fun getMode(): ManagerMode? = dbQuery(db) {
        EmsMode.selectAll().singleOrNull()?.let { row -> ManagerMode.entries.find { it.name == row[EmsMode.mode] } }
    }

    override suspend fun putMode(mode: ManagerMode) = dbQuery(db) {
        EmsMode.upsert {
            it[id] = MODE_ROW
            it[EmsMode.mode] = mode.name
        }
        Unit
    }

    private companion object { const val MODE_ROW = 1 }
}

/** A charging session. Without [stopTime] it is still running, or the charge point never told us that it stopped. */
data class TransactionRecord(
    val transactionId: Int, val chargePointId: String, val connectorId: Int, val idTag: String?,
    val meterStart: Int, val meterStop: Int?, val startTime: Long, val stopTime: Long?, val stopReason: Reason?,
)

class TransactionStore(private val db: Database) {
    fun init() = transaction(db) { SchemaUtils.create(OcppTransactions) }

    /** Also ends what was still running on that connector. */
    suspend fun start(transactionId: Int, chargePointId: String, connectorId: Int, idTag: String?, meterStart: Int, startTime: Long) =
        dbQuery(db) {
            // A session on this connector whose stop never reached us is over by now. The connector's meter
            // counted nothing else since, unless the charger starts every session from zero.
            val unstopped = (OcppTransactions.chargePointId eq chargePointId) and (OcppTransactions.connectorId eq connectorId) and
                OcppTransactions.stopTime.isNull()
            OcppTransactions.selectAll().where { unstopped }.map { it[OcppTransactions.id] to it[OcppTransactions.meterStart] }
                .forEach { (row, startedAt) ->
                    OcppTransactions.update({ OcppTransactions.id eq row }) {
                        it[meterStop] = meterStart.takeIf { now -> now >= startedAt }
                        it[stopTime] = startTime
                    }
                }
            OcppTransactions.insert {
                it[OcppTransactions.transactionId] = transactionId
                it[OcppTransactions.chargePointId] = chargePointId
                it[OcppTransactions.connectorId] = connectorId
                it[OcppTransactions.idTag] = idTag
                it[OcppTransactions.meterStart] = meterStart
                it[OcppTransactions.startTime] = startTime
            }
            Unit
        }

    /** False when this charge point has no running session with that number. */
    suspend fun stop(transactionId: Int, chargePointId: String, meterStop: Int, stopTime: Long, stopReason: Reason?): Boolean =
        dbQuery(db) {
            OcppTransactions.update({
                (OcppTransactions.transactionId eq transactionId) and (OcppTransactions.chargePointId eq chargePointId) and
                    OcppTransactions.stopTime.isNull()
            }) {
                it[OcppTransactions.meterStop] = meterStop
                it[OcppTransactions.stopTime] = stopTime
                it[OcppTransactions.stopReason] = stopReason?.name
            } > 0
        }

    fun maxTransactionId(): Int = transaction(db) {
        OcppTransactions.selectAll().maxOfOrNull { it[OcppTransactions.transactionId] } ?: 0
    }

    suspend fun recent(limit: Int): List<TransactionRecord> = dbQuery(db) {
        OcppTransactions.selectAll().orderBy(OcppTransactions.id, SortOrder.DESC).limit(limit).map {
            TransactionRecord(
                it[OcppTransactions.transactionId], it[OcppTransactions.chargePointId], it[OcppTransactions.connectorId],
                it[OcppTransactions.idTag], it[OcppTransactions.meterStart], it[OcppTransactions.meterStop],
                it[OcppTransactions.startTime], it[OcppTransactions.stopTime],
                it[OcppTransactions.stopReason]?.let { name -> Reason.entries.find { it.name == name } ?: Reason.Other },
            )
        }
    }
}
