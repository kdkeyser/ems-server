package io.konektis.ems.ui.components

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.graphics.vector.addPathNodes
import androidx.compose.ui.unit.dp
import io.konektis.ems.data.model.DayItem
import io.konektis.ems.data.model.DeviceCategory

/** The middle of the fan in the heat pump's icon, as a part of its size. */
const val FAN_X = 10f / 24
const val FAN_Y = 11.7f / 24
private const val HEAT_PUMP_BOX = "M5 4.5h14a2 2 0 0 1 2 2V17a2 2 0 0 1-2 2H5a2 2 0 0 1-2-2V6.5a2 2 0 0 1 2-2zM5.8 11.7a4.2 4.2 0 1 0 8.4 0a4.2 4.2 0 1 0-8.4 0M17.7 9v5.5M6 19v2M18 19v2"
private const val HEAT_PUMP_FAN = "M10 11.7V7.5M10 11.7l3.6 2.1M10 11.7l-3.6 2.1"

/** The app's own set: lines of one width with round ends, on 24 by 24. */
object EmsIcons {
    val Solar = lines("Solar", "M8.5 9.5a3.5 3.5 0 0 1 7 0M12 2.5V4M6.2 4.7l1 1M17.8 4.7l-1 1M5 13h14l2 7.5H3zM12 13v7.5M4 16.7h16")
    val Grid = lines("Grid", "M8.5 21.5L11 3h2l2.5 18.5M5 8h14M6.5 12.5h11M5 8v2.2M19 8v2.2M9.2 16.5l6.3 5M14.8 16.5l-6.3 5")
    val House = lines("House", "M4 11l8-7 8 7v8.5a1.5 1.5 0 0 1-1.5 1.5h-13A1.5 1.5 0 0 1 4 19.5zM9.8 21v-6h4.4v6")
    val Battery = battery(3)
    /** With [lines] of the 4 that make it full. */
    fun battery(lines: Int) = lines("Battery$lines", "M8.5 5h7A2.5 2.5 0 0 1 18 7.5V19a2.5 2.5 0 0 1-2.5 2.5h-7A2.5 2.5 0 0 1 6 19V7.5A2.5 2.5 0 0 1 8.5 5zM10 2.5h4" + (0 until lines).joinToString("") { "M9.3 ${18.3 - 3.2 * it}h5.4" })
    val Car = lines("Car", "M5 12l1.6-4.6A2 2 0 0 1 8.5 6h7a2 2 0 0 1 1.9 1.4L19 12M4 12h16a1 1 0 0 1 1 1v4.5H3V13a1 1 0 0 1 1-1zM5.5 17.5v2M18.5 17.5v2M6.5 14.8H8M16 14.8h1.5")
    val HeatPump = lines("HeatPump", "$HEAT_PUMP_BOX$HEAT_PUMP_FAN")
    /** Apart, so that the fan can turn around ([FAN_X], [FAN_Y]). */
    val HeatPumpBox = lines("HeatPumpBox", HEAT_PUMP_BOX)
    val HeatPumpFan = lines("HeatPumpFan", HEAT_PUMP_FAN)
    /** A box on the wall with its cable. */
    val Charger = lines("Charger", "M6 3h7a2 2 0 0 1 2 2v13a2 2 0 0 1-2 2H6a2 2 0 0 1-2-2V5a2 2 0 0 1 2-2zM10 7l-2 4.5h3L9 16M15 15h2.5a1.5 1.5 0 0 0 1.5-1.5V8M17 5v3h4V5")
    val Charging = lines("Charging", "M13 3L6 13.5h5L10 21l8-11h-5.5z")
    val Devices = lines("Devices", "M5.5 4h3A1.5 1.5 0 0 1 10 5.5v3A1.5 1.5 0 0 1 8.5 10h-3A1.5 1.5 0 0 1 4 8.5v-3A1.5 1.5 0 0 1 5.5 4zM15.5 4h3A1.5 1.5 0 0 1 20 5.5v3A1.5 1.5 0 0 1 18.5 10h-3A1.5 1.5 0 0 1 14 8.5v-3A1.5 1.5 0 0 1 15.5 4zM5.5 14h3a1.5 1.5 0 0 1 1.5 1.5v3A1.5 1.5 0 0 1 8.5 20h-3A1.5 1.5 0 0 1 4 18.5v-3A1.5 1.5 0 0 1 5.5 14zM15.5 14h3a1.5 1.5 0 0 1 1.5 1.5v3a1.5 1.5 0 0 1-1.5 1.5h-3a1.5 1.5 0 0 1-1.5-1.5v-3a1.5 1.5 0 0 1 1.5-1.5z")
    val Settings = lines("Settings", "M4 7h9.5M18.5 7H20M4 17h1.5M10.5 17H20M13.5 7a2.5 2.5 0 1 0 5 0a2.5 2.5 0 1 0-5 0M5.5 17a2.5 2.5 0 1 0 5 0a2.5 2.5 0 1 0-5 0")
    val UnknownDevice = lines("UnknownDevice", "M3 12a9 9 0 1 0 18 0a9 9 0 1 0-18 0M9.5 9.5a2.5 2.5 0 1 1 3.7 2.2c-.8.5-1.2 1-1.2 1.8M12 16.6v.1")
    val Warning = lines("Warning", "M12 4l9 16H3zM12 10v4.5M12 17.3v.1")
    /** Filled: these are small, next to an icon. */
    val Bolt = lines("Bolt", "M13.5 2.5L5 13.8h5.8L9.5 21.5l9-12.2h-6z", filled = true)
    val ToRight = lines("ToRight", "M3 12h17M14 6l6 6-6 6", width = 3f)
    val ToLeft = lines("ToLeft", "M21 12H4M10 6l-6 6 6 6", width = 3f)
    val Back = lines("Back", "M15 5l-7 7 7 7")
    val Forward = lines("Forward", "M9 5l7 7-7 7")

    private fun lines(name: String, path: String, width: Float = 1.75f, filled: Boolean = false): ImageVector =
        ImageVector.Builder(name, defaultWidth = 24.dp, defaultHeight = 24.dp, viewportWidth = 24f, viewportHeight = 24f)
            .addPath(addPathNodes(path), fill = if (filled) SolidColor(Color.Black) else null, stroke = SolidColor(Color.Black), strokeLineWidth = width, strokeLineCap = StrokeCap.Round, strokeLineJoin = StrokeJoin.Round)
            .build()
}

fun iconOf(item: DayItem): ImageVector = when (item) {
    DayItem.SOLAR -> EmsIcons.Solar
    DayItem.GRID -> EmsIcons.Grid
    DayItem.BATTERY -> EmsIcons.Battery
    DayItem.HOUSE -> EmsIcons.House
    DayItem.CHARGER -> EmsIcons.Car
    DayItem.HEAT_PUMP -> EmsIcons.HeatPump
}

/** The item of the drawing that these devices are together. Null for a kind this app doesn't know. */
fun itemOf(category: DeviceCategory): DayItem? = when (category) {
    DeviceCategory.SOLAR -> DayItem.SOLAR
    DeviceCategory.GRID -> DayItem.GRID
    DeviceCategory.BATTERY -> DayItem.BATTERY
    DeviceCategory.CHARGER -> DayItem.CHARGER
    DeviceCategory.HEAT_PUMP -> DayItem.HEAT_PUMP
    DeviceCategory.UNKNOWN -> null
}
