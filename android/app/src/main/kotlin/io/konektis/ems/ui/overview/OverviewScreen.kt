package io.konektis.ems.ui.overview

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Card
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import io.konektis.ems.R
import io.konektis.ems.data.model.DeviceCategory
import io.konektis.ems.data.model.Spare
import io.konektis.ems.data.model.StatusState
import io.konektis.ems.ui.components.EnergyFlowDiagram
import io.konektis.ems.ui.components.WaitingForData
import io.konektis.ems.ui.dashboard.Tab

/**
 * The first screen, to be understood at a glance. Details are on the other tabs. [manual]: tell that the EMS
 * doesn't steer. Without a connection the last readings stay readable but look old, and are no advice for now.
 */
@Composable
fun OverviewScreen(state: StatusState?, manual: Boolean, connected: Boolean, onOpen: (Tab) -> Unit, modifier: Modifier = Modifier) {
    Column(
        modifier = modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(16.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(16.dp),
    ) {
        state?.spare?.let { SpareCard(if (connected) it else Spare.Unknown) }
        if (manual) {
            Card(onClick = { onOpen(Tab.Devices) }, modifier = Modifier.fillMaxWidth()) {
                Text(stringResource(R.string.overview_manual), fontSize = 14.sp, modifier = Modifier.padding(16.dp))
            }
        }
        if (state == null || state.devices.isEmpty()) WaitingForData()
        else EnergyFlowDiagram(state, onOpen = { onOpen(tabOf(it)) }, Modifier.alpha(if (connected) 1f else 0.5f))
    }
}

/** Where the details of these devices are. */
private fun tabOf(category: DeviceCategory): Tab = when (category) {
    DeviceCategory.CHARGER -> Tab.Charger
    DeviceCategory.SOLAR, DeviceCategory.GRID, DeviceCategory.BATTERY, DeviceCategory.HEAT_PUMP, DeviceCategory.UNKNOWN -> Tab.Devices
}
