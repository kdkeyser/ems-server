package io.konektis.cardata

import io.konektis.ocpp.db.dbQuery
import org.jetbrains.exposed.v1.core.*
import org.jetbrains.exposed.v1.jdbc.*
import org.jetbrains.exposed.v1.core.eq
import org.jetbrains.exposed.v1.jdbc.transactions.transaction
import java.time.Instant

/** The car's charge level in %, and when the car measured it. */
data class CarBattery(val soc: Int, val updatedAt: Instant)

object CarBatteryLevels : Table("cardata_battery") {
    val vin = varchar("vin", 64)
    val soc = integer("soc")
    val updatedAt = long("updated_at")
    override val primaryKey = PrimaryKey(vin)
}

/** Remembers the last level across restarts: the car only sends one when it drives, charges or wakes up. */
interface CarBatteryStore {
    fun init()
    suspend fun get(vin: String): CarBattery?
    suspend fun save(vin: String, battery: CarBattery)
}

class SqlCarBatteryStore(private val db: Database) : CarBatteryStore {
    override fun init() = transaction(db) { SchemaUtils.create(CarBatteryLevels) }

    override suspend fun get(vin: String): CarBattery? = dbQuery(db) {
        CarBatteryLevels.selectAll().where { CarBatteryLevels.vin eq vin }.singleOrNull()?.let {
            CarBattery(it[CarBatteryLevels.soc], Instant.ofEpochMilli(it[CarBatteryLevels.updatedAt]))
        }
    }

    override suspend fun save(vin: String, battery: CarBattery) = dbQuery(db) {
        CarBatteryLevels.upsert {
            it[CarBatteryLevels.vin] = vin
            it[soc] = battery.soc
            it[updatedAt] = battery.updatedAt.toEpochMilli()
        }
        Unit
    }
}
