package io.konektis.ems

import io.konektis.devices.solar.SolarState
import io.konektis.devices.solar.Solar
import io.konektis.ChargerControl
import io.konektis.ChargerMode
import io.konektis.GlobalTimeSource
import io.konektis.ManagerMode
import io.konektis.config.ChargingCurrent
import io.konektis.config.Config
import io.konektis.config.Charger as ChargerConfig
import io.konektis.config.ChargerType
import io.konektis.config.Devices as DevicesConfig
import io.konektis.devices.Ampere
import io.konektis.devices.DeviceUpdate
import io.konektis.devices.Volt
import io.konektis.devices.Watt
import io.konektis.devices.World
import io.konektis.devices.battery.Battery
import io.konektis.devices.battery.BatteryState
import io.konektis.devices.charger.Charger
import io.konektis.devices.charger.ChargerCommand
import io.konektis.devices.charger.ChargerConnection
import io.konektis.devices.charger.ChargerState
import io.konektis.devices.grid.Grid
import io.konektis.devices.grid.GridState
import io.konektis.devices.smartConsumers.ConsumeMode
import io.konektis.devices.smartConsumers.SmartConsumer
import io.konektis.devices.smartConsumers.SmartConsumerState
import io.konektis.config.HeatPump
import io.konektis.config.HeatPumpType
import kotlin.time.Duration.Companion.minutes
import io.mockk.clearMocks
import io.mockk.coEvery
import io.mockk.coVerify
import io.mockk.just
import io.mockk.mockk
import io.mockk.runs
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.time.TestTimeSource
import kotlin.time.Duration
import kotlin.time.Duration.Companion.seconds

private fun grid(power: Int?): Grid = mockk<Grid>().also {
    coEvery { it.update() } just runs
    coEvery { it.getState() } returns power?.let { p ->
        DeviceUpdate(GlobalTimeSource.source.markNow(), GridState(Watt(p), Volt(230u)))
    }
}

private fun battery(power: Int?): Battery = mockk<Battery>(relaxed = true).also {
    coEvery { it.getState() } returns power?.let { p ->
        DeviceUpdate(GlobalTimeSource.source.markNow(), BatteryState(50u, Watt(p)))
    }
}

private fun charger(power: Int?): Charger = mockk<Charger>(relaxed = true).also {
    coEvery { it.getState() } returns power?.let { p ->
        DeviceUpdate(GlobalTimeSource.source.markNow(), ChargerState(Watt(p)))
    }
}

private fun heatpump(power: Int?): SmartConsumer = mockk<SmartConsumer>(relaxed = true).also {
    coEvery { it.getState() } returns power?.let { p ->
        DeviceUpdate(GlobalTimeSource.source.markNow(), SmartConsumerState(Watt(p)))
    }
}

private fun config(current: ChargingCurrent = ChargingCurrent(6.0, 32.0)) = Config(
    grid = mockk(relaxed = true),
    devices = DevicesConfig(
        charger = listOf(ChargerConfig(ChargerType.WebastoUnite, "c", "h", current))
    ),
    ocpp = mockk(relaxed = true),
    websocket = mockk(relaxed = true),
    refreshThreads = 1
)

class EnergyManagerTest {

    private val time = TestTimeSource()

    private fun manager(world: World) = EnergyManager(world, config(), SurplusPriorityStrategy(time = time), FakeControlStore(), time = time)

    /** Cycles at the usual pace. */
    private suspend fun EnergyManager.cycles(count: Int, each: Duration = 5.seconds) = repeat(count) { tick(); time += each }

    @Test fun `a minimum of 6,5 A is 7 A for solar charging too, as it is for the choice of a fixed current`() = runTest {
        // 7 A is 1610 W: 1500 W of sun is not enough to start, 1700 W is.
        for ((sun, expected) in listOf(1500 to ChargerCommand.Stop, 1700 to ChargerCommand.Charge(Ampere(7)))) {
            val ch = charger(0)
            val sent = mutableListOf<ChargerCommand>()
            coEvery { ch.apply(capture(sent)) } just runs
            val m = EnergyManager(
                World(grid(-sun), ch, emptyMap(), null, battery(0)), config(ChargingCurrent(6.5, 15.5)),
                SurplusPriorityStrategy(time = time), FakeControlStore(), time = time,
            )
            assertEquals(AmpRange(Ampere(7), Ampere(15)), m.chargerAmps)
            m.cycles(13)
            assertEquals(expected, sent.last())
        }
    }

