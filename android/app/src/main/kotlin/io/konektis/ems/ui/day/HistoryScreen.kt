package io.konektis.ems.ui.day

import androidx.annotation.StringRes
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.BiasAlignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import io.konektis.ems.R
import io.konektis.ems.data.model.DayItem
import io.konektis.ems.data.model.DayPower
import io.konektis.ems.ui.components.EmsIcons
import io.konektis.ems.ui.components.formatEnergy
import io.konektis.ems.ui.components.formatWatts
import io.konektis.ems.ui.components.iconOf
import io.konektis.ems.ui.homeTimeFormat
import io.konektis.ems.ui.theme.LocalEmsColors
import kotlin.math.abs

/** What power above or below zero is called: the total of the day, the power at one moment, and the highest power. */
private class Direction(@StringRes val total: Int, @StringRes val moment: Int, @StringRes val highest: Int = R.string.day_highest)

/** [negative] only where power goes both ways. */
private class ItemTexts(val positive: Direction, val negative: Direction? = null)

private fun textsOf(item: DayItem): ItemTexts = when (item) {
    DayItem.SOLAR -> ItemTexts(Direction(R.string.today_produced, R.string.day_moment))
    DayItem.GRID -> ItemTexts(
        Direction(R.string.day_imported, R.string.day_importing, R.string.day_highest_import),
        Direction(R.string.day_exported, R.string.day_exporting, R.string.day_highest_export),
    )
    DayItem.BATTERY -> ItemTexts(
        Direction(R.string.day_charged, R.string.day_charging, R.string.day_highest_charging),
        Direction(R.string.day_discharged, R.string.day_discharging, R.string.day_highest_discharging),
    )
    DayItem.HOUSE, DayItem.CHARGER, DayItem.HEAT_PUMP -> ItemTexts(Direction(R.string.today_used, R.string.day_moment))
}

@StringRes
private fun nameOf(item: DayItem): Int = when (item) {
    DayItem.SOLAR -> R.string.flow_solar
    DayItem.GRID -> R.string.flow_grid
    DayItem.BATTERY -> R.string.flow_battery
    DayItem.HOUSE -> R.string.flow_home
    DayItem.CHARGER -> R.string.flow_charger
    DayItem.HEAT_PUMP -> R.string.flow_heatpump
}

/** What one part of the house did during a day. [items]: those this house has. */
@Composable
fun HistoryScreen(state: DayState, items: List<DayItem>, onItem: (DayItem) -> Unit, onEarlier: () -> Unit, onLater: () -> Unit, onTryAgain: () -> Unit) {
    Column(
        Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(horizontal = 16.dp, vertical = 4.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Items(items, state.item, onItem)
        Surface(Modifier.fillMaxWidth(), shape = MaterialTheme.shapes.large, color = MaterialTheme.colorScheme.surfaceContainer) {
            Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(8.dp), horizontalAlignment = Alignment.CenterHorizontally) {
                Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                    IconButton(onClick = onEarlier) { Icon(EmsIcons.Back, contentDescription = stringResource(R.string.day_earlier)) }
                    Text(
                        if (state.isToday) stringResource(R.string.day_today, homeTimeFormat("dMMMM").format(state.date)) else homeTimeFormat("EEEEdMMMM").format(state.date),
                        style = MaterialTheme.typography.titleSmall, textAlign = TextAlign.Center, modifier = Modifier.weight(1f),
                    )
                    IconButton(onClick = onLater, enabled = !state.isToday) { Icon(EmsIcons.Forward, contentDescription = stringResource(R.string.day_later)) }
                }
                when (val view = state.view) {
                    is DayView.Shown -> if (view.day.watts.all { it == null }) Message(R.string.day_no_readings) else Day(state.item, view.day, key = "${state.item} ${state.date}")
                    DayView.Waiting -> Box(Modifier.heightIn(min = 200.dp), Alignment.Center) { CircularProgressIndicator() }
                    DayView.SignIn -> Message(R.string.day_sign_in)
                    DayView.NoConnection -> Message(R.string.day_no_connection)
                    DayView.NoHistory -> Message(R.string.day_no_history)
                    DayView.Failed -> {
                        Message(R.string.day_failed)
                        TextButton(onClick = onTryAgain) { Text(stringResource(R.string.day_try_again)) }
                    }
                }
            }
        }
        (state.view as? DayView.Shown)?.let { Facts(state.item, it.day) }
    }
}

