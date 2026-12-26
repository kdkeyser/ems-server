package io.konektis

import io.konektis.devices.DeviceUpdate
import io.konektis.devices.Volt
import io.konektis.devices.Watt
import io.konektis.devices.World
import io.konektis.devices.battery.Battery
import io.konektis.devices.charger.Charger
import io.konektis.devices.charger.ChargerConnection
import io.konektis.devices.charger.ChargerState
import io.konektis.devices.grid.Grid
import io.konektis.devices.grid.GridState
import io.konektis.devices.smartConsumers.SmartConsumer
import io.konektis.devices.solar.Solar
import io.konektis.devices.solar.SolarState
import io.mockk.coEvery
import io.mockk.just
import io.mockk.mockk
import io.mockk.runs
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlin.time.TimeSource
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.test.runTest

private fun makeWorld(
    solar: Map<String, Solar> = emptyMap(),
    charger: Charger? = null,
    battery: Battery? = null,
    heatPump: SmartConsumer? = null,
    grid: Grid = mockk<Grid>().also {
        coEvery { it.update() } just runs
        coEvery { it.getState() } returns DeviceUpdate(
            TimeSource.Monotonic.markNow(),
            GridState(Watt(0), Volt(230u))
        )
    }
): World = World(grid, charger, solar, heatPump, battery)

class DataCollectorHealthTest {

    @Test
    fun `refresh records Offline when device update throws`() = runTest {
        val solar = mockk<Solar>()
        coEvery { solar.update() } throws Exception("Connection refused: /192.168.1.20:502")
        coEvery { solar.getState() } returns null

        val collector = DataCollector(1, makeWorld(solar = mapOf("Sunny Boy 4" to solar)))
        collector.refresh()

        val status = collector.statusStateFlow.value
        assertNotNull(status)
        val solarStatus = status.devices.first { it.name == "Sunny Boy 4" }
        assertTrue(solarStatus.health is DeviceHealth.Offline)
        // Everyone can read this feed: the message itself, which usually has an address in it, is only logged.
        assertEquals("error", (solarStatus.health as DeviceHealth.Offline).lastError)
        assertNull((solarStatus.health as DeviceHealth.Offline).lastSeenAt)
    }

    @Test
    fun `refresh records Online with powerW when device update succeeds`() = runTest {
        val solar = mockk<Solar>()
        coEvery { solar.update() } just runs
        coEvery { solar.getState() } returns DeviceUpdate(
            TimeSource.Monotonic.markNow(),
            SolarState(Watt(1800))
        )

        val collector = DataCollector(1, makeWorld(solar = mapOf("Sunny Boy 4" to solar)))
        collector.refresh()

        val status = collector.statusStateFlow.value
        assertNotNull(status)
        val solarStatus = status.devices.first { it.name == "Sunny Boy 4" }
        assertTrue(solarStatus.health is DeviceHealth.Online)
        assertEquals(Watt(1800), (solarStatus.health as DeviceHealth.Online).powerW)
    }

    @Test
    fun `refresh preserves lastSeenAt from previous Online when device goes offline`() = runTest {
        val solar = mockk<Solar>()
        var callCount = 0
        coEvery { solar.update() } answers {
            callCount++
            if (callCount >= 2) throw Exception("timeout")
        }
        coEvery { solar.getState() } returns DeviceUpdate(
            TimeSource.Monotonic.markNow(),
            SolarState(Watt(1800))
        )

        val collector = DataCollector(1, makeWorld(solar = mapOf("Sunny Boy 4" to solar)))

        collector.refresh()
        val firstHealth = collector.statusStateFlow.value!!
            .devices.first { it.name == "Sunny Boy 4" }.health as DeviceHealth.Online
        val lastSeen = firstHealth.lastSeenAt

        collector.refresh()
        val offlineHealth = collector.statusStateFlow.value!!
            .devices.first { it.name == "Sunny Boy 4" }.health as DeviceHealth.Offline
        assertEquals(lastSeen, offlineHealth.lastSeenAt)
        assertEquals("error", offlineHealth.lastError)
    }

