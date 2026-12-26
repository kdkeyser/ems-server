package io.konektis.devices.battery

import io.konektis.devices.Device
import io.konektis.devices.Watt

data class BatteryState(
    val charge: UShort,
    val power: Watt
)

interface Battery : Device<BatteryState> {
    suspend fun setChargingPower(power: Watt)
    /** Lets the inverter steer the battery again. False when it is known to do so already, so nothing was needed. */
    suspend fun releaseToInverter(): Boolean
}
