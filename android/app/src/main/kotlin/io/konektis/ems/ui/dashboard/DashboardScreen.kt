package io.konektis.ems.ui.dashboard

import androidx.activity.compose.BackHandler
import androidx.annotation.StringRes
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Card
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import io.konektis.ems.R
import io.konektis.ems.data.ConnectionState
import io.konektis.ems.data.ControlState
import io.konektis.ems.data.model.DayItem
import io.konektis.ems.data.model.StatusState
import io.konektis.ems.ui.charger.ChargerScreen
import io.konektis.ems.ui.components.EmsIcons
import io.konektis.ems.ui.components.itemOf
import io.konektis.ems.ui.history.HistoryViewModel
import io.konektis.ems.ui.history.HistoryScreen
import io.konektis.ems.ui.overview.OverviewScreen

enum class Tab(@StringRes val labelRes: Int, val icon: ImageVector) {
    Overview(R.string.tab_overview, EmsIcons.House),
    Charger(R.string.tab_charger, EmsIcons.Car),
    History(R.string.tab_history, EmsIcons.History),
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun DashboardScreen(
    vm: DashboardViewModel,
    connectionState: ConnectionState,
    history: HistoryViewModel,
    onSystem: () -> Unit,
    onSignIn: () -> Unit,
) {
    val status by vm.statusState.collectAsStateWithLifecycle()
    val controlState by vm.controlState.collectAsStateWithLifecycle()
    val mode by vm.mode.collectAsStateWithLifecycle()
    val chargerControl by vm.chargerControl.collectAsStateWithLifecycle()
    val chargerAmps by vm.chargerAmps.collectAsStateWithLifecycle()
    val carBattery by vm.carBattery.collectAsStateWithLifecycle()
    var selectedTab by rememberSaveable { mutableStateOf(Tab.Overview) }
    BackHandler(enabled = selectedTab != Tab.Overview) { selectedTab = Tab.Overview }

    val statusBanner: String? = when (connectionState) {
        is ConnectionState.Connected -> null
        is ConnectionState.Connecting -> stringResource(R.string.conn_connecting)
        is ConnectionState.Disconnected -> stringResource(R.string.conn_disconnected) + (connectionState.error?.let { " — $it" } ?: "")
    }

    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text(stringResource(selectedTab.labelRes)) },
                actions = {
                    IconButton(onClick = onSystem) {
                        Icon(EmsIcons.Settings, contentDescription = stringResource(R.string.system_title))
                    }
                }
            )
        },
        bottomBar = {
            // The names have to fit next to each other.
            val density = LocalDensity.current
            CompositionLocalProvider(LocalDensity provides Density(density.density, density.fontScale.coerceAtMost(1.15f))) { NavigationBar {
                Tab.entries.forEach { tab ->
                    val label = stringResource(tab.labelRes)
                    NavigationBarItem(
                        icon = { Icon(tab.icon, contentDescription = null) },
                        label = { Text(label) },
                        selected = selectedTab == tab,
                        onClick = { selectedTab = tab }
                    )
                }
            } }
        }
    ) { paddingValues ->
        Column(Modifier.padding(paddingValues)) {
            if (statusBanner != null) Surface(
                color = MaterialTheme.colorScheme.surfaceVariant,
                shape = MaterialTheme.shapes.small,
                modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 4.dp),
            ) {
                Text(statusBanner, style = MaterialTheme.typography.bodyMedium, modifier = Modifier.padding(horizontal = 14.dp, vertical = 10.dp))
            }
            if (controlState is ControlState.Unauthenticated) SignInCard(onSignIn)
            when (selectedTab) {
                Tab.Overview -> {
                    val today by vm.today.collectAsStateWithLifecycle()
                    OverviewScreen(
                        state = status,
                        connected = connectionState is ConnectionState.Connected,
                        onOpen = { item -> history.open(item); selectedTab = Tab.History },
                        today = today,
                    )
                }
                Tab.Charger -> {
                    val today by vm.today.collectAsStateWithLifecycle()
                    ChargerScreen(
                        statusState = status,
                        controlState = controlState,
                        chargerControl = chargerControl,
                        mode = mode,
                        carBattery = carBattery,
                        amps = chargerAmps,
                        chargedWh = today?.chargedWh,
                        onSetCharging = vm::setCharging,
                    )
                }
                Tab.History -> {
                    val day by history.state.collectAsStateWithLifecycle()
                    LaunchedEffect(history) { history.keepCurrent() }
                    HistoryScreen(day, itemsOf(status), history::select, history::show, history::earlier, history::later, history::tryAgain)
                }
            }
        }
    }
}

/** What this house has, or everything as long as that isn't known. */
private fun itemsOf(status: StatusState?): List<DayItem> {
    val present = status?.devices.orEmpty().mapNotNull { itemOf(it.category) }.toSet()
    return DayItem.entries.filter { present.isEmpty() || it in present || it == DayItem.HOUSE }
}

@Composable
private fun SignInCard(onClick: () -> Unit) {
    Card(onClick, Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp)) {
        Row(Modifier.padding(16.dp), verticalAlignment = Alignment.CenterVertically) {
            Text(stringResource(R.string.sign_in_hint), style = MaterialTheme.typography.bodyMedium, modifier = Modifier.weight(1f))
            Icon(EmsIcons.Forward, contentDescription = null)
        }
    }
}
