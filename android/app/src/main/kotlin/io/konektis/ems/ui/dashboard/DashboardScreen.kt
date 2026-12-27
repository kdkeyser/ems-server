package io.konektis.ems.ui.dashboard

import androidx.annotation.StringRes
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.List
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material3.Card
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import io.konektis.ems.R
import io.konektis.ems.data.ConnectionState
import io.konektis.ems.data.ControlState
import io.konektis.ems.data.model.ManagerMode
import io.konektis.ems.ui.charger.ChargerScreen
import io.konektis.ems.ui.components.EmsIcons
import io.konektis.ems.ui.devices.DevicesScreen
import io.konektis.ems.ui.overview.OverviewScreen

enum class Tab(@StringRes val labelRes: Int, val icon: ImageVector) {
    Overview(R.string.tab_overview, EmsIcons.House),
    Charger(R.string.tab_charger, EmsIcons.Charger),
    Devices(R.string.tab_devices, Icons.AutoMirrored.Filled.List),
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun DashboardScreen(
    vm: DashboardViewModel,
    connectionState: ConnectionState,
    onSettingsClick: () -> Unit
) {
    val status by vm.statusState.collectAsStateWithLifecycle()
    val controlState by vm.controlState.collectAsStateWithLifecycle()
    val mode by vm.mode.collectAsStateWithLifecycle()
    val canChangeMode by vm.canChangeMode.collectAsStateWithLifecycle()
    val chargerControl by vm.chargerControl.collectAsStateWithLifecycle()
    val chargerAmps by vm.chargerAmps.collectAsStateWithLifecycle()
    val carBattery by vm.carBattery.collectAsStateWithLifecycle()
    var selectedTab by rememberSaveable { mutableStateOf(Tab.Overview) }

    val statusBanner: Pair<Color, String>? = when (connectionState) {
        is ConnectionState.Connected -> null
        is ConnectionState.Connecting -> Color(0xFFFBBF24) to stringResource(R.string.conn_connecting)
        is ConnectionState.Disconnected ->
            Color(0xFFF87171) to (stringResource(R.string.conn_disconnected) +
                (connectionState.error?.let { " — $it" } ?: ""))
    }

    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text("EMS") },
                actions = {
                    IconButton(onClick = onSettingsClick) {
                        Icon(Icons.Default.Settings, contentDescription = stringResource(R.string.settings_title))
                    }
                }
            )
        },
        bottomBar = {
            NavigationBar {
                Tab.entries.forEach { tab ->
                    val label = stringResource(tab.labelRes)
                    NavigationBarItem(
                        icon = { Icon(tab.icon, contentDescription = label) },
                        label = { Text(label) },
                        selected = selectedTab == tab,
                        onClick = { selectedTab = tab }
                    )
                }
            }
        }
    ) { paddingValues ->
        Column(Modifier.padding(paddingValues)) {
            if (statusBanner != null) {
                val (bannerColor, bannerText) = statusBanner
                Surface(
                    color = bannerColor.copy(alpha = 0.2f),
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 16.dp, vertical = 4.dp)
                ) {
                    Text(bannerText, color = bannerColor, fontSize = 12.sp, modifier = Modifier.padding(8.dp))
                }
            }
            val signedOut = controlState is ControlState.Unauthenticated
            if (signedOut) SignInCard()
            // Only for those who can change it; to others the mode is of no use.
            val showMode = canChangeMode && !signedOut
            when (selectedTab) {
                Tab.Overview -> OverviewScreen(
                    state = status,
                    manual = showMode && mode == ManagerMode.MANUAL,
                    connected = connectionState is ConnectionState.Connected,
                    onOpen = { selectedTab = it },
                )
                Tab.Charger -> ChargerScreen(
                    statusState = status,
                    controlState = controlState,
                    chargerControl = chargerControl,
                    mode = mode,
                    carBattery = carBattery,
                    amps = chargerAmps,
                    onSetCharging = vm::setCharging
                )
                Tab.Devices -> DevicesScreen(
                    state = status,
                    modeCard = if (showMode) {
                        { ModeCard(controlState = controlState, mode = mode, onSetMode = vm::setMode) }
                    } else null,
                )
            }
        }
    }
}

@Composable
private fun SignInCard() {
    Card(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp)) {
        Text(stringResource(R.string.sign_in_hint), fontSize = 14.sp, modifier = Modifier.padding(16.dp))
    }
}
