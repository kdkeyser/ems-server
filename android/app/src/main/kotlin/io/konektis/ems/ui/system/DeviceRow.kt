package io.konektis.ems.ui.system

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import io.konektis.ems.R
import io.konektis.ems.data.model.ChargerChange
import io.konektis.ems.data.model.DeviceCategory
import io.konektis.ems.data.model.DeviceHealth
import io.konektis.ems.data.model.DeviceStatus
import io.konektis.ems.data.model.GridPeak
import io.konektis.ems.data.model.StatusState
import io.konektis.ems.ui.components.CarIcon
import io.konektis.ems.ui.components.ItemIcon
import io.konektis.ems.ui.components.PowerSign
import io.konektis.ems.ui.components.carIcon
import io.konektis.ems.ui.components.formatWatts
import io.konektis.ems.ui.components.itemOf
import io.konektis.ems.ui.components.powerSign
import io.konektis.ems.ui.homeTimeFormat
import io.konektis.ems.ui.theme.LocalEmsColors
import java.time.Instant

/** One device with what it does now, or why nothing is known of it. */
@Composable
fun DeviceRow(device: DeviceStatus, state: StatusState) {
    val ems = LocalEmsColors.current
    val health = device.health
    val sign = if (health is DeviceHealth.Online) powerSign(device.category, health.powerW) else PowerSign.IDLE
    Row(
        Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 12.dp),
        horizontalArrangement = Arrangement.spacedBy(14.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        ItemIcon(itemOf(device.category), size = 40.dp, sign = sign)
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
            Text(nameOf(device, state), style = MaterialTheme.typography.titleSmall)
            when (health) {
                is DeviceHealth.Online -> Text(doing(device, health, state), style = MaterialTheme.typography.bodySmall, color = ems.quiet)
                is DeviceHealth.Offline -> Text(offline(health), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.error)
            }
        }
        if (health is DeviceHealth.Online) Text(formatWatts(health.powerW), style = MaterialTheme.typography.titleSmall, color = ems.of(sign))
    }
}

/** Inverters have names from the configuration. The names of the others are the server's own, unless there are more of a kind. */
@Composable
private fun nameOf(device: DeviceStatus, state: StatusState): String {
    if (state.devices.count { it.category == device.category } > 1) return device.name
    return when (device.category) {
        DeviceCategory.GRID -> stringResource(R.string.system_grid_meter)
        DeviceCategory.BATTERY -> stringResource(R.string.flow_battery)
        DeviceCategory.CHARGER -> stringResource(R.string.system_charger)
        DeviceCategory.HEAT_PUMP -> stringResource(R.string.flow_heatpump)
        DeviceCategory.SOLAR, DeviceCategory.UNKNOWN -> device.name
    }
}

@Composable
private fun doing(device: DeviceStatus, health: DeviceHealth.Online, state: StatusState): String = when (device.category) {
    DeviceCategory.SOLAR -> stringResource(R.string.system_inverter)
    DeviceCategory.GRID -> state.peak?.let { monthPeak(it) } ?: stringResource(R.string.status_online)
    DeviceCategory.BATTERY -> health.batterySoc?.let { stringResource(R.string.system_battery_full, it) } ?: stringResource(R.string.status_online)
    DeviceCategory.CHARGER -> stringResource(when (state.chargerChange) {
        ChargerChange.STARTING -> R.string.charger_session_starts
        ChargerChange.STOPPING -> R.string.charger_session_stops
        null -> when (carIcon(state.chargerConnection, health.powerW)) {
            CarIcon.NO_CAR -> R.string.charger_no_car
            CarIcon.CONNECTED -> R.string.charger_not_charging
            CarIcon.CHARGING -> R.string.charger_charging
        }
    })
    DeviceCategory.HEAT_PUMP -> stringResource(
        if (state.storingHeat) R.string.system_storing_heat else if (health.powerW > 0) R.string.system_running else R.string.system_off,
    )
    DeviceCategory.UNKNOWN -> listOfNotNull(stringResource(R.string.status_online), health.extraInfo).joinToString(", ")
}

@Composable
private fun offline(health: DeviceHealth.Offline): String = listOfNotNull(
    stringResource(R.string.status_offline),
    // The server's word for it; anything else is shown as it comes.
    health.lastError?.let { if (it == "no answer") stringResource(R.string.status_no_answer) else it },
).joinToString(", ")

@Composable
private fun monthPeak(peak: GridPeak): String {
    val power = formatWatts(peak.monthW)
    return peak.monthAt?.let { stringResource(R.string.peak_month_at, power, dayAndTime(it)) } ?: stringResource(R.string.peak_month, power)
}

/** "8 December at 20:15" by the clock at home, in the way of the phone's language. */
@Composable
private fun dayAndTime(at: Long): String = homeTimeFormat("dMMMMHHmm").format(Instant.ofEpochMilli(at))
