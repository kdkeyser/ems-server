package io.konektis.ems.ui.overview

import androidx.annotation.StringRes
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import io.konektis.ems.R
import io.konektis.ems.data.TodayTotals
import io.konektis.ems.data.model.DayItem
import io.konektis.ems.data.model.Spare
import io.konektis.ems.data.model.SpareLevel
import io.konektis.ems.data.model.StatusState
import io.konektis.ems.ui.components.EmsIcons
import io.konektis.ems.ui.components.EnergyFlowDiagram
import io.konektis.ems.ui.components.WaitingForData
import io.konektis.ems.ui.components.formatEnergy
import io.konektis.ems.ui.components.formatWatts
import io.konektis.ems.ui.theme.LocalEmsColors

private val WIDEST = 500.dp

/**
 * The first screen, to be understood at a glance: the color behind the drawing tells whether this is a good
 * moment to start a machine. A tap on anything in it opens its day; the separate devices are on the System screen.
 * Without a connection the last readings stay readable but look old, and are no advice for now.
 */
@Composable
fun OverviewScreen(state: StatusState?, connected: Boolean, onOpen: (DayItem) -> Unit, modifier: Modifier = Modifier, today: TodayTotals? = null) {
    Column(
        modifier = modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(horizontal = 16.dp, vertical = 4.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        if (state == null || state.devices.isEmpty()) {
            WaitingForData()
        } else {
            SpareBackground(if (connected || state.spare == null) state.spare else Spare.Unknown, Modifier.alpha(if (connected) 1f else 0.5f)) {
                EnergyFlowDiagram(state, live = connected, onOpen = onOpen)
            }
            state.peak?.expectedW?.takeIf { connected }?.let { NewPeak(it, state.peak.monthW) }
            today?.let { Today(it) }
        }
    }
}

/** The text above the drawing says the same as the color, for who can't tell the colors apart. */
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
    val (line, hint) = when (spare) {
        is Spare.Known -> when (spare.level) {
            SpareLevel.EXCESS -> stringResource(R.string.spare_excess, formatWatts(spare.watts)) to stringResource(R.string.spare_excess_hint)
            SpareLevel.BALANCED -> stringResource(R.string.spare_balanced) to null
            SpareLevel.SHORT -> stringResource(R.string.spare_short, formatWatts(spare.watts)) to stringResource(R.string.spare_short_hint)
        }
        Spare.Unknown -> stringResource(R.string.spare_unknown) to null
        null -> null to null
    }
    Surface(
        modifier = modifier.widthIn(max = WIDEST).testTag("drawing"),
        shape = MaterialTheme.shapes.extraLarge,
        color = color,
        contentColor = MaterialTheme.colorScheme.onSurface,
        border = if (spare is Spare.Known) null else BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
    ) {
        Column(Modifier.fillMaxWidth().padding(start = 8.dp, end = 8.dp, top = 18.dp, bottom = 8.dp), horizontalAlignment = Alignment.CenterHorizontally) {
            line?.let { Text(it, style = MaterialTheme.typography.headlineSmall, textAlign = TextAlign.Center, modifier = Modifier.padding(horizontal = 12.dp)) }
            hint?.let { Text(it, style = MaterialTheme.typography.bodyMedium, color = ems.quiet, textAlign = TextAlign.Center, modifier = Modifier.padding(horizontal = 12.dp)) }
            Column(Modifier.padding(top = if (line == null) 0.dp else 14.dp)) { drawing() }
        }
    }
}

/** Only while this quarter-hour is heading for a new peak, so that something can still be switched off. */
@Composable
private fun NewPeak(expectedW: Int, monthW: Int) {
    Surface(Modifier.widthIn(max = WIDEST).fillMaxWidth(), shape = MaterialTheme.shapes.medium, color = MaterialTheme.colorScheme.error) {
        Row(Modifier.padding(horizontal = 18.dp, vertical = 12.dp), horizontalArrangement = Arrangement.spacedBy(12.dp), verticalAlignment = Alignment.CenterVertically) {
            Icon(EmsIcons.Warning, contentDescription = null)
            Column(Modifier.semantics(mergeDescendants = false) { liveRegion = LiveRegionMode.Polite }) {
                Text(stringResource(R.string.peak_expected, formatWatts(expectedW)), style = MaterialTheme.typography.titleSmall)
                Text(stringResource(R.string.peak_so_far, formatWatts(monthW)), style = MaterialTheme.typography.bodySmall)
            }
        }
    }
}

@Composable
private fun Today(today: TodayTotals) {
    val totals = listOf(
        today.producedWh to R.string.today_produced,
        today.usedWh to R.string.today_used,
        today.importedWh to R.string.today_imported,
    )
    if (totals.all { (wh) -> wh == null }) return

    @Composable
    fun nameOf(@StringRes name: Int) = stringResource(name).let { if (name == R.string.today_used && today.usedAtLeast) stringResource(R.string.day_at_least, it) else it }

    Surface(Modifier.widthIn(max = WIDEST).fillMaxWidth(), shape = MaterialTheme.shapes.medium, color = MaterialTheme.colorScheme.surfaceContainer) {
        Column(Modifier.padding(horizontal = 18.dp, vertical = 12.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Text(stringResource(R.string.today), style = MaterialTheme.typography.labelSmall)
            // Large text has no room for three next to each other.
            if (LocalDensity.current.fontScale > 1.15f) for ((wh, name) in totals) { if (wh != null) Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                Text(nameOf(name), style = MaterialTheme.typography.bodySmall, color = LocalEmsColors.current.quiet, modifier = Modifier.weight(1f))
                Text(formatEnergy(wh), style = MaterialTheme.typography.titleMedium)
            } } else Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                for ((wh, name) in totals) if (wh != null) Column(Modifier.weight(1f)) {
                    Text(formatEnergy(wh), style = MaterialTheme.typography.titleMedium)
                    Text(nameOf(name), style = MaterialTheme.typography.labelMedium, color = LocalEmsColors.current.quiet)
                }
            }
        }
    }
}
