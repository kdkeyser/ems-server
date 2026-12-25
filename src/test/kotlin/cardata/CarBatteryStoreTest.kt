package io.konektis.cardata

import io.konektis.ocpp.freshTestDb
import kotlinx.coroutines.test.runTest
import java.time.Instant
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

class CarBatteryStoreTest {
    @Test
    fun `keeps the latest level per car`() = runTest {
        val store = SqlCarBatteryStore(freshTestDb()).also { it.init() }
        assertNull(store.get("VIN1"))
        store.save("VIN1", CarBattery(64, Instant.ofEpochMilli(1_000)))
        store.save("VIN1", CarBattery(65, Instant.ofEpochMilli(2_000)))
        store.save("VIN2", CarBattery(10, Instant.ofEpochMilli(3_000)))
        assertEquals(CarBattery(65, Instant.ofEpochMilli(2_000)), store.get("VIN1"))
    }
}
