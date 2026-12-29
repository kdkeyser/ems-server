package io.konektis.ems.ui.charger

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import io.konektis.ems.R
import io.konektis.ems.data.model.Car
import io.konektis.ems.data.model.ChargerControl
import io.konektis.ems.data.model.ChargerMode
import io.konektis.ems.ui.components.EmsIcons
import io.konektis.ems.ui.components.formatEnergy
import io.konektis.ems.ui.components.formatWatts
import io.konektis.ems.ui.theme.LocalEmsColors

/** Start/Stop button appearance, derived from the session intent and any in-flight press. */
enum class ChargerButtonLabel { START, STOP, STARTING, STOPPING }
data class ChargerButtonState(val label: ChargerButtonLabel, val enabled: Boolean, val stopStyle: Boolean)

/**
 * What to send when the user changes the mode or fixed-amps while the charger screen is open.
 * The EMS applies [ChargerControl] live every tick, so an edit during an active session must be
 * pushed (keeping it on) to retarget the running session; when no session is active the edit only
 * stages locally and is sent on Start. Returns the control to send, or null to stage only.
 */
fun liveChargingUpdate(sessionActive: Boolean, mode: ChargerMode, fixedAmps: Int): ChargerControl? =
    if (sessionActive) ChargerControl(mode = mode, fixedAmps = fixedAmps, charging = true) else null

/** A start or stop on its way; [charging] is what the session becomes. */
enum class PendingChange(val charging: Boolean) { STARTING(true), STOPPING(false) }

fun chargerButtonState(sessionActive: Boolean, pending: PendingChange?): ChargerButtonState = when (pending) {
    PendingChange.STARTING -> ChargerButtonState(ChargerButtonLabel.STARTING, enabled = false, stopStyle = false)
    PendingChange.STOPPING -> ChargerButtonState(ChargerButtonLabel.STOPPING, enabled = false, stopStyle = true)
    null -> if (sessionActive) ChargerButtonState(ChargerButtonLabel.STOP, enabled = true, stopStyle = true)
            else ChargerButtonState(ChargerButtonLabel.START, enabled = true, stopStyle = false)
}

private val RING = 184.dp
private val RING_WIDTH = 12.dp

/**
 * The car's name, how full it is, if it tells, and what it does now. [session]: what the server was asked to do, null when
 * unknown. [chargedWh]: what went into the car today.
 */
@Composable
fun ChargerHero(uiState: ChargerUiState, chargerW: Int?, session: ChargerControl?, car: Car, chargedWh: Int?) {
    val waiting = session?.takeIf { it.charging && uiState == ChargerUiState.CONNECTED_IDLE }
    val title = when (uiState) {
        ChargerUiState.NO_CAR -> stringResource(R.string.charger_no_car)
        ChargerUiState.CONNECTED_IDLE -> stringResource(if (waiting != null) R.string.charger_ready else R.string.charger_not_charging)
        ChargerUiState.STARTING -> stringResource(R.string.charger_session_starts)
        ChargerUiState.STOPPING -> stringResource(R.string.charger_session_stops)
        ChargerUiState.CHARGING -> chargerW?.let { stringResource(R.string.charger_charging_with, formatWatts(it)) } ?: stringResource(R.string.charger_charging)
        ChargerUiState.ONLINE -> if (chargerW != null && chargerW > 0) stringResource(R.string.charger_charging_with, formatWatts(chargerW)) else stringResource(R.string.charger_status_online)
        ChargerUiState.UNAVAILABLE -> stringResource(R.string.charger_status_unavailable)
    }
    Surface(shape = MaterialTheme.shapes.extraLarge, color = MaterialTheme.colorScheme.surfaceContainer) {
        Column(
            Modifier.fillMaxWidth().padding(24.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(4.dp),
        ) {
            car.name?.let { Text(it, style = MaterialTheme.typography.titleMedium, textAlign = TextAlign.Center, modifier = Modifier.padding(bottom = 12.dp)) }
            Ring(uiState, car)
            if (car.linkLost) Row(Modifier.padding(top = 8.dp), Arrangement.spacedBy(6.dp), Alignment.CenterVertically) {
                Icon(EmsIcons.NoLink, contentDescription = null, tint = LocalEmsColors.current.quiet, modifier = Modifier.size(18.dp))
                Explains(stringResource(R.string.charger_link_lost))
            }
            Text(title, style = MaterialTheme.typography.headlineSmall, textAlign = TextAlign.Center, modifier = Modifier.padding(top = 12.dp))
            if (uiState == ChargerUiState.STARTING || uiState == ChargerUiState.STOPPING) Explains(stringResource(R.string.charger_takes_a_minute))
            waiting?.let {
                Explains(stringResource(when (it.mode) {
                    ChargerMode.SOLAR -> R.string.charger_waits_for_sun
                    ChargerMode.FIXED -> R.string.charger_takes_nothing
                }))
            }
            if (chargedWh != null && chargedWh > 0) Explains(stringResource(R.string.charger_today, formatEnergy(chargedWh)))
        }
    }
}

@Composable
private fun Explains(text: String) = Text(text, style = MaterialTheme.typography.bodyMedium, color = LocalEmsColors.current.quiet, textAlign = TextAlign.Center)

@Composable
private fun Ring(uiState: ChargerUiState, car: Car) {
    val battery = car.battery
    val empty = MaterialTheme.colorScheme.surfaceVariant
    // Grey: the level is the last one known, and no new one comes.
    val full = if (car.linkLost) LocalEmsColors.current.quiet else MaterialTheme.colorScheme.primary
    val density = LocalDensity.current
    Box(Modifier.size(RING), Alignment.Center) {
        Canvas(Modifier.matchParentSize()) {
            val width = RING_WIDTH.toPx()
            val corner = Offset(width / 2, width / 2)
            val inside = Size(size.width - width, size.height - width)
            drawArc(empty, 0f, 360f, useCenter = false, corner, inside, style = Stroke(width))
            if (battery != null && battery.soc > 0) drawArc(full, -90f, 3.6f * battery.soc, useCenter = false, corner, inside, style = Stroke(width, cap = StrokeCap.Round))
        }
        // Text can't grow further than the ring.
        CompositionLocalProvider(LocalDensity provides Density(density.density, density.fontScale.coerceAtMost(1.2f))) {
            Column(horizontalAlignment = Alignment.CenterHorizontally) {
                if (battery != null) {
                    Icon(EmsIcons.Car, contentDescription = stringResource(R.string.charger_car_battery), modifier = Modifier.size(34.dp))
                    Text("${battery.soc}%", style = MaterialTheme.typography.displayLarge)
                    carBatteryAgeText(battery)?.let { Text(it, style = MaterialTheme.typography.bodySmall, color = LocalEmsColors.current.quiet, textAlign = TextAlign.Center, modifier = Modifier.widthIn(max = RING * 0.68f)) }
                } else {
                    Icon(when (uiState) {
                        ChargerUiState.CONNECTED_IDLE, ChargerUiState.STARTING, ChargerUiState.CHARGING, ChargerUiState.STOPPING -> EmsIcons.Car
                        ChargerUiState.NO_CAR, ChargerUiState.ONLINE, ChargerUiState.UNAVAILABLE -> EmsIcons.Charger
                    }, contentDescription = null, modifier = Modifier.size(72.dp))
                }
            }
        }
    }
}
