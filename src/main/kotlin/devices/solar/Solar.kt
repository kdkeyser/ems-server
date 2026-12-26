package io.konektis.devices.solar

import io.konektis.devices.Device
import io.konektis.devices.Watt

data class SolarState(
    val power: Watt
)
interface Solar : Device<SolarState>
