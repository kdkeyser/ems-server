package io.konektis.ems.ui.dashboard

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Card
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import io.konektis.ems.R
import io.konektis.ems.data.ControlState
import io.konektis.ems.data.model.ManagerMode
import io.konektis.ems.ui.theme.LocalEmsColors

/**
 * AUTO/MANUAL master switch. The switch is ON for AUTO (the EMS optimises power) and OFF for
 * MANUAL (the EMS hands control back and stops steering). Switching to MANUAL asks for
 * confirmation because it changes how every device behaves.
 */
@Composable
fun ModeCard(
    controlState: ControlState,
    mode: ManagerMode?,
    onSetMode: (ManagerMode) -> Unit,
) {
    val ems = LocalEmsColors.current
    var confirmManual by rememberSaveable { mutableStateOf(false) }

    Card(
        modifier = Modifier
            .fillMaxWidth(),
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 16.dp, vertical = 12.dp),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Column(Modifier.weight(1f)) {
                Text(stringResource(R.string.ems_mode_label), style = MaterialTheme.typography.labelSmall, color = ems.quiet)
                val subtitle = stringResource(when (controlState) {
                    is ControlState.Connecting -> R.string.conn_connecting
                    is ControlState.Unauthenticated, is ControlState.Disconnected -> R.string.conn_disconnected
                    is ControlState.Authenticated -> when (mode) {
                        null -> R.string.ems_mode_waiting
                        ManagerMode.AUTO -> R.string.ems_mode_auto_subtitle
                        ManagerMode.MANUAL -> R.string.ems_mode_manual_subtitle
                    }
                })
                Text(
                    when (mode) {
                        ManagerMode.AUTO -> stringResource(R.string.ems_mode_auto)
                        ManagerMode.MANUAL -> stringResource(R.string.ems_mode_manual)
                        null -> "—"
                    },
                    fontSize = 18.sp,
                    fontWeight = FontWeight.SemiBold,
                )
                Text(subtitle, fontSize = 12.sp, color = ems.quiet, modifier = Modifier.padding(top = 2.dp))
            }
            Switch(
                checked = mode == ManagerMode.AUTO,
                enabled = controlState is ControlState.Authenticated && mode != null,
                onCheckedChange = { toAuto ->
                    if (toAuto) onSetMode(ManagerMode.AUTO) else confirmManual = true
                },
            )
        }
    }

    if (confirmManual) {
        AlertDialog(
            onDismissRequest = { confirmManual = false },
            title = { Text(stringResource(R.string.manual_dialog_title)) },
            text = {
                Text(stringResource(R.string.manual_dialog_body))
            },
            confirmButton = {
                // Without a connection the command would go nowhere, while the dialog would close as if it had.
                TextButton(enabled = controlState is ControlState.Authenticated, onClick = {
                    confirmManual = false
                    onSetMode(ManagerMode.MANUAL)
                }) { Text(stringResource(R.string.manual_dialog_confirm)) }
            },
            dismissButton = {
                TextButton(onClick = { confirmManual = false }) { Text(stringResource(R.string.action_cancel)) }
            },
        )
    }
}
