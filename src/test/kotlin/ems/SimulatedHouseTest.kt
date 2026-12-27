package io.konektis.ems

import io.konektis.ChargerControl
import io.konektis.ChargerMode
import io.konektis.GlobalTimeSource
import io.konektis.ManagerMode
import io.konektis.config.Charger as ChargerConfig
import io.konektis.config.ChargerType
import io.konektis.config.ChargingCurrent
import io.konektis.config.Config
import io.konektis.config.Devices as DevicesConfig
import io.konektis.config.Grid as GridConfig
import io.konektis.config.GridMeterType
import io.konektis.config.HeatPump
import io.konektis.config.HeatPumpType
import io.konektis.config.OcppConfig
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
import io.konektis.devices.grid.MonthPeak
import io.konektis.devices.smartConsumers.ConsumeMode
import io.konektis.devices.smartConsumers.SmartConsumer
import io.konektis.devices.smartConsumers.SmartConsumerState
import io.konektis.devices.solar.Solar
import io.konektis.devices.solar.SolarState
import kotlinx.coroutines.test.runTest
import java.time.Instant
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlin.time.Duration
import kotlin.time.Duration.Companion.hours
import kotlin.time.Duration.Companion.minutes
import kotlin.time.Duration.Companion.seconds
import kotlin.time.TestTimeSource
import kotlin.time.toJavaDuration

/**
 * A house in which every device does what it is told and the grid meter shows the result, so that the parts
 * of the EMS react to each other. All in watts.
 */
private class SimulatedHouse(var sun: Int, var charge: Int, val base: Int = 0, solarPanels: Boolean = true) {
    var plugged = false
    /** Devices that don't answer. */
    var solarSilent = false
    var chargerSilent = false
    var heatPumpSilent = false
    /** What each device can really take. The EMS isn't told: it only sees what is used. */
    var batteryTakes = if (charge >= 100) 0 else 2_500
    var carTakes = 7_400
    var heatTakes = 20_000

    private var importedWh = 0.0
    private var batteryAsked = 0
    private var carAllowed = 0
    private var heatAllowed = 0
    val battery get() = batteryAsked.coerceIn(-2_500, batteryTakes)
    val car get() = minOf(carAllowed, carTakes)
    val heat get() = minOf(heatAllowed, heatTakes)
    val grid get() = base + car + heat + battery - sun

    private fun <T> now(value: T) = DeviceUpdate(GlobalTimeSource.source.markNow(), value)
    private val time = TestTimeSource()
    private val begin = time.markNow()

    private val world = World(
        grid = object : Grid {
            override suspend fun update() {}
            override suspend fun getState() = now(GridState(Watt(grid), Volt(230u), importedWh, MonthPeak(Watt(3_000), null)))
        },
        charger = object : Charger {
            override suspend fun update() {}
            override suspend fun getState() =
                if (chargerSilent) null else now(ChargerState(Watt(car), if (plugged) ChargerConnection.Connected else ChargerConnection.NotConnected))
            override suspend fun apply(cmd: ChargerCommand) {
                carAllowed = when (cmd) {
                    is ChargerCommand.Charge -> (cmd.current * Volt(230u)).value
                    is ChargerCommand.Stop -> 0
                }
            }
        },
        solar = if (!solarPanels) emptyMap() else mapOf("Roof" to object : Solar {
            override suspend fun update() {}
            override suspend fun getState() = if (solarSilent) null else now(SolarState(Watt(sun)))
        }),
        heatPump = object : SmartConsumer {
            override suspend fun update() {}
            override suspend fun getState() = if (heatPumpSilent) null else now(SmartConsumerState(Watt(heat)))
            override suspend fun setConsumeMode(consumeMode: ConsumeMode) {
                heatAllowed = when (consumeMode) {
                    is ConsumeMode.StoreHeat -> consumeMode.limit.value
                    ConsumeMode.Normal -> 0
                }
            }
        },
        battery = object : Battery {
            override suspend fun update() {}
            override suspend fun getState() = now(BatteryState(charge.toUShort(), Watt(battery)))
            override suspend fun setChargingPower(power: Watt) { batteryAsked = power.value }
            override suspend fun releaseToInverter() = true
        },
    )
    private val config = Config(
        grid = GridConfig(GridMeterType.P1HomeWizard, "h"),
        devices = DevicesConfig(
            charger = listOf(ChargerConfig(ChargerType.OCPP, "c", ChargingCurrent(6.0, 16.0), "CP1")),
            heatPump = listOf(HeatPump(HeatPumpType.DaikinHomeHub, "hp", "h", storeSolarHeat = true, storeFromWatts = 2_000)),
        ),
        ocpp = OcppConfig(300),
    )
    val ems = EnergyManager(world, config, SurplusPriorityStrategy(time = time), FakeControlStore(), heatStorage = HeatStorage(time), time = time) { Instant.EPOCH + begin.elapsedNow().toJavaDuration() }

