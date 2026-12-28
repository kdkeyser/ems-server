package io.konektis.cardata

import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import java.time.Instant
import kotlin.test.*
import kotlin.time.Duration.Companion.minutes

@OptIn(ExperimentalCoroutinesApi::class)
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

    private val config = CarDataConfig(enabled = true, clientId = "cid", vin = "WBA1", socDescriptor = "soc.desc")
    private val cars = MutableStateFlow(config)

    private fun service(
        store: CarBatteryStore = this.store, enabled: Boolean = true,
        connect: (CarDataConfig, (CarState) -> Unit) -> CarConnection = { _, _ -> CarConnection { awaitCancellation() } },
    ) = CarDataService(cars.also { it.value = config.copy(enabled = enabled) }, store, connect, now = { now })

    /** Runs the service in the background of this test. */
    private fun TestScope.started(service: CarDataService) = service.also {
        backgroundScope.launch { it.start() }
        runCurrent()
    }

    private suspend fun CarDataService.onMessage(payload: String) = onMessage(payload, config)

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
    fun `ignores a level that cannot be a percentage`() = runTest {
        val svc = service()
        svc.onMessage(message(64, "2026-12-25T09:00:00Z"))
        for (soc in listOf(101, 6400, -1)) svc.onMessage(message(soc, "2026-12-25T10:00:00Z"))
        assertEquals(64, svc.batteryFlow.value?.soc)
        assertEquals(64, store.saved?.soc)
        for (soc in listOf(0, 100)) {
            svc.onMessage(message(soc, "2026-12-25T11:00:00Z"))
            assertEquals(soc, svc.batteryFlow.value?.soc)
        }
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
        val svc = started(service(FakeStore(last)) { _, _ -> CarConnection { error("BMW unreachable") } })
        assertEquals(last, svc.batteryFlow.value)
    }

    @Test
    fun `without CarData there is no level`() = runTest {
        val svc = started(service(FakeStore(CarBattery(64, now)), enabled = false))
        assertNull(svc.batteryFlow.value)
    }

    @Test
    fun `a database failure does not stop the live level`() = runTest {
        val svc = started(service(FakeStore(broken = true)))
        svc.onMessage(message(64, null))
        assertEquals(64, svc.batteryFlow.value?.soc)
    }

    /** Records which connections were opened and closed, in order. */
    private inner class Connections {
        val log = mutableListOf<String>()
        var report: (CarState) -> Unit = {}
        var deliver: suspend (String) -> Unit = {}
        var failWith: Exception? = null
        fun open(car: CarDataConfig, report: (CarState) -> Unit) = CarConnection { onMessage ->
            log += "open ${car.vin}"
            this.report = report
            deliver = onMessage
            try {
                failWith?.let { throw it }
                awaitCancellation()
            } finally {
                log += "close ${car.vin}"
            }
        }
    }

    @Test
    fun `changed settings close the connection and open a new one, the same settings don't`() = runTest {
        val connections = Connections()
        started(service(connect = connections::open))
        cars.value = config.copy()
        runCurrent()
        assertEquals(listOf("open WBA1"), connections.log)
        cars.value = config.copy(brokerPort = 9001)
        runCurrent()
        assertEquals(listOf("open WBA1", "close WBA1", "open WBA1"), connections.log)
    }

    @Test
    fun `switching the car off disconnects and clears the level`() = runTest {
        val connections = Connections()
        val svc = started(service(connect = connections::open))
        connections.deliver(message(64, null))
        cars.value = config.copy(enabled = false)
        runCurrent()
        assertEquals(listOf("open WBA1", "close WBA1"), connections.log)
        assertNull(svc.batteryFlow.value)
        assertEquals(CarState.Off, svc.stateFlow.value)
    }

    @Test
    fun `another car never shows the previous one's level`() = runTest {
        val levels = mutableMapOf("WBA2" to CarBattery(20, now))
        val store = object : CarBatteryStore {
            override fun init() {}
            override suspend fun get(vin: String) = levels[vin]
            override suspend fun save(vin: String, battery: CarBattery) { levels[vin] = battery }
        }
        val connections = Connections()
        val svc = started(service(store, connect = connections::open))
        val seen = mutableListOf<Int?>()
        backgroundScope.launch { svc.batteryFlow.collect { seen += it?.soc } }
        runCurrent()
        connections.deliver(message(64, null))
        runCurrent()
        cars.value = config.copy(vin = "WBA3")
        runCurrent()
        assertNull(svc.batteryFlow.value, "nothing known about this car yet")
        cars.value = config.copy(vin = "WBA2")
        runCurrent()
        assertEquals(20, svc.batteryFlow.value?.soc)
        assertEquals(listOf(null, 64, null, 20), seen)
        assertEquals(setOf("WBA1", "WBA2"), levels.keys)
    }

    @Test
    fun `reconnecting the same car keeps its level`() = runTest {
        val connections = Connections()
        val svc = started(service(FakeStore(broken = true), connect = connections::open))
        connections.deliver(message(64, null))
        cars.value = config.copy(brokerPort = 9001)
        runCurrent()
        assertEquals(64, svc.batteryFlow.value?.soc)
    }

    @Test
    fun `reports the connection's state, and why it stopped`() = runTest {
        val connections = Connections()
        val svc = started(service(connect = connections::open))
        assertEquals(CarState.Connecting, svc.stateFlow.value)
        connections.report(CarState.Connected)
        assertEquals(CarState.Connected, svc.stateFlow.value)
        for ((failure, reason) in listOf(
            CarLoginException(CarFailure.approval_expired, "too late") to CarFailure.approval_expired,
            IllegalStateException("boom") to CarFailure.error,
        )) {
            connections.failWith = failure
            cars.value = cars.value.copy(brokerPort = cars.value.brokerPort + 1)
            runCurrent()
            assertEquals(CarState.Failed(reason), svc.stateFlow.value)
        }
    }

    @Test
    fun `trying again only does something after a failure`() = runTest {
        val connections = Connections()
        val svc = started(service(connect = connections::open))
        svc.retry()
        runCurrent()
        assertEquals(listOf("open WBA1"), connections.log)
        connections.failWith = CarLoginException(CarFailure.approval_expired, "too late")
        cars.value = config.copy(brokerPort = 1)
        runCurrent()
        connections.failWith = null
        svc.retry()
        runCurrent()
        assertEquals(CarState.Connecting, svc.stateFlow.value)
        assertEquals("open WBA1", connections.log.last())
    }

    @Test
    fun `tells the car's name, and a new one doesn't cost the connection`() = runTest {
        val connections = Connections()
        val svc = started(service(connect = connections::open))
        assertNull(svc.viewFlow.first().name)
        cars.value = config.copy(name = "BMW iX1")
        runCurrent()
        assertEquals("BMW iX1", svc.viewFlow.first().name)
        assertEquals(listOf("open WBA1"), connections.log)
        cars.value = config.copy(name = "BMW iX1", enabled = false)
        runCurrent()
        assertNull(svc.viewFlow.first().name)
    }

    @Test
    fun `the link is lost once it has been down for five minutes, until it is back`() = runTest {
        val connections = Connections()
        val svc = started(service(connect = connections::open))
        suspend fun lost() = svc.viewFlow.first().linkLost
        connections.report(CarState.Connected)
        runCurrent()
        connections.report(CarState.Retrying)
        advanceTimeBy(4.minutes)
        assertFalse(lost())
        connections.report(CarState.Connected)
        runCurrent()
        connections.report(CarState.Retrying)
        advanceTimeBy(4.minutes)
        assertFalse(lost(), "a new drop counts from the start")
        connections.report(CarState.Connecting)
        advanceTimeBy(2.minutes)
        assertTrue(lost(), "trying is still down")
        connections.report(CarState.Connected)
        runCurrent()
        assertFalse(lost())
    }

    @Test
    fun `the link is lost at once when it needs a person, and stays so while trying again`() = runTest {
        val connections = Connections()
        val svc = started(service(connect = connections::open))
        suspend fun lost() = svc.viewFlow.first().linkLost
        for (state in listOf(CarState.ApprovalNeeded(null, "ABCD", 0), CarState.Failed(CarFailure.login_refused))) {
            connections.report(CarState.Connected)
            runCurrent()
            connections.report(state)
            runCurrent()
            assertTrue(lost(), "$state")
            connections.report(CarState.Connecting)
            runCurrent()
            assertTrue(lost(), "trying again after $state")
        }
        cars.value = config.copy(enabled = false)
        runCurrent()
        assertFalse(lost(), "switched off on purpose")
    }

    @Test
    fun `a failing car never stops the control loop beside it`() = runTest {
        var cycles = 0
        val scope = launch {
            launch { service(FakeStore(broken = true)) { _, _ -> error("can't even be created") }.start() }
            launch { repeat(5) { delay(1_000); cycles++ } }
        }
        advanceTimeBy(6_000)
        assertEquals(5, cycles)
        scope.cancel()
    }
}
