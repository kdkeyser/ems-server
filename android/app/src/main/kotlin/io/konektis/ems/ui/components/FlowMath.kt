package io.konektis.ems.ui.components

import io.konektis.ems.data.model.DeviceCategory
import io.konektis.ems.data.model.StatusState

/**
 * Direction of flow along a from→to segment.
 * @param positiveIsForward true when a positive power value means flow runs from→to.
 */
fun flowDirection(powerW: Int?, positiveIsForward: Boolean): FlowDirection {
    if (powerW == null || powerW == 0) return FlowDirection.NONE
    val forward = positiveIsForward == (powerW > 0)
    return if (forward) FlowDirection.FORWARD else FlowDirection.REVERSE
}

/**
 * Total power consumed by the house, derived from the energy balance at the house bus.
 *
 * Convention (as observed in this app's StatusState): solar positive = production,
 * grid positive = import, battery positive = charging. Then:
 *   houseLoad = solarProduction + gridImport + batteryDischarge
 *             = solar + grid - battery
 * Nulls are treated as 0. If the solar sign turns out inverted on real hardware,
 * this is the single place to flip it.
 */
fun houseLoadW(solarW: Int?, gridW: Int?, batteryW: Int?): Int =
    (solarW ?: 0) + (gridW ?: 0) - (batteryW ?: 0)

/** The same for this house, or null while one of the sources it has is unknown: the others alone would give a wrong number. */
fun houseLoadW(state: StatusState): Int? {
    val sources = mapOf(
        DeviceCategory.SOLAR to state.totalSolarW, DeviceCategory.GRID to state.gridW, DeviceCategory.BATTERY to state.batteryW,
    ).filterKeys { category -> state.devices.any { it.category == category } }
    if (sources.isEmpty() || sources.values.any { it == null }) return null
    return houseLoadW(state.totalSolarW, state.gridW, state.batteryW).coerceAtLeast(0)
}

/** Forward when power goes from the house to these devices. Positive is power into the house for solar and the grid, and out of it for the others. */
fun flowFromHouse(category: DeviceCategory, powerW: Int?): FlowDirection = flowDirection(
    powerW,
    positiveIsForward = when (category) {
        DeviceCategory.SOLAR, DeviceCategory.GRID -> false
        DeviceCategory.BATTERY, DeviceCategory.CHARGER, DeviceCategory.HEAT_PUMP, DeviceCategory.UNKNOWN -> true
    },
)