    @Test fun `tier1 full data runs cascade and balances the measured grid`() = runTest {
        val bat = battery(0)
        // grid -3000 exporting, charger 0, heat pump 0 -> charger gets 13A (2990W).
        // Battery balances the MEASURED grid: target = 0 - (-3000) = +3000W.
        val world = World(grid(-3000), charger(0), emptyMap(), heatpump(0), bat)
        manager(world).tick()
        coVerify { bat.setChargingPower(Watt(3000)) }
    }

    @Test fun `tier2 missing charger reading still balances battery on grid`() = runTest {
        val bat = battery(200)
        // charger reading missing → degraded; balanceGrid(600,200)=200-600=-400
        val world = World(grid(600), charger(null), emptyMap(), heatpump(0), bat)
        manager(world).tick()
        coVerify { bat.setChargingPower(Watt(-400)) }
    }

    @Test fun `solar charging keeps following the sun without a heat pump reading`() = runTest {
        for (heatPump in listOf(heatpump(null), null)) { // offline, or none configured
            var gridW = -3000
            val g = mockk<Grid>(relaxed = true)
            coEvery { g.getState() } answers { DeviceUpdate(GlobalTimeSource.source.markNow(), GridState(Watt(gridW), Volt(230u))) }
            val ch = charger(0)
            val sent = mutableListOf<ChargerCommand>()
            coEvery { ch.apply(capture(sent)) } just runs
            val strategy = SurplusPriorityStrategy(startAfter = Duration.ZERO, stopAfter = 5.seconds, time = time)
            val m = EnergyManager(World(g, ch, emptyMap(), heatPump, battery(0)), config(), strategy, FakeControlStore())
            m.tick()
            gridW = 2000 // the sun is gone
            m.cycles(2)
            assertEquals(listOf(ChargerCommand.Charge(Ampere(13)), ChargerCommand.Charge(Ampere(6)), ChargerCommand.Stop), sent)
        }
    }

    @Test fun `a house without a battery charges the car on solar, one with an unreadable battery doesn't`() = runTest {
        for ((battery, expected) in listOf(null to ChargerCommand.Charge(Ampere(13)), battery(null) to ChargerCommand.Stop)) {
            val ch = charger(0)
            val sent = mutableListOf<ChargerCommand>()
            coEvery { ch.apply(capture(sent)) } just runs
            manager(World(grid(-3000), ch, emptyMap(), null, battery)).cycles(13)
            assertEquals(expected, sent.last())
        }
    }

    @Test fun `solar charging stops when the charger reading stays away, a fixed current goes on`() = runTest {
        val ch = charger(null)
        val sent = mutableListOf<ChargerCommand>()
        coEvery { ch.apply(capture(sent)) } just runs
        val m = manager(World(grid(3000), ch, emptyMap(), heatpump(0), battery(0)))
        m.cycles(6)
        assertEquals(emptyList(), sent, "a short gap changes nothing")
        m.tick()
        m.setCharging(ChargerControl(ChargerMode.FIXED, Ampere(10), charging = true))
        m.tick()
        assertEquals(listOf(ChargerCommand.Stop, ChargerCommand.Charge(Ampere(10))), sent)
    }

    @Test fun `blind releases after half a minute, however long the cycles take`() = runTest {
        val bat = battery(0)
        val world = World(grid(null), null, emptyMap(), null, bat)
        val m = manager(world)
        m.cycles(2, each = 15.seconds)
        coVerify(exactly = 0) { bat.releaseToInverter() }
        m.tick()
        coVerify(exactly = 1) { bat.releaseToInverter() }
        m.tick() // asked again in every blind cycle: the first time may have failed, and more is a no-op
        coVerify(exactly = 2) { bat.releaseToInverter() }
    }

    @Test fun `blind stops a solar-mode charger once the battery is released`() = runTest {
        val ch = charger(0)
        val world = World(grid(null), ch, emptyMap(), null, battery(0))
        val m = manager(world)
        m.cycles(6)
        coVerify(exactly = 0) { ch.apply(any()) } // solar mode: uncommanded while briefly blind
        m.tick()
        coVerify(exactly = 1) { ch.apply(ChargerCommand.Stop) }
    }