    val peak get() = ems.peakFlow.value
    val spare get() = ems.spareFlow.value

    suspend fun pass(duration: Duration) = repeat((duration / 5.seconds).toInt()) { ems.tick(); time += 5.seconds; importedWh += maxOf(grid, 0) * 5 / 3600.0 }
}

/** The order for solar power: the car, the battery, and what is left as heat. */
class SimulatedHouseTest {
    @Test fun `a car plugged in while heat is stored gets the sun`() = runTest {
        val house = SimulatedHouse(sun = 3_500, charge = 100)
        house.pass(10.minutes)
        assertEquals(3_500, house.heat)
        house.plugged = true
        house.pass(2.minutes)
        assertEquals(15 * 230, house.car)
        house.pass(10.minutes)
        assertEquals(0, house.heat, "too little is left for storing heat")
        assertEquals(15 * 230, house.car, "goes on when storing ends")
    }

    @Test fun `a charging car takes more when the sun does, before the heat pump`() = runTest {
        val house = SimulatedHouse(sun = 2_300, charge = 100).apply { plugged = true }
        house.pass(10.minutes)
        assertEquals(10 * 230, house.car)
        house.sun = 6_680
        house.pass(20.minutes)
        assertEquals(16 * 230, house.car, "its maximum")
        assertEquals(3_000, house.heat)
    }

    @Test fun `when clouds come, the heat pump gives way and not the car`() = runTest {
        val house = SimulatedHouse(sun = 6_680, charge = 100).apply { plugged = true }
        house.pass(20.minutes)
        assertEquals(3_000, house.heat)
        house.sun = 3_700
        repeat(120) {
            house.pass(5.seconds)
            assertEquals(16 * 230, house.car)
        }
        assertEquals(0, house.heat)
    }

    @Test fun `the car goes before the battery, and no heat is stored while the battery fills`() = runTest {
        val house = SimulatedHouse(sun = 5_000, charge = 50, base = 500).apply { plugged = true }
        house.pass(1.hours)
        assertEquals(16 * 230, house.car)
        assertEquals(4_500 - 16 * 230, house.battery)
        assertEquals(0, house.heat)
        assertTrue(house.grid in -50..50, "grid ${house.grid} W")
    }

    @Test fun `without enough sun the battery covers the house, and the car waits`() = runTest {
        val house = SimulatedHouse(sun = 200, charge = 50, base = 900).apply { plugged = true }
        house.pass(1.hours)
        assertEquals(listOf(0, -700, 0), listOf(house.car, house.battery, house.heat))
    }

    // --- devices that take less than they are offered ---

    @Test fun `a nearly full battery keeps what it still takes, and heat gets the rest`() = runTest {
        val house = SimulatedHouse(sun = 4_000, charge = 95).apply { batteryTakes = 1_000 }
        house.pass(10.minutes)
        assertEquals(listOf(1_000, 3_000), listOf(house.battery, house.heat))
        house.sun = 3_200
        house.pass(1.minutes)
        assertEquals(listOf(1_000, 2_200), listOf(house.battery, house.heat), "less sun is taken from the heat")
        house.batteryTakes = 200
        house.pass(2.minutes)
        assertEquals(listOf(200, 3_000), listOf(house.battery, house.heat), "what the battery no longer takes")
    }

    @Test fun `no heat is stored when the battery takes nearly all there is`() = runTest {
        val house = SimulatedHouse(sun = 4_000, charge = 92) // takes 2500, which leaves 1500
        house.pass(1.hours)
        assertEquals(listOf(2_500, 0), listOf(house.battery, house.heat))
    }

    @Test fun `what a car leaves of its share goes to the battery and then to heat`() = runTest {
        val house = SimulatedHouse(sun = 6_000, charge = 95).apply { plugged = true; carTakes = 1_500; batteryTakes = 1_000 }
        house.pass(20.minutes)
        assertEquals(listOf(1_500, 1_000, 3_500), listOf(house.car, house.battery, house.heat))
    }

    @Test fun `a heat pump that uses less than it may does not keep the rest from the car`() = runTest {
        val house = SimulatedHouse(sun = 5_000, charge = 100).apply { heatTakes = 1_200 }
        house.pass(10.minutes)
        house.plugged = true
        house.pass(2.minutes)
        assertEquals(16 * 230, house.car)
    }

