package io.konektis.devices.battery

import io.konektis.devices.DeviceUpdate
import io.konektis.devices.Watt

data class BatteryState(
    val charge: UShort,
    val power: Watt
)

interface Battery {
    suspend fun update()
    suspend fun getState(): DeviceUpdate<BatteryState>?
    suspend fun setChargingPower(power: Watt)
    suspend fun releaseToInverter()

    /** Ends the connection for good; called when the configuration replaces this driver. */
    fun close() {}
}