    @Test fun `a good reading starts the wait again`() = runTest {
        val bat = battery(0)
        val g = mockk<Grid>().also {
            coEvery { it.update() } just runs
            coEvery { it.getState() } returnsMany listOf(
                null, null, null,
                DeviceUpdate(GlobalTimeSource.source.markNow(), GridState(Watt(0), Volt(230u))),
                null, null, null
            )
        }
        val world = World(g, null, emptyMap(), null, bat)
        val m = manager(world)
        m.cycles(7, each = 10.seconds)
        coVerify(exactly = 0) { bat.releaseToInverter() } // blind twice, for 20 seconds
    }

    @Test fun `time in MANUAL does not count as time without readings`() = runTest {
        val ch = charger(0)
        val sent = mutableListOf<ChargerCommand>()
        coEvery { ch.apply(capture(sent)) } just runs
        val m = manager(World(grid(null), ch, emptyMap(), null, battery(0)))
        m.cycles(1)
        m.setMode(ManagerMode.MANUAL)
        m.cycles(20)
        m.setMode(ManagerMode.AUTO)
        sent.clear()
        m.cycles(6)
        assertEquals(emptyList(), sent)
        m.tick()
        assertEquals(listOf<ChargerCommand>(ChargerCommand.Stop), sent)
    }

    @Test fun `a command that keeps failing is logged when it starts and when its reason changes, with the cause`() {
        val buffer = io.konektis.logs.LogBuffer()
        io.konektis.logs.configureLogging(buffer)
        val bat = battery(0)
        val m = manager(World(grid(0), null, emptyMap(), null, bat))
        fun failing(reason: String?) {
            coEvery { bat.releaseToInverter() } answers { if (reason != null) throw java.io.IOException(reason) else true }
        }
        val lines = kotlinx.coroutines.runBlocking {
            m.setMode(ManagerMode.MANUAL)
            for (reason in listOf("no answer", "no answer", "refused", null, "refused")) { failing(reason); m.tick() }
            io.klogging.logger("io.konektis.test").info("last")
            val lines = mutableListOf<io.konektis.logs.LogLine>()
            kotlinx.coroutines.withTimeout(5_000) {
                while (lines.none { it.message == "last" }) { buffer.rows.flush { lines += it; true }; kotlinx.coroutines.delay(20) }
            }
            kotlinx.coroutines.delay(100) // lines can overtake each other
            buffer.rows.flush { lines += it; true }
            lines.filter { it.message == "Failed to release battery" }.sortedBy { it.at }
        }
        assertEquals(listOf("no answer", "refused", "refused"), lines.map { Regex("IOException: (.*)").find(it.details!!)!!.groupValues[1] })
    }

    @Test fun `MANUAL asks for the release every cycle, as a write that failed is otherwise never repeated`() = runTest {
        val bat = battery(0)
        val world = World(grid(-1000), charger(0), emptyMap(), null, bat)
        val m = manager(world)
        m.tick()                       // AUTO
        clearMocks(bat, answers = false, recordedCalls = true)
        m.setMode(ManagerMode.MANUAL)
        m.tick()                       // transition → release
        coVerify(exactly = 1) { bat.releaseToInverter() }
        m.tick()                       // the driver writes nothing once it is released
        coVerify(exactly = 2) { bat.releaseToInverter() }
    }

    @Test fun `setCharging updates chargerControlFlow`() = runTest {
        val world = World(grid(0), charger(0), emptyMap(), null, battery(0))
        val m = manager(world)
        m.setCharging(ChargerControl(charging = false))
        assertEquals(false, m.chargerControlFlow.value.charging)
    }

    @Test fun `stop forces charger to zero amps in AUTO`() = runTest {
        val ch = charger(0)
        // Strong export would normally give the charger surplus amps; Stop overrides to 0.
        val world = World(grid(-5000), ch, emptyMap(), heatpump(0), battery(0))
        val m = manager(world)
        m.setCharging(ChargerControl(ChargerMode.SOLAR, Ampere(16), charging = false))
        m.tick()
        coVerify { ch.apply(ChargerCommand.Stop) }
    }

