package io.konektis.ems.ui.devices

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import io.konektis.ems.data.model.StatusState
import io.konektis.ems.ui.components.DeviceCard
import io.konektis.ems.ui.components.WaitingForData

/** Every device on its own. [modeCard] is on top, for those who can change the mode. */
@Composable
fun DevicesScreen(state: StatusState?, modeCard: (@Composable () -> Unit)?, modifier: Modifier = Modifier) {
    Column(
        modifier = modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        modeCard?.invoke()
        val devices = state?.devices.orEmpty()
        if (devices.isEmpty()) WaitingForData() else devices.forEach { DeviceCard(it) }
    }
}
