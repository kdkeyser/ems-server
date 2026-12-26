package io.konektis.devices.charger

import io.konektis.FakeModbusDevice
import io.konektis.devices.Ampere
import io.konektis.devices.Watt
import kotlinx.coroutines.runBlocking
import kotlin.test.Test
import kotlin.test.assertEquals

class WebastoTest {
    private fun withCharger(test: suspend (Webasto, FakeModbusDevice) -> Unit) = runBlocking {
        FakeModbusDevice(value = 4200).use { device ->
            val charger = Webasto("127.0.0.1", device.port)
            try { test(charger, device) } finally { charger.close() }
        }
    }

    /** Without the keepalive, which is written on its own. */
    private fun FakeModbusDevice.currentWrites() = events.filter { it.startsWith("write 5004=") }

    @Test fun `stop sets the maximum current to 0 A, charge to the amps asked`() = withCharger { charger, device ->
        charger.apply(ChargerCommand.Charge(Ampere(10)))
        charger.apply(ChargerCommand.Stop)
        assertEquals(listOf("write 5004=10", "write 5004=0"), device.currentWrites())
    }

    @Test fun `reads the power it uses`() = withCharger { charger, _ ->
        charger.update()
        assertEquals(ChargerState(Watt(4200)), charger.getState()?.update)
    }
}
