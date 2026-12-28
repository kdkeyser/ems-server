package io.konektis.devices.grid

import io.konektis.devices.Device
import io.konektis.devices.Volt
import io.konektis.devices.Watt
import java.time.Instant

data class GridState(
    val power: Watt,
    /** Of the first phase. Null when the meter doesn't measure it. */
    val voltage: Volt?,
    /** All that was ever imported, in watt-hours. */
    val importedWh: Double? = null,
    /** Null when the meter doesn't keep it. */
    val monthPeak: MonthPeak? = null,
)

/** The quarter-hour of this month with the most import; [power] is its average. */
data class MonthPeak(val power: Watt, val at: Instant?)

interface Grid : Device<GridState>
