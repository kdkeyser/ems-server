package io.konektis.cardata

import io.mockk.coEvery
import io.mockk.mockk
import kotlinx.coroutines.test.runTest
import java.time.Instant
import kotlin.test.*

class CarDataServiceTest {
    private class FakeStore(var saved: CarBattery? = null, val broken: Boolean = false) : CarBatteryStore {
        override fun init() {}
        override suspend fun get(vin: String) = if (broken) error("database is locked") else saved
        override suspend fun save(vin: String, battery: CarBattery) {
            if (broken) error("database is locked")
            saved = battery
        }
    }

    private val now = Instant.parse("2026-12-25T12:00:00Z")
    private val store = FakeStore()

    private fun service(
        store: CarBatteryStore = this.store, enabled: Boolean = true, auth: CarDataAuth = mockk(relaxed = true),
    ) = CarDataService(
        CarDataConfig(enabled = enabled, clientId = "cid", vin = "WBA1", socDescriptor = "soc.desc"),
        store, auth, mockk(relaxed = true), now = { now },
    )

    private fun message(soc: Int, time: String?) =
        """{"vin":"WBA1","data":{"soc.desc":{"value":$soc${time?.let { ""","timestamp":"$it"""" } ?: ""}}}}"""

    @Test
    fun `starts without a level`() = assertNull(service().batteryFlow.value)

    @Test
    fun `takes the level and the time BMW measured it, and stores both`() = runTest {
        val svc = service()
        svc.onMessage(message(64, "2026-12-25T09:00:00.000Z"))
        val expected = CarBattery(64, Instant.parse("2026-12-25T09:00:00Z"))
        assertEquals(expected, svc.batteryFlow.value)
        assertEquals(expected, store.saved)
    }

    @Test
    fun `uses the current time when BMW's is missing, unreadable or in the future`() = runTest {
        for (time in listOf(null, "t", "2026-12-26T00:00:00Z")) {
            val svc = service(FakeStore())
            svc.onMessage(message(64, time))
            assertEquals(CarBattery(64, now), svc.batteryFlow.value, "time: $time")
        }
    }

    @Test
    fun `an older measurement does not replace a newer one`() = runTest {
        val svc = service()
        svc.onMessage(message(70, "2026-12-25T10:00:00Z"))
        svc.onMessage(message(40, "2026-12-25T08:00:00Z"))
        assertEquals(70, svc.batteryFlow.value?.soc)
        assertEquals(70, store.saved?.soc)
    }

    @Test
    fun `ignores other descriptors`() = runTest {
        val svc = service()
        svc.onMessage(message(40, null))
        svc.onMessage("""{"vin":"WBA1","data":{"other":{"value":99}}}""")
        assertEquals(40, svc.batteryFlow.value?.soc)
    }

    @Test
    fun `a restart brings back the last level, even while BMW is unreachable`() = runTest {
        val last = CarBattery(64, Instant.parse("2026-12-24T09:00:00Z"))
        val auth = mockk<CarDataAuth>()
        coEvery { auth.ensureAuthorized() } throws IllegalStateException("BMW unreachable")
        val svc = service(FakeStore(last), auth = auth)
        svc.start()
        assertEquals(last, svc.batteryFlow.value)
    }

    @Test
    fun `without CarData there is no level`() = runTest {
        val svc = service(FakeStore(CarBattery(64, now)), enabled = false)
        svc.start()
        assertNull(svc.batteryFlow.value)
    }

    @Test
    fun `a database failure does not stop the live level`() = runTest {
        val svc = service(FakeStore(broken = true))
        svc.start()
        svc.onMessage(message(64, null))
        assertEquals(64, svc.batteryFlow.value?.soc)
    }
}