/** One button for each item, next to each other. They scroll where they don't fit. */
@Composable
private fun Items(items: List<DayItem>, chosen: DayItem, onItem: (DayItem) -> Unit) {
    val density = LocalDensity.current
    CompositionLocalProvider(LocalDensity provides Density(density.density, density.fontScale.coerceAtMost(1.1f))) {
        BoxWithConstraints(Modifier.fillMaxWidth()) {
            // Where they don't fit, half of one shows that there are more.
            val width = (maxWidth / items.size.coerceAtLeast(1)).let { if (it < 54.dp) maxWidth / 5.5f else it }
            Row(Modifier.horizontalScroll(rememberScrollState())) {
                for (item in items) {
                    val isChosen = item == chosen
                    val name = stringResource(nameOf(item))
                    Column(
                        Modifier.width(width).clip(MaterialTheme.shapes.small)
                            .selectable(isChosen, role = Role.Tab) { onItem(item) }
                            .semantics { contentDescription = name }.padding(vertical = 4.dp),
                        horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(4.dp),
                    ) {
                        Surface(
                            Modifier.size(46.dp), shape = CircleShape, color = MaterialTheme.colorScheme.surfaceContainer,
                            border = if (isChosen) BorderStroke(3.dp, LocalEmsColors.current.of(item)) else BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
                        ) { Box(contentAlignment = Alignment.Center) { Icon(iconOf(item), contentDescription = null, modifier = Modifier.size(22.dp)) } }
                        Text(
                            if (item == DayItem.HEAT_PUMP) stringResource(R.string.history_heat) else name, maxLines = 1,
                            style = MaterialTheme.typography.labelMedium, fontWeight = if (isChosen) FontWeight.ExtraBold else null,
                            color = if (isChosen) MaterialTheme.colorScheme.onSurface else LocalEmsColors.current.quiet,
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun Message(@StringRes text: Int) = Text(stringResource(text), textAlign = TextAlign.Center, modifier = Modifier.padding(24.dp))

@Composable
private fun Day(item: DayItem, day: DayPower, key: String) {
    val texts = textsOf(item)
    var selected by rememberSaveable(key) { mutableStateOf<Int?>(null) }
    val clock = homeTimeFormat("HHmm")

    @Composable
    fun power(watts: Int): String {
        val direction = if (watts < 0) texts.negative ?: texts.positive else texts.positive
        // Nothing flows at zero, so it has no direction either.
        return stringResource(if (watts == 0) R.string.day_moment else direction.moment, formatWatts(watts))
    }

    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceEvenly) {
        val name = stringResource(texts.positive.total)
        Total(day.positiveWh, if (day.missingMinutes > 0) stringResource(R.string.day_at_least, name) else name, alone = texts.negative == null)
        texts.negative?.let { Total(day.negativeWh, stringResource(it.total), alone = false) }
    }

    val moment = selected?.takeIf { it in day.watts.indices }
    Box(Modifier.fillMaxWidth().heightIn(min = 34.dp), Alignment.Center) {
        if (moment == null) Text(stringResource(R.string.day_touch), style = MaterialTheme.typography.bodySmall, color = LocalEmsColors.current.quiet, textAlign = TextAlign.Center)
        else Surface(
            // Above the chosen moment, as far as the sides allow.
            Modifier.align(BiasAlignment(2f * moment / day.watts.size - 1, 0f)),
            shape = MaterialTheme.shapes.small, color = MaterialTheme.colorScheme.onSurface, contentColor = MaterialTheme.colorScheme.surface,
        ) {
            Text(
                "${clock.format(day.timeOf(moment))} · ${day.watts[moment]?.let { power(it) } ?: stringResource(R.string.day_moment_unknown)}",
                style = MaterialTheme.typography.bodyMedium, modifier = Modifier.padding(horizontal = 12.dp, vertical = 6.dp),
            )
        }
    }

    val highest = day.watts.indices.filter { day.watts[it] != null }.maxBy { abs(day.watts[it]!!) }
    DayChart(
        day, LocalEmsColors.current.of(item), selected, onSelect = { selected = it },
        description = stringResource(R.string.day_chart, power(day.watts[highest]!!), clock.format(day.timeOf(highest))),
    )
}

@Composable
private fun Total(wh: Int?, name: String, alone: Boolean) =
    Column(Modifier.semantics(mergeDescendants = true) {}, horizontalAlignment = Alignment.CenterHorizontally) {
        Text(formatEnergy(wh ?: 0), style = if (alone) MaterialTheme.typography.displaySmall else MaterialTheme.typography.headlineSmall)
        Text(name, style = MaterialTheme.typography.bodyMedium, color = LocalEmsColors.current.quiet)
    }

/** At most two things worth knowing of this day, below the chart. */
@Composable
private fun Facts(item: DayItem, day: DayPower) {
    val clock = homeTimeFormat("HHmm")
    val texts = textsOf(item)
    fun at(step: Int): String = clock.format(day.timeOf(step))

    @Composable
    fun power(step: Int?, @StringRes name: Int): Pair<String, String>? = step?.let { formatWatts(day.watts[it]) to stringResource(name, at(it)) }

    val facts = listOfNotNull(
        power(day.highest(), texts.positive.highest),
        when (item) {
            DayItem.GRID, DayItem.BATTERY -> texts.negative?.let { power(day.highest(below = true), it.highest) }
            DayItem.HOUSE -> power(day.lowest(), R.string.day_lowest)
            DayItem.SOLAR -> day.active()?.let { stringResource(R.string.day_from_to, at(it.first), at(it.last)) to stringResource(R.string.day_sun) }
            DayItem.CHARGER, DayItem.HEAT_PUMP -> day.activeMinutes().takeIf { it > 0 }?.let { stringResource(R.string.day_duration, it / 60, it % 60) to stringResource(R.string.day_in_use) }
        },
    )
    if (facts.isEmpty()) return
    Row(Modifier.height(IntrinsicSize.Min), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
        for ((value, name) in facts) Surface(Modifier.weight(1f).fillMaxHeight(), shape = MaterialTheme.shapes.medium, color = MaterialTheme.colorScheme.surfaceContainer) {
            Column(Modifier.semantics(mergeDescendants = true) {}.padding(horizontal = 16.dp, vertical = 12.dp)) {
                Text(value, style = MaterialTheme.typography.titleMedium)
                Text(name, style = MaterialTheme.typography.bodySmall, color = LocalEmsColors.current.quiet)
            }
        }
    }
}