    @Test
    fun `refresh emits null totalSolarW when all solar devices are offline`() = runTest {
        val solar = mockk<Solar>()
        coEvery { solar.update() } throws Exception("timeout")
        coEvery { solar.getState() } returns null

        val collector = DataCollector(1, makeWorld(solar = mapOf("Sunny Boy 4" to solar)))
        collector.refresh()

        assertNull(collector.statusStateFlow.value!!.totalSolarW)
    }

    @Test
    fun `one failed device does not prevent other devices from being polled`() = runTest {
        val failingSolar = mockk<Solar>()
        coEvery { failingSolar.update() } throws Exception("Connection refused")
        coEvery { failingSolar.getState() } returns null

        val workingSolar = mockk<Solar>()
        coEvery { workingSolar.update() } just runs
        coEvery { workingSolar.getState() } returns DeviceUpdate(
            TimeSource.Monotonic.markNow(),
            SolarState(Watt(2000))
        )

        val collector = DataCollector(1, makeWorld(
            solar = mapOf("Solar 1" to failingSolar, "Solar 2" to workingSolar)
        ))
        collector.refresh()

        val statuses = collector.statusStateFlow.value!!.devices
        assertTrue(statuses.first { it.name == "Solar 1" }.health is DeviceHealth.Offline)
        assertTrue(statuses.first { it.name == "Solar 2" }.health is DeviceHealth.Online)
    }

    @Test
    fun `refresh surfaces charger connection in StatusState`() = runTest {
        val charger = mockk<Charger>()
        coEvery { charger.update() } just runs
        coEvery { charger.getState() } returns DeviceUpdate(
            TimeSource.Monotonic.markNow(),
            ChargerState(Watt(0), ChargerConnection.Connected)
        )

        val collector = DataCollector(1, makeWorld(charger = charger))
        collector.refresh()

        assertEquals(io.konektis.devices.charger.ChargerConnection.Connected, collector.statusStateFlow.value!!.chargerConnection)
    }

    @Test
    fun `refresh leaves chargerConnection null when the charger is offline`() = runTest {
        val charger = mockk<Charger>()
        coEvery { charger.update() } throws Exception("timeout")
        coEvery { charger.getState() } returns null

        val collector = DataCollector(1, makeWorld(charger = charger))
        collector.refresh()

        assertNull(collector.statusStateFlow.value!!.chargerConnection)
    }

    @Test
    fun `hung device poll times out and is marked offline`() = runTest {
        val solar = mockk<Solar>()
        coEvery { solar.update() } coAnswers { awaitCancellation() } // never returns
        coEvery { solar.getState() } returns null

        val collector = DataCollector(1, makeWorld(solar = mapOf("Sunny Boy 4" to solar)), pollTimeoutMs = 100)
        collector.refresh()

        val health = collector.statusStateFlow.value!!.devices.first { it.name == "Sunny Boy 4" }.health
        assertTrue(health is DeviceHealth.Offline)
    }

    @Test
    fun `an inverter may be called battery or charger`() = runTest {
        fun inverter(watts: Int) = mockk<Solar>().also {
            coEvery { it.update() } just runs
            coEvery { it.getState() } returns DeviceUpdate(TimeSource.Monotonic.markNow(), SolarState(Watt(watts)))
        }
        val battery = mockk<Battery>().also { coEvery { it.update() } throws Exception("off") }
        val world = makeWorld(solar = mapOf("battery" to inverter(1000), "Grid meter" to inverter(500)), battery = battery)
        val status = DataCollector(1, world).also { it.refresh() }.statusStateFlow.value!!
        assertEquals(listOf(Watt(1500), null, Watt(0)), listOf(status.totalSolarW, status.batteryW, status.gridW))
    }

    @Test
    fun `the solar total is unknown while one of the inverters is offline`() = runTest {
        val works = mockk<Solar>().also {
            coEvery { it.update() } just runs
            coEvery { it.getState() } returns DeviceUpdate(TimeSource.Monotonic.markNow(), SolarState(Watt(1000)))
        }
        val broken = mockk<Solar>().also { coEvery { it.update() } throws Exception("off") }
        val status = DataCollector(1, makeWorld(solar = mapOf("a" to works, "b" to broken))).also { it.refresh() }.statusStateFlow.value!!
        assertNull(status.totalSolarW)
    }
}
