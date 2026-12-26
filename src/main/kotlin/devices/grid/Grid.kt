package io.konektis.devices.grid

import io.konektis.devices.Device
import io.konektis.devices.Volt
import io.konektis.devices.Watt

data class GridState(
    val power: Watt,
    /** Of the first phase. Null when the meter doesn't measure it. */
    val voltage: Volt?,
)

interface Grid : Device<GridState>
