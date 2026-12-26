package io.konektis.devices.solar

import io.konektis.FakeModbusDevice
import io.konektis.devices.Solar.SMASolar
import io.konektis.devices.Watt
import kotlinx.coroutines.runBlocking
import kotlin.test.Test
import kotlin.test.assertEquals

class SMASolarTest {
    private fun read(register: Int): Watt? = runBlocking {
        FakeModbusDevice(value = register).use { device ->
            val solar = SMASolar("127.0.0.1", device.port)
            try {
                solar.update()
                solar.getState()?.update?.power
            } finally {
                solar.close()
            }
        }
    }

    @Test fun `production is positive watts`() = assertEquals(Watt(3500), read(3500))

    @Test fun `an inverter that is off for the night has no value, which is 0 W`() = assertEquals(Watt(0), read(Int.MIN_VALUE))
}
