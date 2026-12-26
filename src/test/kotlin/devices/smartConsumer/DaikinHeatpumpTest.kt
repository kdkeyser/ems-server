package io.konektis.devices.Heatpump

import com.digitalpetri.modbus.pdu.ReadInputRegistersResponse
import io.konektis.devices.Watt
import io.konektis.devices.smartConsumers.ConsumeMode
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFails
import kotlin.time.Duration.Companion.minutes
import kotlin.time.TestTimeSource

private class FakeHeatpumpModbus : HeatpumpModbus {
    val writes = mutableListOf<Pair<Int, Int>>()
    var power = 0
    var failing = false
    override suspend fun readInput(register: Int, count: Int) =
        ReadInputRegistersResponse(byteArrayOf((power shr 8).toByte(), power.toByte()))
    override suspend fun writeHolding(register: Int, value: Int) {
        if (failing) throw java.io.IOException("reset")
        writes.add(register to value)
    }
}

/**
 * The values are Daikin's: installer reference guide of the HomeHub (4P744838-1E), 9.2.1 and 9.3. Register 56
 * there is address 55 here. Mode 0 = free running, 1 = FORCED OFF, 2 = recommended on. Power in units of 10 W.
 */
class DaikinHeatpumpTest {
    private val hub = FakeHeatpumpModbus()
    private val time = TestTimeSource()
    private val heatPump = DaikinHeatpump(hub, time)

    @Test fun `storing heat is 'recommended on', with the limit in place before it starts`() = runTest {
        heatPump.setConsumeMode(ConsumeMode.StoreHeat(Watt(2_500)))
        assertEquals(listOf(56 to 250, 55 to 2), hub.writes)
    }

    @Test fun `normal is 'free running'`() = runTest {
        heatPump.setConsumeMode(ConsumeMode.Normal)
        assertEquals(listOf(55 to 0), hub.writes)
    }

    @Test fun `an unchanged request is only repeated now and then`() = runTest {
        repeat(3) { heatPump.setConsumeMode(ConsumeMode.Normal) }
        assertEquals(1, hub.writes.size)
        time += 5.minutes
        repeat(3) { heatPump.setConsumeMode(ConsumeMode.Normal) }
        assertEquals(2, hub.writes.size)
    }

    @Test fun `a failed request is tried again`() = runTest {
        heatPump.setConsumeMode(ConsumeMode.Normal)
        hub.failing = true
        assertFails { heatPump.setConsumeMode(ConsumeMode.StoreHeat(Watt(2_000))) }
        hub.failing = false
        heatPump.setConsumeMode(ConsumeMode.Normal)
        assertEquals(listOf(55 to 0, 55 to 0), hub.writes)
    }

    @Test fun `reads the power, but not Daikin's codes for 'no value'`() = runTest {
        hub.power = 123
        heatPump.update()
        assertEquals(Watt(1_230), heatPump.getState()?.update?.power)
        for (code in 32765..32767) {
            hub.power = code
            assertFails { heatPump.update() }
        }
    }
}
