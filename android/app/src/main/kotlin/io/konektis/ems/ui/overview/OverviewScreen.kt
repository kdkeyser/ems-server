package io.konektis.ems.ui.overview

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import io.konektis.ems.R
import io.konektis.ems.data.model.DeviceCategory
import io.konektis.ems.data.model.Spare
import io.konektis.ems.data.model.SpareLevel
import io.konektis.ems.data.model.StatusState
import io.konektis.ems.ui.components.EnergyFlowDiagram
import io.konektis.ems.ui.components.WaitingForData
import io.konektis.ems.ui.components.formatWatts
import io.konektis.ems.ui.dashboard.Tab
import io.konektis.ems.ui.theme.LocalEmsColors

/**
 * The first screen, to be understood at a glance: the color behind the drawing tells whether this is a good
 * moment to start a machine. Details are on the other tabs. Without a connection the last readings stay
 * readable but look old, and are no advice for now.
 */
@Composable
fun OverviewScreen(state: StatusState?, connected: Boolean, onOpen: (Tab) -> Unit, modifier: Modifier = Modifier) {
    Column(
        modifier = modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(12.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        if (state == null || state.devices.isEmpty()) {
            WaitingForData()
        } else {
            SpareBackground(if (connected || state.spare == null) state.spare else Spare.Unknown, Modifier.alpha(if (connected) 1f else 0.5f)) {
                EnergyFlowDiagram(state, onOpen = { onOpen(tabOf(it)) })
            }
            state.peak?.expectedW?.takeIf { connected }?.let { NewPeak(it, state.peak.monthW) }
        }
    }
}

/** The line below the drawing says the same as the color, for who can't tell the colors apart. */
@Composable
private fun SpareBackground(spare: Spare?, modifier: Modifier, drawing: @Composable () -> Unit) {
    val ems = LocalEmsColors.current
    val color = when (spare) {
        is Spare.Known -> when (spare.level) {
            SpareLevel.EXCESS -> ems.excessBg
            SpareLevel.BALANCED -> ems.balancedBg
            SpareLevel.SHORT -> ems.shortBg
        }
        Spare.Unknown, null -> Color.Transparent
    }
    val line = when (spare) {
        is Spare.Known -> when (spare.level) {
            SpareLevel.EXCESS -> stringResource(R.string.spare_excess, formatWatts(spare.watts))
            SpareLevel.BALANCED -> stringResource(R.string.spare_balanced)
            SpareLevel.SHORT -> stringResource(R.string.spare_short, formatWatts(spare.watts))
        }
        Spare.Unknown -> stringResource(R.string.spare_unknown)
        null -> null
    }
    Surface(
        modifier = modifier.widthIn(max = 500.dp).testTag("drawing"),
        shape = RoundedCornerShape(28.dp),
        color = color,
        border = if (spare is Spare.Known) null else BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
    ) {
        Column(Modifier.padding(horizontal = 8.dp, vertical = 16.dp), horizontalAlignment = Alignment.CenterHorizontally) {
            drawing()
            line?.let {
                Text(it, fontSize = 16.sp, fontWeight = FontWeight.SemiBold, color = ems.onTile, textAlign = TextAlign.Center, modifier = Modifier.padding(top = 12.dp))
            }
        }
    }
}

/** Only while this quarter-hour is heading for a new peak, so that something can still be switched off. */
@Composable
private fun NewPeak(expectedW: Int, monthW: Int) {
    Surface(
        modifier = Modifier.padding(top = 12.dp).widthIn(max = 500.dp).fillMaxWidth(),
        shape = RoundedCornerShape(20.dp),
        color = MaterialTheme.colorScheme.error,
    ) {
        Column(Modifier.padding(12.dp).semantics(mergeDescendants = false) { liveRegion = LiveRegionMode.Polite }, horizontalAlignment = Alignment.CenterHorizontally) {
            Text(stringResource(R.string.peak_expected, formatWatts(expectedW)), fontSize = 16.sp, fontWeight = FontWeight.SemiBold, textAlign = TextAlign.Center)
            Text(stringResource(R.string.peak_so_far, formatWatts(monthW)), fontSize = 14.sp, textAlign = TextAlign.Center)
        }
    }
}

/** Where the details of these devices are. */
private fun tabOf(category: DeviceCategory): Tab = when (category) {
    DeviceCategory.CHARGER -> Tab.Charger
    DeviceCategory.SOLAR, DeviceCategory.GRID, DeviceCategory.BATTERY, DeviceCategory.HEAT_PUMP, DeviceCategory.UNKNOWN -> Tab.Devices
}
