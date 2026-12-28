package io.konektis.ems.ui.components

import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.size
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.TransformOrigin
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import io.konektis.ems.data.model.ChargerConnection
import io.konektis.ems.data.model.DayItem
import io.konektis.ems.data.model.DeviceCategory
import io.konektis.ems.data.model.StatusState
import io.konektis.ems.ui.theme.LocalEmsColors

/** How many of the 4 lines of the battery's icon there are. The exact charge is below it. */
fun batteryLines(charge: Int?): Int = (((charge ?: 0) + 12) / 25).coerceIn(0, 4)

enum class CarIcon { NO_CAR, CONNECTED, CHARGING }

fun carIcon(connection: ChargerConnection?, chargerW: Int?): CarIcon = when (connection) {
    ChargerConnection.NotConnected -> CarIcon.NO_CAR
    ChargerConnection.Connected, ChargerConnection.Charging -> if ((chargerW ?: 0) > 0) CarIcon.CHARGING else CarIcon.CONNECTED
    ChargerConnection.Unknown, null -> if ((chargerW ?: 0) > 0) CarIcon.CHARGING else CarIcon.NO_CAR
}

/**
 * The icon of [item] as it is now, with a small sign below it while something happens: the charge of the battery,
 * an arrow along with the power of the grid, a bolt for a car that charges and for a heat pump that stores heat.
 * It only moves while the readings are [live].
 */
@Composable
fun NodeIcon(item: DayItem, state: StatusState, size: Dp, live: Boolean) {
    val icon = size * 0.44f
    Column(horizontalAlignment = Alignment.CenterHorizontally) {
        when (item) {
            DayItem.SOLAR, DayItem.HOUSE -> Drawn(iconOf(item), icon)
            DayItem.GRID -> {
                Drawn(EmsIcons.Grid, icon)
                // The house is to the right of it.
                when (flowDirection(state.gridW, positiveIsForward = true)) {
                    FlowDirection.FORWARD -> Sign(EmsIcons.ToRight, PowerSign.CONSUMING)
                    FlowDirection.REVERSE -> Sign(EmsIcons.ToLeft, PowerSign.PRODUCING)
                    FlowDirection.NONE -> {}
                }
            }
            DayItem.BATTERY -> {
                Drawn(remember(state.batteryCharge) { EmsIcons.battery(batteryLines(state.batteryCharge)) }, icon)
                // As large as the circle allows, whatever the size of other text.
                val textSize = with(LocalDensity.current) { (size * 0.19f).toSp() }
                state.batteryCharge?.let { Text("$it%", style = MaterialTheme.typography.labelMedium, fontSize = textSize, lineHeight = textSize * 1.3f, maxLines = 1) }
            }
            DayItem.CHARGER -> when (carIcon(state.chargerConnection, state.chargerW)) {
                CarIcon.NO_CAR -> Drawn(EmsIcons.Charger, icon)
                CarIcon.CONNECTED -> Drawn(EmsIcons.Car, icon)
                CarIcon.CHARGING -> {
                    Drawn(EmsIcons.Car, icon)
                    val strength by if (live) rememberInfiniteTransition(label = "charging")
                        .animateFloat(0.15f, 1f, infiniteRepeatable(tween(900), RepeatMode.Reverse), label = "bolt") else remember { mutableFloatStateOf(1f) }
                    Sign(EmsIcons.Bolt, PowerSign.CONSUMING, Modifier.graphicsLayer { alpha = strength })
                }
            }
            DayItem.HEAT_PUMP -> {
                HeatPump(icon, turning = live && (state.heatpumpW ?: 0) > 0)
                if (state.storingHeat) Sign(EmsIcons.Bolt, powerSign(DeviceCategory.HEAT_PUMP, state.heatpumpW))
            }
        }
    }
}

@Composable
private fun HeatPump(size: Dp, turning: Boolean) = Box {
    Drawn(EmsIcons.HeatPumpBox, size)
    val angle by if (turning) rememberInfiniteTransition(label = "fan")
        .animateFloat(0f, 360f, infiniteRepeatable(tween(1_800, easing = LinearEasing)), label = "angle") else remember { mutableFloatStateOf(0f) }
    Drawn(EmsIcons.HeatPumpFan, size, Modifier.graphicsLayer { rotationZ = angle; transformOrigin = TransformOrigin(FAN_X, FAN_Y) })
}

// What they mean is said by the box they are in.
@Composable
private fun Drawn(icon: ImageVector, size: Dp, modifier: Modifier = Modifier) = Icon(icon, contentDescription = null, modifier = modifier.size(size))

@Composable
private fun Sign(icon: ImageVector, sign: PowerSign, modifier: Modifier = Modifier) =
    Icon(icon, contentDescription = null, tint = LocalEmsColors.current.of(sign), modifier = modifier.size(14.dp))
