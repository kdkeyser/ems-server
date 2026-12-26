package io.konektis.ocpp.db

import org.jetbrains.exposed.v1.jdbc.transactions.transaction
import org.jetbrains.exposed.v1.jdbc.SchemaUtils
import io.konektis.ManagerMode
import io.konektis.ChargerMode
import io.konektis.ocpp.AuthorizationStatus
import io.konektis.ocpp.Reason

import io.konektis.ocpp.freshTestDb
import kotlinx.coroutines.test.runTest
import kotlin.test.*

class OcppStoresTest {

    @Test
    fun chargePointUpsertAndAccept() = runTest {
        val db = freshTestDb()
        val store = ChargePointStore(db)
        store.init()

        store.recordBoot("CP01", vendor = "Acme", model = "X1")
        val cp = store.get("CP01")
        assertNotNull(cp)
        assertEquals("Acme", cp.vendor)
        assertFalse(cp.accepted) // default not accepted until approved

        store.setAccepted("CP01", true)
        assertTrue(store.get("CP01")!!.accepted)

        store.setSmartChargingSupported("CP01", true)
        store.setPowerImportSeen("CP01", true)
        val updated = store.get("CP01")!!
        assertTrue(updated.smartChargingSupported)
        assertTrue(updated.powerImportSeen)
    }

    @Test
    fun idTagAuthorization() = runTest {
        val db = freshTestDb()
        val store = IdTagStore(db)
        store.init()

        assertNull(store.get("TAG1"))
        store.put("TAG1", AuthorizationStatus.Accepted)
        assertEquals(AuthorizationStatus.Accepted, store.get("TAG1")?.status)
    }

    @Test
    fun transactionInsertAndList() = runTest {
        val db = freshTestDb()
        val store = TransactionStore(db)
        store.init()

        store.start(transactionId = 1, chargePointId = "CP01", connectorId = 1, idTag = "TAG1", meterStart = 0, startTime = 1000L)
        assertEquals(TransactionRecord(1, "CP01", 1, "TAG1", 0, null, 1000L, null, null), store.recent(10).single())

        assertFalse(store.stop(1, "CP02", 1500, 2000L, Reason.Local), "another charger's session")
        assertTrue(store.stop(1, "CP01", 1500, 2000L, Reason.Local))
        assertEquals(TransactionRecord(1, "CP01", 1, "TAG1", 0, 1500, 1000L, 2000L, Reason.Local), store.recent(10).single())
        assertFalse(store.stop(1, "CP01", 9999, 3000L, null), "it stopped already")
        assertEquals(1500, store.recent(10).single().meterStop)
    }

    /** Otherwise a session whose stop never reached us would be listed as running for ever. */
    @Test
    fun aNewSessionOnAConnectorEndsTheOneThatNeverStopped() = runTest {
        val store = TransactionStore(freshTestDb()).also { it.init() }
        store.start(1, "CP01", connectorId = 1, idTag = "TAG1", meterStart = 1000, startTime = 10)
        store.start(2, "CP01", connectorId = 2, idTag = "TAG1", meterStart = 50, startTime = 20)
        store.start(3, "CP02", connectorId = 1, idTag = "TAG1", meterStart = 50, startTime = 30)

        store.start(4, "CP01", connectorId = 1, idTag = "TAG1", meterStart = 4000, startTime = 40)
        val byId = store.recent(10).associateBy { it.transactionId }
        // The connector's meter counted nothing else in between.
        assertEquals(4000 to 40L, byId.getValue(1).let { it.meterStop to it.stopTime })
        assertEquals(listOf(null, null, null), listOf(2, 3, 4).map { byId.getValue(it).stopTime })

        // A charger whose meter starts from zero for every session: when it ended is known, how much it took is not.
        store.start(5, "CP01", connectorId = 1, idTag = "TAG1", meterStart = 0, startTime = 50)
        assertEquals(null to 50L, store.recent(10).single { it.transactionId == 4 }.let { it.meterStop to it.stopTime })
    }

