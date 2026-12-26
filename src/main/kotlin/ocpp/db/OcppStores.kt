package io.konektis.ocpp.db

import io.konektis.ChargerMode
import io.konektis.ManagerMode
import io.konektis.ocpp.AuthorizationStatus
import io.konektis.ocpp.Reason
import kotlinx.serialization.Serializable
import org.jetbrains.exposed.v1.core.*
import org.jetbrains.exposed.v1.jdbc.*
import org.jetbrains.exposed.v1.core.eq
import org.jetbrains.exposed.v1.jdbc.transactions.transaction

@Serializable
data class ChargePointRecord(
    val chargePointId: String,
    val accepted: Boolean,
    val vendor: String?,
    val model: String?,
    val firmware: String?,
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
        firmware = r[OcppChargePoints.firmware],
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

    suspend fun recordBoot(id: String, vendor: String?, model: String?, firmware: String?) = dbQuery(db) {
        val exists = OcppChargePoints.selectAll()
            .where { OcppChargePoints.chargePointId eq id }.any()
        if (exists) {
            OcppChargePoints.update({ OcppChargePoints.chargePointId eq id }) {
                it[OcppChargePoints.vendor] = vendor
                it[OcppChargePoints.model] = model
                it[OcppChargePoints.firmware] = firmware
                it[lastBootAt] = System.currentTimeMillis()
            }
        } else {
            OcppChargePoints.insert {
                it[chargePointId] = id
                it[accepted] = false
                it[OcppChargePoints.vendor] = vendor
                it[OcppChargePoints.model] = model
                it[OcppChargePoints.firmware] = firmware
                it[lastBootAt] = System.currentTimeMillis()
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

@Serializable
data class IdTagRecord(val idTag: String, val status: AuthorizationStatus, val expiryDate: String?)

/** A status this version doesn't know must not let anyone charge. */
private fun storedStatus(name: String) = AuthorizationStatus.entries.find { it.name == name } ?: AuthorizationStatus.Invalid

class IdTagStore(private val db: Database) {
    fun init() = transaction(db) { SchemaUtils.create(OcppIdTags) }

    suspend fun get(idTag: String): IdTagRecord? = dbQuery(db) {
        OcppIdTags.selectAll().where { OcppIdTags.idTag eq idTag }.singleOrNull()?.let {
            IdTagRecord(it[OcppIdTags.idTag], storedStatus(it[OcppIdTags.status]), it[OcppIdTags.expiryDate])
        }
    }

    suspend fun all(): List<IdTagRecord> = dbQuery(db) {
        OcppIdTags.selectAll().map { IdTagRecord(it[OcppIdTags.idTag], storedStatus(it[OcppIdTags.status]), it[OcppIdTags.expiryDate]) }
    }

    suspend fun put(idTag: String, status: AuthorizationStatus, expiryDate: String? = null) = dbQuery(db) {
        val exists = OcppIdTags.selectAll().where { OcppIdTags.idTag eq idTag }.any()
        if (exists) {
            OcppIdTags.update({ OcppIdTags.idTag eq idTag }) {
                it[OcppIdTags.status] = status.name; it[OcppIdTags.expiryDate] = expiryDate
            }
        } else {
            OcppIdTags.insert {
                it[OcppIdTags.idTag] = idTag; it[OcppIdTags.status] = status.name; it[OcppIdTags.expiryDate] = expiryDate
            }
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
        val exists = OcppChargerControl.selectAll().where { OcppChargerControl.chargePointId eq id }.any()
        if (exists) {
            OcppChargerControl.update({ OcppChargerControl.chargePointId eq id }) {
                it[OcppChargerControl.mode] = mode.name
                it[OcppChargerControl.fixedAmps] = fixedAmps
                it[OcppChargerControl.charging] = charging
            }
        } else {
            OcppChargerControl.insert {
                it[chargePointId] = id
                it[OcppChargerControl.mode] = mode.name
                it[OcppChargerControl.fixedAmps] = fixedAmps
                it[OcppChargerControl.charging] = charging
            }
        }
        Unit
    }

    /** A mode this version doesn't know counts as no choice. */
    override suspend fun getMode(): ManagerMode? = dbQuery(db) {
        EmsMode.selectAll().singleOrNull()?.let { row -> ManagerMode.entries.find { it.name == row[EmsMode.mode] } }
    }

    override suspend fun putMode(mode: ManagerMode) = dbQuery(db) {
        val updated = EmsMode.update({ EmsMode.id eq MODE_ROW }) { it[EmsMode.mode] = mode.name }
        if (updated == 0) EmsMode.insert {
            it[id] = MODE_ROW
            it[EmsMode.mode] = mode.name
        }
        Unit
    }

    private companion object { const val MODE_ROW = 1 }
}

@Serializable
data class TransactionRecord(
    val transactionId: Int, val chargePointId: String, val connectorId: Int, val idTag: String?,
    val meterStart: Int, val meterStop: Int?, val startTime: Long, val stopTime: Long?, val stopReason: Reason?,
)

class TransactionStore(private val db: Database) {
    fun init() = transaction(db) { SchemaUtils.create(OcppTransactions) }

    suspend fun record(
        transactionId: Int, chargePointId: String, connectorId: Int, idTag: String?,
        meterStart: Int, meterStop: Int?, startTime: Long, stopTime: Long?, stopReason: Reason?,
    ) = dbQuery(db) {
        OcppTransactions.insert {
            it[OcppTransactions.transactionId] = transactionId
            it[OcppTransactions.chargePointId] = chargePointId
            it[OcppTransactions.connectorId] = connectorId
            it[OcppTransactions.idTag] = idTag
            it[OcppTransactions.meterStart] = meterStart
            it[OcppTransactions.meterStop] = meterStop
            it[OcppTransactions.startTime] = startTime
            it[OcppTransactions.stopTime] = stopTime
            it[OcppTransactions.stopReason] = stopReason?.name
        }
        Unit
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