    // --- the highest quarter-hour of the month ---

    @Test fun `no peak while the battery covers the use, a warning for what it can't`() = runTest {
        val house = SimulatedHouse(sun = 0, charge = 50, base = 2_000).apply { plugged = true }
        house.pass(5.minutes)
        assertEquals(GridPeak(Watt(3_000), null), house.peak)
        house.ems.setCharging(ChargerControl(ChargerMode.FIXED, Ampere(16), charging = true))
        house.pass(5.minutes)
        assertNull(house.peak?.expectedW, "2000 + 3680 - 2500 is 3180, but the first minutes were lower")
        house.pass(10.minutes)
        assertEquals(3_180, house.peak?.expectedW?.value)
    }

    @Test fun `the warning is there in manual mode too`() = runTest {
        val house = SimulatedHouse(sun = 0, charge = 50, base = 6_000)
        house.ems.setMode(ManagerMode.MANUAL)
        house.pass(5.minutes)
        assertEquals(6_000, house.peak?.expectedW?.value)
    }

    // --- what is to spare for a washing machine ---

    @Test fun `what goes into the battery is to spare`() = runTest {
        val house = SimulatedHouse(sun = 4_000, charge = 50, base = 500)
        house.pass(10.minutes)
        assertEquals(Spare.Known(Watt(3_500), SpareLevel.EXCESS), house.spare)
    }

    @Test fun `so is what a car on solar takes`() = runTest {
        val house = SimulatedHouse(sun = 5_000, charge = 50, base = 500).apply { plugged = true }
        house.pass(10.minutes)
        assertEquals(16 * 230, house.car)
        assertEquals(Spare.Known(Watt(4_500), SpareLevel.EXCESS), house.spare)
    }

    @Test fun `what a car on a fixed current takes is not`() = runTest {
        val house = SimulatedHouse(sun = 5_000, charge = 50, base = 500).apply { plugged = true }
        house.ems.setCharging(ChargerControl(ChargerMode.FIXED, Ampere(16), charging = true))
        house.pass(10.minutes)
        assertEquals(Spare.Known(Watt(4_500 - 16 * 230), SpareLevel.BALANCED), house.spare)
    }

    @Test fun `nor when manual mode makes solar charging fixed`() = runTest {
        val house = SimulatedHouse(sun = 5_000, charge = 50, base = 500).apply { plugged = true }
        house.ems.setMode(ManagerMode.MANUAL)
        house.pass(10.minutes)
        assertEquals(16 * 230, house.car)
        assertEquals(Spare.Known(Watt(4_500 - 16 * 230), SpareLevel.BALANCED), house.spare)
    }

    @Test fun `stored heat is to spare`() = runTest {
        val house = SimulatedHouse(sun = 4_000, charge = 100)
        house.pass(20.minutes)
        assertEquals(4_000, house.heat)
        assertEquals(Spare.Known(Watt(4_000), SpareLevel.EXCESS), house.spare)
    }

    @Test fun `what comes out of the battery is not`() = runTest {
        val house = SimulatedHouse(sun = 200, charge = 50, base = 900)
        house.pass(10.minutes)
        assertEquals(Spare.Known(Watt(-700), SpareLevel.BALANCED), house.spare)
    }

    @Test fun `a car on a fixed current at night makes it short`() = runTest {
        val house = SimulatedHouse(sun = 0, charge = 50, base = 300).apply { plugged = true }
        house.ems.setCharging(ChargerControl(ChargerMode.FIXED, Ampere(16), charging = true))
        house.pass(10.minutes)
        assertEquals(Spare.Known(Watt(-300 - 16 * 230), SpareLevel.SHORT), house.spare)
    }

    @Test fun `it is known without the charger and the heat pump, but not without the sun`() = runTest {
        val house = SimulatedHouse(sun = 4_000, charge = 50, base = 500).apply { chargerSilent = true; heatPumpSilent = true }
        house.pass(10.minutes)
        assertEquals(Spare.Known(Watt(3_500), SpareLevel.EXCESS), house.spare)
        house.solarSilent = true
        house.pass(1.minutes)
        assertEquals(Spare.Unknown, house.spare)
    }

    @Test fun `a house without solar panels has nothing to say about it`() = runTest {
        val house = SimulatedHouse(sun = 0, charge = 50, base = 500, solarPanels = false)
        house.pass(10.minutes)
        assertNull(house.spare)
    }
}
