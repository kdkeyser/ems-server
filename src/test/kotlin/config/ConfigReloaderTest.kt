package io.konektis.config

import io.konektis.devices.charger.ChargerState
import io.konektis.devices.charger.ChargerConnection
import io.konektis.devices.charger.ChargerCommand
import io.konektis.devices.battery.BatteryState
import io.konektis.devices.Ampere
import io.konektis.ChargerMode
import io.konektis.ChargerControl
import io.konektis.FakeModbusDevice
import io.konektis.GlobalTimeSource
import io.konektis.devices.DeviceUpdate
import io.konektis.devices.Volt
import io.konektis.devices.Watt
import io.konektis.devices.World
import io.konektis.devices.WorldHolder
import io.konektis.devices.battery.SMABattery
import io.konektis.devices.charger.Webasto
import io.konektis.devices.grid.GridState
import io.konektis.devices.smartConsumers.ConsumeMode
import io.konektis.devices.smartConsumers.SmartConsumer
import io.konektis.ems.ConfiguredStrategy
import io.konektis.ems.EnergyManager
import io.konektis.ems.FakeControlStore
import io.mockk.coEvery
import io.mockk.coVerify
import io.mockk.coVerifyOrder
import io.mockk.mockk
import io.mockk.verify
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.sync.Mutex
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotSame
import kotlin.test.assertSame
import kotlin.test.assertTrue
import kotlin.time.Duration.Companion.milliseconds
import io.konektis.devices.battery.Battery as BatteryDevice
import io.konektis.devices.charger.Charger as ChargerDevice
import io.konektis.devices.grid.Grid as GridDevice

class ConfigReloaderTest {
    private val base = Config(
        grid = Grid(GridMeterType.P1HomeWizard, "127.0.0.1"),
        devices = Devices(
            solar = listOf(Solar(SolarType.SMA_Sunny_Boy, "Roof", "127.0.0.1")),
            charger = listOf(Charger(ChargerType.OCPP, "Garage", chargingCurrent = ChargingCurrent(6.0, 16.0), chargePointId = "CP1")),
        ),
        ocpp = OcppConfig(300),
        configSource = ConfigSource.database,
    )
    private val renamed = base.copy(devices = base.devices.copy(solar = listOf(base.devices.solar[0].copy(name = "Shed"))))

    private fun world(battery: BatteryDevice? = null, heatPump: SmartConsumer? = null, gridW: Int = 0): World {
        val grid = mockk<GridDevice>(relaxed = true)
        coEvery { grid.getState() } answers { DeviceUpdate(GlobalTimeSource.source.markNow(), GridState(Watt(gridW), Volt(230u))) }
        return World(grid, null, emptyMap(), heatPump, battery)
    }

    private fun reloader(holder: WorldHolder, build: (Config) -> World) = ConfigReloader(base, holder, build, Mutex())

    private fun until(what: String, condition: () -> Boolean) {
        repeat(100) { if (condition()) return else Thread.sleep(20) }
        throw AssertionError("not within 2 s: $what")
    }

    @Test fun `changing a device releases the battery before the new graph steers it`() = runBlocking<Unit> {
        FakeModbusDevice().use { device ->
            val holder = WorldHolder(world(SMABattery("127.0.0.1", device.port), gridW = -1000))
            var config = base
            val manager = EnergyManager(holder, { config }, ConfiguredStrategy { config.strategy }, FakeControlStore())
            suspend fun cycle() { holder.current.battery!!.update(); manager.tick() }
            val reloader = reloader(holder) { world(SMABattery("127.0.0.1", device.port), gridW = -1000) }

            cycle()
            assertEquals(listOf("write 40151=802", "write 40149"), device.events.map { it.substringBefore("=-") })
            device.events.clear()

            config = renamed
            reloader.apply(config)
            until("803, then the old connection closes") { device.events.toList() == listOf("write 40151=803", "closed") }
            cycle()
            assertEquals(
                listOf("write 40151=803", "closed", "write 40151=802", "write 40149"),
                device.events.map { it.substringBefore("=-") },
            )
        }
    }

    @Test fun `changing only settings leaves the devices alone`() = runBlocking<Unit> {
        val battery = mockk<BatteryDevice>(relaxed = true)
        val before = world(battery)
        val holder = WorldHolder(before)
        var built = 0
        val reloader = reloader(holder) { built++; world() }
        reloader.apply(base.copy(pollIntervalMs = 2_000, ocpp = base.ocpp.copy(acceptUnknownIdTags = false)))
        reloader.apply(base.copy(strategy = StrategyType.SimpleGridCompensation))
        reloader.apply(base.copy(devices = base.devices.copy(car = listOf(Car(CarType.BMW)))))
        val current = base.devices.charger[0].copy(chargingCurrent = ChargingCurrent(6.0, 10.0))
        reloader.apply(base.copy(devices = base.devices.copy(charger = listOf(current))))
        assertEquals(0, built)
        assertSame(before, holder.current)
        coVerify(exactly = 0) { battery.releaseToInverter() }
        verify(exactly = 0) { battery.close() }
    }

    @Test fun `a failing release doesn't stop the swap`() = runBlocking<Unit> {
        val battery = mockk<BatteryDevice>(relaxed = true)
        coEvery { battery.releaseToInverter() } throws IllegalStateException("offline")
        val after = world()
        val holder = WorldHolder(world(battery))
        reloader(holder) { after }.apply(renamed)
        assertSame(after, holder.current)
        verify { battery.close() }
    }

