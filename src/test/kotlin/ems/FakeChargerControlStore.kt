package io.konektis.ems

import io.konektis.ocpp.db.ChargerControlRecord
import io.konektis.ocpp.db.ChargerControlStore

/** In-memory ChargerControlStore for EnergyManager tests. */
class FakeChargerControlStore : ChargerControlStore {
    private val records = mutableMapOf<String, ChargerControlRecord>()
    override fun init() {}
    override suspend fun get(id: String): ChargerControlRecord? = records[id]
    override suspend fun put(id: String, mode: io.konektis.ChargerMode, fixedAmps: Int, charging: Boolean) {
        records[id] = ChargerControlRecord(id, mode, fixedAmps, charging)
    }
}