    @Test fun `fixed mode sets clamped amps in AUTO`() = runTest {
        val ch = charger(0)
        val world = World(grid(0), ch, emptyMap(), heatpump(0), battery(0))
        val m = manager(world)
        m.setCharging(ChargerControl(ChargerMode.FIXED, Ampere(16), true))
        m.tick()
        coVerify { ch.apply(ChargerCommand.Charge(Ampere(16))) }
    }

    @Test fun `MANUAL auto-reverts solar to fixed, battery untouched`() = runTest {
        val ch = charger(0)
        val bat = battery(0)
        val world = World(grid(-3000), ch, emptyMap(), heatpump(0), bat)
        val m = manager(world)
        m.setMode(ManagerMode.MANUAL)
        m.setCharging(ChargerControl(ChargerMode.SOLAR, Ampere(16), true)) // solar is meaningless in MANUAL -> fixed 16A
        m.tick()
        coVerify { ch.apply(ChargerCommand.Charge(Ampere(16))) }
        coVerify(exactly = 0) { bat.setChargingPower(any()) }
    }

    @Test fun `stop forces zero in MANUAL`() = runTest {
        val ch = charger(0)
        val world = World(grid(-3000), ch, emptyMap(), heatpump(0), battery(0))
        val m = manager(world)
        m.setMode(ManagerMode.MANUAL)
        m.setCharging(ChargerControl(charging = false))
        m.tick()
        coVerify { ch.apply(ChargerCommand.Stop) }
    }

    @Test fun `no car connected forces charger to zero despite surplus`() = runTest {
        val ch = mockk<Charger>(relaxed = true).also {
            coEvery { it.getState() } returns DeviceUpdate(
                GlobalTimeSource.source.markNow(),
                ChargerState(Watt(0), ChargerConnection.NotConnected)
            )
        }
        val world = World(grid(-5000), ch, emptyMap(), heatpump(0), battery(0))
        manager(world).tick()
        coVerify { ch.apply(ChargerCommand.Stop) }
    }

    @Test fun `stale grid reading is treated as missing and triggers blind release`() = runTest {
        val ts = TestTimeSource()
        val staleMark = ts.markNow()
        ts += 60.seconds // reading is now 60s old — well past STALE_AFTER
        val g = mockk<Grid>().also {
            coEvery { it.update() } just runs
            coEvery { it.getState() } returns DeviceUpdate(staleMark, GridState(Watt(0), Volt(230u)))
        }
        val bat = battery(0)
        val world = World(g, null, emptyMap(), null, bat)
        val m = manager(world)
        m.cycles(7)
        coVerify(exactly = 1) { bat.releaseToInverter() }
    }

    @Test fun `reading just under the staleness threshold is still used`() = runTest {
        val ts = TestTimeSource()
        val freshMark = ts.markNow()
        ts += 10.seconds // under the 15s threshold
        val g = mockk<Grid>().also {
            coEvery { it.update() } just runs
            coEvery { it.getState() } returns DeviceUpdate(freshMark, GridState(Watt(600), Volt(230u)))
        }
        val bat = battery(200)
        val world = World(g, null, emptyMap(), null, bat)
        manager(world).tick()
        // Degraded tier ran on the (fresh) reading: balanceGrid(600, 200) = 200 - 600 = -400
        coVerify { bat.setChargingPower(Watt(-400)) }
    }

    @Test fun `loadControl restores persisted fixed amps`() = runTest {
        val store = FakeControlStore()
        store.put("c", io.konektis.ChargerMode.FIXED, 10, true) // config() charger name is "c"
        val ch = charger(0)
        val world = World(grid(0), ch, emptyMap(), heatpump(0), battery(0))
        val m = EnergyManager(world, config(), SurplusPriorityStrategy(), store)
        m.loadControl()
        m.tick()
        coVerify { ch.apply(ChargerCommand.Charge(Ampere(10))) }
    }

