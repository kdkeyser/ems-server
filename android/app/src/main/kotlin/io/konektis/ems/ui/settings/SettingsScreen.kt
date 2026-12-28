package io.konektis.ems.ui.settings

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Switch
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.ui.Alignment
import androidx.compose.runtime.Composable
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import io.konektis.ems.R
import io.konektis.ems.data.settings.Settings
import io.konektis.ems.ui.components.EmsIcons

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun SettingsScreen(vm: SettingsViewModel, onBack: () -> Unit) {
    val saved by vm.settingsFlow.collectAsStateWithLifecycle(initialValue = Settings())
    var serverUrl by rememberSaveable(saved.serverUrl) { mutableStateOf(saved.serverUrl) }
    var username  by rememberSaveable(saved.username)  { mutableStateOf(saved.username) }
    var password  by rememberSaveable(saved.password)  { mutableStateOf(saved.password) }
    var useTls         by rememberSaveable(saved.useTls)              { mutableStateOf(saved.useTls) }
    var edgeKey        by rememberSaveable(saved.edgeKey)             { mutableStateOf(saved.edgeKey) }

    // Secrets must declare KeyboardType.Password, not just mask their display: the visual
    // transformation only changes what is drawn, so without this the IME treats the field as
    // ordinary text — suggestion strip on, and the typed value learned into the personalized
    // dictionary, where it resurfaces as an autocomplete suggestion in other apps.
    val secretKeyboard = KeyboardOptions(
        keyboardType = KeyboardType.Password,
        autoCorrectEnabled = false,
        capitalization = KeyboardCapitalization.None
    )
    // Identifiers are compared verbatim by the server (Sockets.kt), so autocapitalisation and
    // autocorrect can silently corrupt them into an auth failure.
    val identifierKeyboard = KeyboardOptions(
        autoCorrectEnabled = false,
        capitalization = KeyboardCapitalization.None
    )

    Column(Modifier.fillMaxSize()) {
        TopAppBar(
            title = { Text(stringResource(R.string.settings_title)) },
            navigationIcon = {
                IconButton(onClick = onBack) {
                    Icon(EmsIcons.Back, contentDescription = stringResource(R.string.action_back))
                }
            }
        )
        Column(
            // Also reachable above the keyboard, and on a phone on its side.
            Modifier.fillMaxWidth().verticalScroll(rememberScrollState()).imePadding().navigationBarsPadding().padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            OutlinedTextField(
                value = serverUrl,
                onValueChange = { serverUrl = it },
                label = { Text(stringResource(R.string.settings_server)) },
                placeholder = { Text(stringResource(R.string.settings_server_hint)) },
                keyboardOptions = KeyboardOptions(
                    keyboardType = KeyboardType.Uri,
                    autoCorrectEnabled = false,
                    capitalization = KeyboardCapitalization.None
                ),
                modifier = Modifier.fillMaxWidth()
            )
            OutlinedTextField(
                value = username,
                onValueChange = { username = it },
                label = { Text(stringResource(R.string.settings_username)) },
                keyboardOptions = identifierKeyboard,
                modifier = Modifier.fillMaxWidth()
            )
            OutlinedTextField(
                value = password,
                onValueChange = { password = it },
                label = { Text(stringResource(R.string.settings_password)) },
                visualTransformation = PasswordVisualTransformation(),
                keyboardOptions = secretKeyboard,
                modifier = Modifier.fillMaxWidth()
            )
            OutlinedTextField(
                value = edgeKey,
                onValueChange = { edgeKey = it },
                label = { Text(stringResource(R.string.settings_edge_key)) },
                visualTransformation = PasswordVisualTransformation(),
                keyboardOptions = secretKeyboard,
                modifier = Modifier.fillMaxWidth()
            )
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(stringResource(R.string.settings_use_tls))
                Spacer(Modifier.weight(1f))
                Switch(checked = useTls, onCheckedChange = { useTls = it })
            }
            if (!useTls) {
                Text(
                    stringResource(R.string.settings_tls_off_warning),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.error,
                )
            }
            Button(
                onClick = {
                    vm.save(
                        Settings(
                            serverUrl = serverUrl.trim(),
                            username = username.trim(),
                            password = password,
                            useTls = useTls,
                            edgeKey = edgeKey.trim()
                        )
                    )
                    onBack()
                },
                modifier = Modifier.fillMaxWidth()
            ) { Text(stringResource(R.string.action_save)) }
        }
    }
}