    @Test
    fun recordBootUpdateBranch() = runTest {
        val db = freshTestDb()
        val store = ChargePointStore(db)
        store.init()

        // First boot — insert path
        store.recordBoot("CP01", vendor = "Acme", model = "X1")
        assertEquals("X1", store.get("CP01")!!.model)

        // Second boot — update path; the model should change
        store.recordBoot("CP01", vendor = "Acme", model = "X2")
        assertEquals("X2", store.get("CP01")!!.model)
        assertEquals(1, store.all().size)

        // accepted flag must survive a re-boot
        store.setAccepted("CP01", true)
        assertTrue(store.get("CP01")!!.accepted)
        store.recordBoot("CP01", vendor = "Acme", model = "X2")
        assertTrue(store.get("CP01")!!.accepted)
    }

    @Test
    fun idTagPutOverwrites() = runTest {
        val db = freshTestDb()
        val store = IdTagStore(db)
        store.init()

        store.put("TAG1", AuthorizationStatus.Accepted)
        store.put("TAG1", AuthorizationStatus.Blocked)
        assertEquals(AuthorizationStatus.Blocked, store.get("TAG1")?.status)
        assertEquals(1, store.all().size)
    }

    @Test
    fun idTagDelete() = runTest {
        val db = freshTestDb()
        val store = IdTagStore(db)
        store.init()

        store.put("TAG1", AuthorizationStatus.Accepted)
        store.delete("TAG1")
        assertNull(store.get("TAG1"))
    }

    @Test
    fun chargerControlRoundTrip() = runTest {
        val db = freshTestDb()
        val store = SqlControlStore(db)
        store.init()

        assertNull(store.get("CP01"))
        store.put("CP01", mode = ChargerMode.FIXED, fixedAmps = 16, charging = true)
        val c = store.get("CP01")!!
        assertEquals(ChargerMode.FIXED, c.mode)
        assertEquals(16, c.fixedAmps)
        assertTrue(c.charging)

        store.put("CP01", mode = ChargerMode.SOLAR, fixedAmps = 10, charging = false)
        val c2 = store.get("CP01")!!
        assertEquals(ChargerMode.SOLAR, c2.mode)
        assertEquals(10, c2.fixedAmps)
        assertFalse(c2.charging)
    }

    @Test
    fun recentReturnsNewestFirst() = runTest {
        val db = freshTestDb()
        val store = TransactionStore(db)
        store.init()

        store.start(transactionId = 1, chargePointId = "CP01", connectorId = 1, idTag = "TAG1", meterStart = 0, startTime = 1000L)
        store.start(transactionId = 2, chargePointId = "CP01", connectorId = 1, idTag = "TAG1", meterStart = 0, startTime = 2000L)
        store.start(transactionId = 3, chargePointId = "CP01", connectorId = 1, idTag = "TAG1", meterStart = 0, startTime = 3000L)

        val top2 = store.recent(2)
        assertEquals(listOf(3, 2), top2.map { it.transactionId })

        val all = store.recent(10)
        assertEquals(3, all.size)
    }

    @Test
    fun storedValuesThisVersionDoesNotKnowFallBackSafely() = runTest {
        val db = freshTestDb()
        val tags = IdTagStore(db).also { it.init() }
        val control = SqlControlStore(db).also { it.init() }
        tags.put("TAG1", AuthorizationStatus.Accepted)
        control.put("CP1", ChargerMode.FIXED, 10, true)
        org.jetbrains.exposed.v1.jdbc.transactions.transaction(db) {
            exec("UPDATE ${OcppIdTags.tableName} SET status = 'Someday'")
            exec("UPDATE ${OcppChargerControl.tableName} SET mode = 'SOMEDAY'")
        }
        assertEquals(AuthorizationStatus.Invalid, tags.get("TAG1")?.status, "an unknown status may not allow charging")
        assertEquals(ChargerControlRecord("CP1", ChargerMode.SOLAR, 10, true), control.get("CP1"))
    }

