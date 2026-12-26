package io.konektis.ems.ui.components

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
