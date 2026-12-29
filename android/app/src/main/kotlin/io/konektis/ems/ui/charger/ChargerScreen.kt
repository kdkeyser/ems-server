package io.konektis.ems.ui.charger

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.selection.selectable
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.RadioButton
import androidx.compose.material3.SliderDefaults
import androidx.compose.material3.Surface
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.semantics.Role
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Slider
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.MutableState
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.Saver
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import io.konektis.ems.R
import io.konektis.ems.data.ControlState
import io.konektis.ems.data.model.AmpRange
import io.konektis.ems.data.model.Car
import io.konektis.ems.data.model.ChargerControl
import io.konektis.ems.data.model.ChargerMode
import io.konektis.ems.data.model.ManagerMode
import io.konektis.ems.data.model.StatusState
import io.konektis.ems.ui.theme.LocalEmsColors
import kotlinx.coroutines.delay

@Composable
fun ChargerScreen(
    statusState: StatusState?,
    controlState: ControlState,
    chargerControl: ChargerControl?,
    mode: ManagerMode?,
    car: Car = Car(),
    amps: AmpRange = AmpRange(),
    chargedWh: Int? = null,
    onSetCharging: (ChargerControl) -> Unit,
    modifier: Modifier = Modifier,
) {
    val ems = LocalEmsColors.current
    val chargerW = statusState?.chargerW
    val uiState = chargerUiState(statusState?.chargerConnection, chargerW, statusState?.chargerChange)
    val isAuthenticated = controlState is ControlState.Authenticated

    Column(
        modifier = modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(horizontal = 16.dp, vertical = 4.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        ChargerHero(uiState, chargerW, session = chargerControl, car, chargedWh)

        if (uiState != ChargerUiState.NO_CAR) {
            if (isAuthenticated && chargerControl != null) {
                ChargerControls(
                    control = chargerControl,
                    mode = mode,
                    amps = amps,
                    available = uiState != ChargerUiState.UNAVAILABLE,
                    onSetCharging = onSetCharging,
                )
            } else {
                Text(
                    stringResource(R.string.charger_control_unavailable),
                    style = MaterialTheme.typography.bodyMedium,
                    color = ems.quiet,
                )
            }
        }
    }
}

/**
 * Keeps a choice when Android rebuilds the screen, for example when the phone is turned, but only while
 * the server still reports the same [situation]: a newer one goes before an older choice.
 */
private fun <T : Any> savedFor(situation: String) = Saver<MutableState<T>, ArrayList<Any>>(
    save = { arrayListOf(situation, it.value) },
    restore = { (savedSituation, value) ->
        @Suppress("UNCHECKED_CAST")
        if (savedSituation == situation) mutableStateOf(value as T) else null
    },
)

@Composable
private fun ChargerControls(
    control: ChargerControl,
    mode: ManagerMode?,
    amps: AmpRange,
    available: Boolean,
    onSetCharging: (ChargerControl) -> Unit,
) {
    val ems = LocalEmsColors.current
    val sessionActive = control.charging
    // EMS MANUAL makes solar surplus meaningless -> force Fixed.
    val solarAllowed = mode != ManagerMode.MANUAL
    var selectedMode by rememberSaveable(control, mode, saver = savedFor("$control $mode")) {
        mutableStateOf(if (control.mode == ChargerMode.SOLAR && solarAllowed) ChargerMode.SOLAR else ChargerMode.FIXED)
    }
    var fixedAmps by rememberSaveable(control, amps, saver = savedFor("$control $amps")) { mutableStateOf(control.fixedAmps.coerceIn(amps.min, amps.max)) }

    /** The start or stop the server hasn't confirmed yet. */
    var pending by rememberSaveable { mutableStateOf<PendingChange?>(null) }
    // Clear pending once the server-echoed session reaches the pressed target.
    LaunchedEffect(sessionActive, pending) {
        if (pending?.charging == sessionActive) pending = null
    }
    // Safety timeout so the spinner can't hang if the session never flips.
    LaunchedEffect(pending) {
        if (pending != null) { delay(30_000); pending = null }
    }

    Text(stringResource(R.string.charger_mode_label), style = MaterialTheme.typography.titleSmall, modifier = Modifier.padding(start = 4.dp, top = 8.dp))
    fun choose(mode: ChargerMode) {
        selectedMode = mode
        liveChargingUpdate(sessionActive, mode, fixedAmps)?.let(onSetCharging)
    }
    Choice(
        stringResource(R.string.charger_mode_solar), stringResource(if (solarAllowed) R.string.charger_solar_hint else R.string.charger_manual_note),
        selected = selectedMode == ChargerMode.SOLAR, enabled = solarAllowed && available, onClick = { choose(ChargerMode.SOLAR) },
    )
    Choice(
        stringResource(R.string.charger_mode_fixed), stringResource(R.string.charger_fixed_hint),
        selected = selectedMode == ChargerMode.FIXED, enabled = available, onClick = { choose(ChargerMode.FIXED) },
    ) {
        if (selectedMode == ChargerMode.FIXED) Column(Modifier.padding(start = 18.dp, end = 18.dp, bottom = 14.dp)) {
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                Text(stringResource(R.string.charger_fixed_current), style = MaterialTheme.typography.bodyMedium, color = ems.quiet)
                Text(stringResource(R.string.charger_amps, fixedAmps), style = MaterialTheme.typography.titleMedium)
            }
            Slider(
                value = fixedAmps.toFloat(),
                enabled = available,
                onValueChange = { fixedAmps = it.toInt() },
                // Push the new current once, on release, so an active session retargets without
                // flooding the socket on every drag step.
                onValueChangeFinished = { liveChargingUpdate(sessionActive, ChargerMode.FIXED, fixedAmps)?.let(onSetCharging) },
                valueRange = amps.min.toFloat()..amps.max.toFloat(),
                steps = (amps.max - amps.min - 1).coerceAtLeast(0),
                // A dot for every ampere is more than anyone can read.
                colors = SliderDefaults.colors(
                    activeTickColor = Color.Transparent, inactiveTickColor = Color.Transparent,
                    disabledActiveTickColor = Color.Transparent, disabledInactiveTickColor = Color.Transparent,
                ),
                modifier = Modifier.fillMaxWidth(),
            )
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                for (end in listOf(amps.min, amps.max)) Text(stringResource(R.string.charger_amps, end), style = MaterialTheme.typography.labelMedium, color = ems.quiet)
            }
        }
    }

    val btn = chargerButtonState(sessionActive, pending)
    val label = when (btn.label) {
        ChargerButtonLabel.START -> stringResource(R.string.charger_start)
        ChargerButtonLabel.STOP -> stringResource(R.string.charger_stop)
        ChargerButtonLabel.STARTING -> stringResource(R.string.charger_starting)
        ChargerButtonLabel.STOPPING -> stringResource(R.string.charger_stopping)
    }
    val color = MaterialTheme.colorScheme.error
    val onClick = {
        val target = !sessionActive
        pending = if (target) PendingChange.STARTING else PendingChange.STOPPING
        onSetCharging(ChargerControl(mode = selectedMode, fixedAmps = fixedAmps, charging = target))
    }
    // Stopping is always possible: the server remembers it for when the charger is back.
    val enabled = btn.enabled && (available || sessionActive)
    val size = Modifier.fillMaxWidth().padding(vertical = 4.dp).heightIn(min = 56.dp)
    val content: @Composable RowScope.() -> Unit = {
        if (!btn.enabled) {
            CircularProgressIndicator(modifier = Modifier.size(18.dp), strokeWidth = 2.dp, color = LocalContentColor.current)
            Spacer(Modifier.width(10.dp))
        }
        Text(label)
    }
    if (btn.stopStyle) OutlinedButton(
        onClick, size, enabled, border = BorderStroke(2.dp, color.copy(alpha = if (enabled) 1f else 0.4f)),
        colors = ButtonDefaults.outlinedButtonColors(contentColor = color), content = content,
    )
    else Button(onClick, size, enabled, content = content)
}

/** One way to charge, with what it means. [more] is below it, and not part of what can be tapped to choose it. */
@Composable
private fun Choice(title: String, hint: String, selected: Boolean, enabled: Boolean, onClick: () -> Unit, more: @Composable () -> Unit = {}) = Surface(
    shape = MaterialTheme.shapes.medium,
    color = MaterialTheme.colorScheme.surfaceContainer,
    border = if (selected) BorderStroke(2.dp, MaterialTheme.colorScheme.primary.copy(alpha = if (enabled) 1f else 0.4f)) else null,
) {
    Column {
        Row(
            Modifier.fillMaxWidth().selectable(selected, enabled = enabled, role = Role.RadioButton, onClick = onClick).padding(horizontal = 18.dp, vertical = 14.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Column(Modifier.weight(1f).alpha(if (enabled) 1f else 0.5f)) {
                Text(title, style = MaterialTheme.typography.labelLarge)
                Text(hint, style = MaterialTheme.typography.bodySmall, color = LocalEmsColors.current.quiet)
            }
            RadioButton(selected, onClick = null, enabled = enabled)
        }
        more()
    }
}
