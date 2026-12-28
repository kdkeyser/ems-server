package io.konektis.ems.ui.system

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import io.konektis.ems.R
import io.konektis.ems.data.ControlState
import io.konektis.ems.data.model.DeviceHealth
import io.konektis.ems.data.model.StatusState
import io.konektis.ems.ui.components.EmsIcons
import io.konektis.ems.ui.components.WaitingForData
import io.konektis.ems.ui.dashboard.DashboardViewModel
import io.konektis.ems.ui.theme.LocalEmsColors

/** What most people rarely need: automatic control, for those who may change it, every device on its own, and the way to the sign-in. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun SystemScreen(vm: DashboardViewModel, onServer: () -> Unit, onBack: () -> Unit) {
    val status by vm.statusState.collectAsStateWithLifecycle()
    val controlState by vm.controlState.collectAsStateWithLifecycle()
    val mode by vm.mode.collectAsStateWithLifecycle()
    val canChangeMode by vm.canChangeMode.collectAsStateWithLifecycle()

    Column(Modifier.fillMaxSize()) {
        TopAppBar(
            title = { Text(stringResource(R.string.system_title)) },
            navigationIcon = { IconButton(onClick = onBack) { Icon(EmsIcons.Back, contentDescription = stringResource(R.string.action_back)) } },
        )
        Column(
            Modifier.fillMaxSize().verticalScroll(rememberScrollState()).navigationBarsPadding().padding(horizontal = 16.dp, vertical = 4.dp),
            verticalArrangement = Arrangement.spacedBy(16.dp),
        ) {
            // To others the mode is of no use.
            if (canChangeMode && controlState !is ControlState.Unauthenticated) ModeCard(controlState, mode, onSetMode = vm::setMode)
            Devices(status)
            Server(controlState, onServer)
        }
    }
}

@Composable
private fun Devices(state: StatusState?) {
    if (state == null || state.devices.isEmpty()) return WaitingForData()
    val offline = state.devices.count { it.health is DeviceHealth.Offline }
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Row(Modifier.fillMaxWidth().padding(horizontal = 4.dp), horizontalArrangement = Arrangement.SpaceBetween) {
            Text(stringResource(R.string.system_devices), style = MaterialTheme.typography.titleSmall)
            if (offline > 0) Text(pluralStringResource(R.plurals.system_offline, offline, offline), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.error)
        }
        Surface(shape = MaterialTheme.shapes.medium, color = MaterialTheme.colorScheme.surfaceContainer) {
            Column {
                state.devices.forEachIndexed { index, device ->
                    if (index > 0) HorizontalDivider()
                    DeviceRow(device, state)
                }
            }
        }
    }
}

@Composable
private fun Server(controlState: ControlState, onClick: () -> Unit) =
    Surface(onClick, Modifier.fillMaxWidth(), shape = MaterialTheme.shapes.medium, color = MaterialTheme.colorScheme.surfaceContainer) {
        Row(Modifier.padding(horizontal = 16.dp, vertical = 14.dp), verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                Text(stringResource(R.string.settings_title), style = MaterialTheme.typography.titleSmall)
                Text(
                    stringResource(when (controlState) {
                        ControlState.Authenticated -> R.string.conn_connected
                        ControlState.Connecting -> R.string.conn_connecting
                        ControlState.Unauthenticated -> R.string.conn_not_signed_in
                        is ControlState.Disconnected -> R.string.conn_disconnected
                    }),
                    style = MaterialTheme.typography.bodySmall,
                    color = LocalEmsColors.current.quiet,
                )
            }
            Icon(EmsIcons.Forward, contentDescription = null)
        }
    }