    @Test fun `manual mode survives a restart, and the battery is left alone`() = runTest {
        val noCharger = config().copy(devices = DevicesConfig())
        for ((config, ch) in listOf(config() to charger(0), noCharger to null)) {
            val store = FakeControlStore()
            fun start(bat: Battery) = EnergyManager(World(grid(-3000), ch, emptyMap(), heatpump(0), bat), config, SurplusPriorityStrategy(), store)
            start(battery(0)).apply { loadControl(); setMode(ManagerMode.MANUAL) }

            val bat = battery(0)
            val restarted = start(bat).apply { loadControl() }
            assertEquals(ManagerMode.MANUAL, restarted.modeFlow.value)
            repeat(2) { restarted.tick() }
            coVerify(exactly = 0) { bat.setChargingPower(any()) }
            coVerify(atLeast = 1) { bat.releaseToInverter() } // the server before it may have been steering

            restarted.setMode(ManagerMode.AUTO)
            assertEquals(ManagerMode.AUTO, start(battery(0)).apply { loadControl() }.modeFlow.value)
        }
    }

    @Test fun `the first start is automatic`() = runTest {
        val m = manager(World(grid(0), null, emptyMap(), null, battery(0)))
        m.loadControl()
        assertEquals(ManagerMode.AUTO, m.modeFlow.value)
    }

    // --- storing heat ---

    /** An EMS whose heat pump, battery (+1500 W, 95 %) and grid (-2500 W: export) leave 3000 W for storing heat. */
    private class HeatHouse(on: Boolean = true, withBattery: Boolean = true) {
        val asked = mutableListOf<ConsumeMode>()
        var hpWatts: Int? = 500
        var gridWatts: Int? = -2500
        var strategy: Strategy = SurplusPriorityStrategy()
        val time = TestTimeSource()
        private fun <T> now(value: T) = DeviceUpdate(GlobalTimeSource.source.markNow(), value)
        val pump = mockk<SmartConsumer>(relaxed = true).also {
            coEvery { it.getState() } answers { hpWatts?.let { w -> now(SmartConsumerState(Watt(w))) } }
            coEvery { it.setConsumeMode(capture(asked)) } just runs
        }
        private val meter = mockk<Grid>(relaxed = true).also {
            coEvery { it.getState() } answers { gridWatts?.let { w -> now(GridState(Watt(w), Volt(230u))) } }
        }
        private val battery = mockk<Battery>(relaxed = true).also {
            coEvery { it.getState() } answers { now(BatteryState(95u, Watt(1500))) }
        }
        private val config = config().let { c ->
            c.copy(devices = c.devices.copy(heatPump = listOf(HeatPump(HeatPumpType.DaikinHomeHub, "hp", "h", storeSolarHeat = on))))
        }
        private val live = object : Strategy {
            override val usesSolarSurplus get() = strategy.usesSolarSurplus
            override fun decide(snapshot: WorldSnapshot) = strategy.decide(snapshot)
        }
        // The charger can't be read: storing heat doesn't need it, the grid meter includes it.
        val ems = EnergyManager(World(meter, charger(null), emptyMap(), pump, battery.takeIf { withBattery }), config, live, FakeControlStore(), heatStorage = HeatStorage(time))
        suspend fun sun(): ConsumeMode? { ems.tick(); time += 5.minutes; ems.tick(); return asked.lastOrNull() }
    }

    @Test fun `asks the heat pump to store what is left over, and for normal before that`() = runTest {
        val house = HeatHouse()
        assertEquals(ConsumeMode.StoreHeat(Watt(3_000)), house.sun())
        assertEquals(ConsumeMode.Normal, house.asked.first(), "undoes whatever an earlier version left behind")
        assertEquals(true, house.ems.storingHeatFlow.value)
    }

    @Test fun `without a battery, all that is exported can be stored as heat`() = runTest {
        val house = HeatHouse(withBattery = false)
        assertEquals(ConsumeMode.StoreHeat(Watt(3_000)), house.sun()) // 2500 exported + 500 the heat pump uses already
    }

    @Test fun `turned off, the heat pump is only ever asked for normal`() = runTest {
        val house = HeatHouse(on = false)
        house.sun()
        house.gridWatts = 6_000 // a dark evening
        house.sun()
        assertEquals(setOf<ConsumeMode>(ConsumeMode.Normal), house.asked.toSet())
    }

