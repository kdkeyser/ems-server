package io.konektis.ems.ui.components

import io.konektis.ems.data.model.DeviceCategory
import kotlin.math.abs

/** Formats watts: null → "—", < 1000 → "600 W", ≥ 1000 → "3.2 kW". Uses magnitude. */
fun formatWatts(w: Int?): String {
    if (w == null) return "—"
    val a = abs(w)
    return if (a >= 1000) "${"%.1f".format(a / 1000f)} kW" else "$a W"
}

/** Formats an amount of energy: "640 Wh", or "6.4 kWh" from 1000 up. */
fun formatEnergy(wh: Int): String = if (wh >= 1000) "${"%.1f".format(wh / 1000f)} kWh" else "$wh Wh"

/** What a device does with power, and so its color: green, red or grey. */
enum class PowerSign { PRODUCING, CONSUMING, IDLE }

/** Solar is positive while it produces; everything else is positive while it uses power. */
fun powerSign(category: DeviceCategory, watts: Int?): PowerSign = when {
    watts == null || watts == 0 -> PowerSign.IDLE
    (watts > 0) == (category == DeviceCategory.SOLAR) -> PowerSign.PRODUCING
    else -> PowerSign.CONSUMING
}

/** Direction power flows along a from→to segment. */
enum class FlowDirection { FORWARD, REVERSE, NONE }
