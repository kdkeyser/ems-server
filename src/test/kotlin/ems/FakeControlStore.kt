package io.konektis.ems

import io.konektis.ocpp.db.ChargerControlRecord
import io.konektis.ocpp.db.ControlStore

/** In-memory ControlStore for EnergyManager tests. */
class FakeControlStore : ControlStore {
    private val records = mutableMapOf<String, ChargerControlRecord>()
    private var mode: io.konektis.ManagerMode? = null
    override fun init() {}
    override suspend fun getMode() = mode
    override suspend fun putMode(mode: io.konektis.ManagerMode) { this.mode = mode }
    override suspend fun get(id: String): ChargerControlRecord? = records[id]
    override suspend fun put(id: String, mode: io.konektis.ChargerMode, fixedAmps: Int, charging: Boolean) {
        records[id] = ChargerControlRecord(id, mode, fixedAmps, charging)
    }
}