    @Test fun `a graph that can't be built keeps the old one steering, and the next change still applies`() = runBlocking<Unit> {
        val battery = mockk<BatteryDevice>(relaxed = true)
        val before = world(battery)
        val holder = WorldHolder(before)
        var broken = true
        val reloader = reloader(holder) { if (broken) error("broken") else world() }
        reloader.apply(renamed)
        assertSame(before, holder.current)
        coVerify(exactly = 0) { battery.releaseToInverter() }
        broken = false
        reloader.apply(renamed)
        assertNotSame(before, holder.current)
    }

    @Test fun `the heat pump goes back to normal when its driver is replaced`() = runBlocking<Unit> {
        val heatPump = mockk<SmartConsumer>(relaxed = true)
        reloader(WorldHolder(world(heatPump = heatPump))) { world() }.apply(renamed)
        coVerifyOrder { heatPump.setConsumeMode(ConsumeMode.Normal); heatPump.close() }
    }

    @Test fun `storing heat can be turned on without reconnecting the devices`() = runBlocking<Unit> {
        val pump = HeatPump(HeatPumpType.DaikinHomeHub, "Heat Pump", "127.0.0.1")
        fun with(pump: HeatPump) = base.copy(devices = base.devices.copy(heatPump = listOf(pump)))
        val before = world()
        val holder = WorldHolder(before)
        val reloader = ConfigReloader(with(pump), holder, { world() }, Mutex())
        reloader.apply(with(pump.copy(storeSolarHeat = true, storeFromWatts = 3_000)))
        assertSame(before, holder.current)
        reloader.apply(with(pump.copy(host = "127.0.0.2")))
        assertNotSame(before, holder.current)
    }

    @Test fun `a replaced Webasto stops its keepalive and closes its connection`() = runBlocking<Unit> {
        FakeModbusDevice().use { device ->
            val webasto = Webasto("127.0.0.1", device.port, keepAliveEvery = 50.milliseconds)
            val holder = WorldHolder(world().copy(charger = webasto))
            until("keepalives arrive") { device.events.count { it == "write 6000=1" } >= 3 }
            reloader(holder) { world() }.apply(renamed)
            until("the connection closes") { "closed" in device.events }
            device.events.clear()
            Thread.sleep(500)
            assertTrue(device.events.isEmpty(), "still talking: ${device.events}")
        }
    }

    @Test fun `under 'battery only', solar charging stops, and users can still start and stop`() = runBlocking<Unit> {
        val sent = mutableListOf<ChargerCommand>()
        val charger = mockk<ChargerDevice>(relaxed = true)
        coEvery { charger.apply(capture(sent)) } returns Unit
        coEvery { charger.getState() } answers {
            DeviceUpdate(GlobalTimeSource.source.markNow(), ChargerState(Watt(3680), ChargerConnection.Charging))
        }
        val battery = mockk<BatteryDevice>(relaxed = true)
        coEvery { battery.getState() } answers { DeviceUpdate(GlobalTimeSource.source.markNow(), BatteryState(50u, Watt(0))) }
        val config = base.copy(strategy = StrategyType.SimpleGridCompensation)
        val holder = WorldHolder(world(battery, gridW = 3000).copy(charger = charger))
        val manager = EnergyManager(holder, { config }, ConfiguredStrategy { config.strategy }, FakeControlStore())
        suspend fun commanded(control: ChargerControl): ChargerCommand? {
            sent.clear()
            manager.setCharging(control)
            manager.tick()
            return sent.lastOrNull()
        }
        assertEquals(ChargerCommand.Stop, commanded(ChargerControl(ChargerMode.SOLAR, Ampere(16), charging = true)))
        assertEquals(ChargerCommand.Charge(Ampere(10)), commanded(ChargerControl(ChargerMode.FIXED, Ampere(10), charging = true)))
        assertEquals(ChargerCommand.Stop, commanded(ChargerControl(ChargerMode.FIXED, Ampere(10), charging = false)))
    }

    @Test fun `a battery that misses the first release is asked again before its connection closes`() = runBlocking<Unit> {
        val battery = mockk<BatteryDevice>(relaxed = true)
        coEvery { battery.releaseToInverter() } throws java.io.IOException("reset") andThen true
        reloader(WorldHolder(world(battery))) { world() }.apply(renamed)
        coVerify(exactly = 2) { battery.releaseToInverter() }
        coVerifyOrder { battery.releaseToInverter(); battery.close() }
    }

    @Test fun `a stopped charger stays stopped after it is renamed and the server restarts`() = runBlocking<Unit> {
        fun named(name: String) = base.copy(devices = base.devices.copy(
            charger = listOf(Charger(ChargerType.WebastoUnite, name, host = "127.0.0.1", chargingCurrent = ChargingCurrent(6.0, 16.0)))))
        val store = FakeControlStore()
        var config = named("Garage")
        fun manager() = EnergyManager(WorldHolder(world()), { config }, ConfiguredStrategy { config.strategy }, store)
        val stopped = ChargerControl(ChargerMode.FIXED, Ampere(10), charging = false)
        val before = manager()
        before.loadControl()
        before.setCharging(stopped)
        config = named("Carport")
        before.tick()
        val restarted = manager()
        restarted.loadControl()
        assertEquals(stopped, restarted.chargerControlFlow.value)
    }
}