    @Test fun `manual mode and 'battery only' end storing heat`() = runTest {
        val manual = HeatHouse().apply { sun(); ems.setMode(ManagerMode.MANUAL); ems.tick() }
        assertEquals(ConsumeMode.Normal, manual.asked.last())
        assertEquals(false, manual.ems.storingHeatFlow.value)
        val batteryOnly = HeatHouse().apply { sun(); strategy = SimpleGridCompensationStrategy(); ems.tick() }
        assertEquals(ConsumeMode.Normal, batteryOnly.asked.last())
    }

    @Test fun `without a grid reading storing heat ends`() = runTest {
        val house = HeatHouse().apply { sun(); gridWatts = null; ems.tick(); time += 30.seconds; ems.tick() }
        assertEquals(ConsumeMode.Normal, house.asked.last())
    }

    @Test fun `a heat pump without a reading is asked for normal once if it was storing heat, and is then left alone`() = runTest {
        val house = HeatHouse().apply { sun(); hpWatts = null; asked.clear(); repeat(3) { ems.tick() } }
        assertEquals(listOf<ConsumeMode>(ConsumeMode.Normal), house.asked)
        assertEquals(false, house.ems.storingHeatFlow.value)
        house.hpWatts = 500
        house.ems.tick()
        assertEquals(ConsumeMode.Normal, house.asked.last())
    }

    @Test fun `a heat pump without a reading that can't be reached is asked again, until it stops storing heat`() = runTest {
        val house = HeatHouse().apply { sun(); hpWatts = null }
        var attempts = 0
        coEvery { house.pump.setConsumeMode(any()) } answers { if (++attempts < 3) throw java.io.IOException("no answer") }
        repeat(5) { house.ems.tick() }
        assertEquals(3, attempts)
        assertEquals(false, house.ems.storingHeatFlow.value)
    }

    @Test fun `a heat pump that was not storing heat and can't be read is left alone, so that it can't delay the next cycle`() = runTest {
        val house = HeatHouse(on = false).apply { sun(); hpWatts = null; asked.clear(); repeat(3) { ems.tick() } }
        assertEquals(emptyList(), house.asked)
    }

    @Test fun `a heat pump that refuses is not shown as storing heat`() = runTest {
        val house = HeatHouse()
        coEvery { house.pump.setConsumeMode(any()) } throws java.io.IOException("refused")
        house.sun()
        assertEquals(false, house.ems.storingHeatFlow.value)
    }

    @Test fun `the battery is set before the charger, which can take long to answer`() = runTest {
        val order = mutableListOf<String>()
        val b = battery(0).also { coEvery { it.setChargingPower(any()) } answers { order += "battery" } }
        val c = charger(0).also { coEvery { it.apply(any()) } answers { order += "charger" } }
        manager(World(grid(1000), c, emptyMap(), null, b)).tick()
        assertEquals(listOf("battery", "charger"), order)
    }

    @Test fun `solar is unknown while one of the inverters can't be read`() = runTest {
        fun inverter(power: Int?) = mockk<Solar>(relaxed = true).also {
            coEvery { it.getState() } returns power?.let { p -> DeviceUpdate(GlobalTimeSource.source.markNow(), SolarState(Watt(p))) }
        }
        suspend fun solar(vararg power: Int?) =
            manager(World(grid(0), null, power.withIndex().associate { (i, p) -> "$i" to inverter(p) }, null, null)).buildEMSState().solarPower
        assertEquals(Watt(3500), solar(3000, 500))
        assertEquals(null, solar(3000, null))
        assertEquals(null, solar())
    }

    @Test fun `a charger that doesn't answer holds up a cycle for a few seconds only`() = runTest {
        val c = charger(0).also { coEvery { it.apply(any()) } coAnswers { kotlinx.coroutines.awaitCancellation() } }
        manager(World(grid(1000), c, emptyMap(), null, battery(0))).tick()
        assertEquals(5_000, testScheduler.currentTime)
    }

    @Test fun `a chosen current stays within what the charger may have`() = runTest {
        val m = manager(World(grid(0), charger(0), emptyMap(), null, battery(0)))
        val range = m.chargerAmps!!
        for ((asked, kept) in listOf(1 to range.min.value, 99 to range.max.value, range.min.value + 1 to range.min.value + 1)) {
            m.setCharging(ChargerControl(ChargerMode.FIXED, Ampere(asked), charging = true))
            assertEquals(Ampere(kept), m.chargerControlFlow.value.fixedAmps)
        }
    }
}
