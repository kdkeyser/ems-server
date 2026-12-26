package io.konektis.devices.battery

import com.digitalpetri.modbus.pdu.ReadInputRegistersResponse
import io.konektis.devices.Watt
import kotlinx.coroutines.test.runTest
import java.nio.ByteBuffer
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertTrue

private class FakeBatteryModbus : BatteryModbus {
    // record (register, first-4-byte int value) for each write
    val writes = mutableListOf<Pair<Int, Int>>()
    var failNextWrite = false
    /** The write arrives, but the driver doesn't hear so. */
    var loseNextAnswer = false

    /** What each input register holds, as an unsigned 32-bit value. */
    val inputs = mutableMapOf<Int, Long>()

    override suspend fun readInput(register: Int, count: Int): ReadInputRegistersResponse {
        val v = inputs[register] ?: throw UnsupportedOperationException("register $register has no value in this test")
        return ReadInputRegistersResponse(ByteBuffer.allocate(4).putInt(v.toInt()).array())
    }

    override suspend fun writeRegisters(register: Int, count: Int, values: ByteArray) {
        if (failNextWrite) { failNextWrite = false; throw RuntimeException("modbus write failed") }
        val v = ((values[0].toInt() and 0xFF) shl 24) or
                ((values[1].toInt() and 0xFF) shl 16) or
                ((values[2].toInt() and 0xFF) shl 8) or
                (values[3].toInt() and 0xFF)
        writes.add(register to v)
        if (loseNextAnswer) { loseNextAnswer = false; throw RuntimeException("no answer") }
    }
}

class SMABatteryGuardTest {
    private val CONTROL = 40151
    private val POWER = 40149

    @Test fun `first setChargingPower writes 802 then target`() = runTest {
        val m = FakeBatteryModbus()
        val b = SMABattery(m)
        b.setChargingPower(Watt(1000))
        // Power value is negated at the write boundary: +1000 (charge) -> register -1000.
        assertEquals(listOf(CONTROL to 802, POWER to -1000), m.writes)
    }

    @Test fun `within-epsilon repeat writes nothing`() = runTest {
        val m = FakeBatteryModbus()
        val b = SMABattery(m)
        b.setChargingPower(Watt(1000))
        m.writes.clear()
        b.setChargingPower(Watt(1010)) // delta 10 <= 25
        assertEquals(emptyList(), m.writes)
    }

    @Test fun `beyond-epsilon change writes target only`() = runTest {
        val m = FakeBatteryModbus()
        val b = SMABattery(m)
        b.setChargingPower(Watt(1000))
        m.writes.clear()
        b.setChargingPower(Watt(1100)) // delta 100 > 25
        assertEquals(listOf(POWER to -1100), m.writes)
    }

    @Test fun `after a start nobody knows who steers, so the first release writes 803`() = runTest {
        val m = FakeBatteryModbus()
        val b = SMABattery(m) // the server before this one may have crashed while steering
        assertTrue(b.releaseToInverter())
        assertEquals(listOf(CONTROL to 803), m.writes)
        m.writes.clear()
        assertFalse(b.releaseToInverter())
        assertEquals(emptyList(), m.writes)
    }

    @Test fun `a release that fails is written again the next time`() = runTest {
        val m = FakeBatteryModbus()
        val b = SMABattery(m)
        b.setChargingPower(Watt(500))
        m.writes.clear()
        m.failNextWrite = true
        try { b.releaseToInverter() } catch (_: RuntimeException) {}
        assertTrue(b.releaseToInverter())
        assertEquals(listOf(CONTROL to 803), m.writes)
    }

    @Test fun `release writes 803 only while the inverter may not be steering`() = runTest {
        val m = FakeBatteryModbus()
        val b = SMABattery(m)
        b.setChargingPower(Watt(500))
        m.writes.clear()
        assertTrue(b.releaseToInverter())     // engaged → 803
        assertEquals(listOf(CONTROL to 803), m.writes)
        m.writes.clear()
        assertFalse(b.releaseToInverter())    // already released → no-op
        assertEquals(emptyList(), m.writes)
    }

    @Test fun `re-engages with 802 after a release`() = runTest {
        val m = FakeBatteryModbus()
        val b = SMABattery(m)
        b.setChargingPower(Watt(500))
        b.releaseToInverter()
        m.writes.clear()
        b.setChargingPower(Watt(500))         // must re-arm 802 even if target unchanged
        assertEquals(listOf(CONTROL to 802, POWER to -500), m.writes)
    }

    @Test fun `failed target write does not advance guard state`() = runTest {
        val m = FakeBatteryModbus()
        val b = SMABattery(m)
        b.setChargingPower(Watt(500))         // engaged, last=500
        m.writes.clear()
        m.failNextWrite = true
        runCatching { b.setChargingPower(Watt(2000)) } // throws inside
        // next call must retry the target (lastTarget not advanced to 2000)
        b.setChargingPower(Watt(2000))
        assertEquals(listOf(POWER to -2000), m.writes)
    }

    private val SOC = 30845
    private val CHARGING = 31393
    private val DISCHARGING = 31395
    private val NO_VALUE_U32 = 0xFFFFFFFFL
    private val NO_VALUE_S32 = 0x80000000L

    private fun reading(soc: Long, charging: Long, discharging: Long) = FakeBatteryModbus().apply {
        inputs[SOC] = soc; inputs[CHARGING] = charging; inputs[DISCHARGING] = discharging
    }

    @Test fun `power is charging minus discharging, and the charge is the percentage`() = runTest {
        val charging = SMABattery(reading(soc = 57, charging = 1200, discharging = 0))
        charging.update()
        assertEquals(BatteryState(57u, Watt(1200)), charging.getState()?.update)

        val discharging = SMABattery(reading(soc = 100, charging = 0, discharging = 800))
        discharging.update()
        assertEquals(BatteryState(100u, Watt(-800)), discharging.getState()?.update)
    }

    @Test fun `a register without a value fails the read instead of giving a wrong reading`() = runTest {
        for (noValue in listOf(NO_VALUE_U32, NO_VALUE_S32)) {
            for (m in listOf(
                reading(soc = noValue, charging = 0, discharging = 0),
                reading(soc = 50, charging = noValue, discharging = 0),
                reading(soc = 50, charging = 0, discharging = noValue),
            )) {
                val b = SMABattery(m)
                assertFailsWith<IllegalStateException> { b.update() }
                assertEquals(null, b.getState())
            }
        }
    }

    @Test fun `a charge above 100 percent fails the read`() = runTest {
        assertFailsWith<IllegalStateException> { SMABattery(reading(soc = 101, charging = 0, discharging = 0)).update() }
    }

    @Test fun `taking control may have worked although no answer came, so a release writes 803`() = runTest {
        val m = FakeBatteryModbus()
        val b = SMABattery(m)
        b.releaseToInverter()
        m.loseNextAnswer = true
        runCatching { b.setChargingPower(Watt(1000)) }
        m.writes.clear()
        assertTrue(b.releaseToInverter())
        assertEquals(listOf(CONTROL to 803), m.writes)
    }

    @Test fun `a target may have been set although no answer came, so the one before it is written again`() = runTest {
        val m = FakeBatteryModbus()
        val b = SMABattery(m)
        b.setChargingPower(Watt(0))
        m.loseNextAnswer = true
        runCatching { b.setChargingPower(Watt(-3000)) }
        m.writes.clear()
        b.setChargingPower(Watt(0))
        assertEquals(listOf(POWER to 0), m.writes)
    }
}