    @Test
    fun modeRoundTrip() = runTest {
        val db = freshTestDb()
        // A database from before the mode was kept has the other table only.
        transaction(db) { SchemaUtils.create(OcppChargerControl) }
        val store = SqlControlStore(db)
        store.init()
        assertNull(store.getMode())
        for (mode in listOf(ManagerMode.MANUAL, ManagerMode.AUTO, ManagerMode.MANUAL)) {
            store.putMode(mode)
            store.init()
            assertEquals(mode, SqlControlStore(db).getMode())
        }
    }

    /** Columns that were dropped from the code are still in databases made by an older version. */
    @Test
    fun aDatabaseFromAnOlderVersionKeepsWorking() = runTest {
        val db = freshTestDb()
        transaction(db) {
            exec(
                "CREATE TABLE ocpp_charge_points (charge_point_id VARCHAR(64) PRIMARY KEY, accepted BOOLEAN DEFAULT 0 NOT NULL, " +
                    "vendor VARCHAR(128) NULL, model VARCHAR(128) NULL, firmware VARCHAR(128) NULL, " +
                    "smart_charging_supported BOOLEAN DEFAULT 0 NOT NULL, power_import_seen BOOLEAN DEFAULT 0 NOT NULL, last_boot_at BIGINT NULL)"
            )
            exec("INSERT INTO ocpp_charge_points (charge_point_id, accepted, vendor, model, firmware, last_boot_at) VALUES ('OLD', 1, 'Acme', 'X1', '1.0', 5)")
            exec(
                "CREATE TABLE ocpp_transactions (id INTEGER PRIMARY KEY AUTOINCREMENT, transaction_id INT NOT NULL, " +
                    "charge_point_id VARCHAR(64) NOT NULL, connector_id INT NOT NULL, id_tag VARCHAR(64) NULL, meter_start INT NOT NULL, " +
                    "meter_stop INT NULL, start_time BIGINT NOT NULL, stop_time BIGINT NULL, stop_reason VARCHAR(32) NULL)"
            )
            exec("INSERT INTO ocpp_transactions (transaction_id, charge_point_id, connector_id, id_tag, meter_start, meter_stop, start_time, stop_time) VALUES (4, 'OLD', 1, 'TAG1', 0, 700, 1, 2)")
        }
        val chargePoints = ChargePointStore(db).also { it.init() }
        val transactions = TransactionStore(db).also { it.init() }

        assertTrue(chargePoints.get("OLD")!!.accepted)
        chargePoints.recordBoot("OLD", "Acme", "X2")
        chargePoints.recordBoot("NEW", "Acme", "X2")
        assertEquals(mapOf("OLD" to true, "NEW" to false), chargePoints.all().associate { it.chargePointId to it.accepted })

        assertEquals(4, transactions.maxTransactionId())
        transactions.start(5, "OLD", 1, "TAG1", 700, 3)
        assertTrue(transactions.stop(5, "OLD", 900, 4, null))
        assertEquals(listOf(900, 700), transactions.recent(10).map { it.meterStop })
    }

    @Test
    fun anIdTagKeepsItsExpiryAndOneThatCannotBeReadIsLongPast() = runTest {
        val db = freshTestDb()
        val tags = IdTagStore(db).also { it.init() }
        val until = java.time.Instant.parse("2030-01-01T00:00:00Z")
        tags.put("TAG1", AuthorizationStatus.Accepted, until)
        assertEquals(until, tags.get("TAG1")?.expiresAt)
        tags.put("TAG1", AuthorizationStatus.Accepted)
        assertNull(tags.get("TAG1")?.expiresAt)

        transaction(db) { exec("UPDATE ${OcppIdTags.tableName} SET expiry_date = 'next summer'") }
        assertEquals(java.time.Instant.EPOCH, tags.get("TAG1")?.expiresAt)
    }
}
