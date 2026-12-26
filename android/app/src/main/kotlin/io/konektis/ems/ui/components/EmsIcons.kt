package io.konektis.ems.ui.components

import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.BatteryChargingFull
import androidx.compose.material.icons.filled.Bolt
import androidx.compose.material.icons.filled.DeviceUnknown
import androidx.compose.material.icons.filled.DirectionsCar
import androidx.compose.material.icons.filled.EvStation
import androidx.compose.material.icons.filled.Home
import androidx.compose.material.icons.filled.SolarPower
import androidx.compose.material.icons.filled.Thermostat
import androidx.compose.ui.graphics.vector.ImageVector
import io.konektis.ems.data.model.DeviceCategory

/** Central mapping of energy nodes/devices to Material vector icons (no emoji). */
object EmsIcons {
    val Solar: ImageVector = Icons.Filled.SolarPower
    val Grid: ImageVector = Icons.Filled.Bolt
    val House: ImageVector = Icons.Filled.Home
    val Battery: ImageVector = Icons.Filled.BatteryChargingFull
    val Charger: ImageVector = Icons.Filled.EvStation
    val HeatPump: ImageVector = Icons.Filled.Thermostat
    val Car: ImageVector = Icons.Filled.DirectionsCar
    val Charging: ImageVector = Icons.Filled.Bolt
    val UnknownDevice: ImageVector = Icons.Filled.DeviceUnknown
}

fun iconForCategory(category: DeviceCategory): ImageVector = when (category) {
    DeviceCategory.SOLAR -> EmsIcons.Solar
    DeviceCategory.GRID -> EmsIcons.Grid
    DeviceCategory.BATTERY -> EmsIcons.Battery
    DeviceCategory.CHARGER -> EmsIcons.Charger
    DeviceCategory.HEAT_PUMP -> EmsIcons.HeatPump
    DeviceCategory.UNKNOWN -> EmsIcons.UnknownDevice
}
