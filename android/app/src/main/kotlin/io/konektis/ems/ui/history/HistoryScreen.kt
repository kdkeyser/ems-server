package io.konektis.ems.ui.history

import androidx.annotation.StringRes
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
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
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import io.konektis.ems.R
import io.konektis.ems.data.model.DayItem
import io.konektis.ems.data.model.DayPower
import io.konektis.ems.data.model.HistoryPeriod
import io.konektis.ems.data.model.ItemEnergy
import io.konektis.ems.ui.components.EmsIcons
import io.konektis.ems.ui.components.formatEnergy
import io.konektis.ems.ui.components.formatWatts
import io.konektis.ems.ui.components.iconOf
import io.konektis.ems.ui.homeDateFormat
import io.konektis.ems.ui.homeTimeFormat
import io.konektis.ems.ui.theme.LocalEmsColors
import kotlin.math.abs

/** What power above or below zero is called: the total of the day, the power at one moment, the highest power, and the day or month with the most energy. */
private class Direction(@StringRes val total: Int, @StringRes val moment: Int, @StringRes val highest: Int = R.string.day_highest, @StringRes val most: Int = R.string.energy_most)

/** [negative] only where power goes both ways. */
private class ItemTexts(val positive: Direction, val negative: Direction? = null)

private fun textsOf(item: DayItem): ItemTexts = when (item) {
    DayItem.SOLAR -> ItemTexts(Direction(R.string.today_produced, R.string.day_moment))
    DayItem.GRID -> ItemTexts(
        Direction(R.string.day_imported, R.string.day_importing, R.string.day_highest_import, R.string.energy_most_import),
        Direction(R.string.day_exported, R.string.day_exporting, R.string.day_highest_export, R.string.energy_most_export),
    )
    DayItem.BATTERY -> ItemTexts(
        Direction(R.string.day_charged, R.string.day_charging, R.string.day_highest_charging, R.string.energy_most_charging),
        Direction(R.string.day_discharged, R.string.day_discharging, R.string.day_highest_discharging, R.string.energy_most_discharging),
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

/** What one part of the house did during a day, week, month or year. [items]: those this house has. */
@Composable
fun HistoryScreen(state: HistoryState, items: List<DayItem>, onItem: (DayItem) -> Unit, onPeriod: (HistoryPeriod) -> Unit, onEarlier: () -> Unit, onLater: () -> Unit, onTryAgain: () -> Unit) {
    BoxWithConstraints(Modifier.fillMaxSize()) {
        Column(
            // As high as the screen, the chart taking what the rest leaves. Higher only when that is too little for it.
            Modifier.verticalScroll(rememberScrollState()).heightIn(min = maxHeight).height(IntrinsicSize.Min).padding(horizontal = 16.dp, vertical = 4.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Items(items, state.item, this@BoxWithConstraints.maxWidth - 32.dp, onItem)
            Surface(Modifier.fillMaxWidth().weight(1f), shape = MaterialTheme.shapes.large, color = MaterialTheme.colorScheme.surfaceContainer) {
                Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(8.dp), horizontalAlignment = Alignment.CenterHorizontally) {
                    if (state.canChoosePeriod) Periods(state.period, onPeriod)
                    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                        IconButton(onClick = onEarlier) { Icon(EmsIcons.Back, contentDescription = stringResource(R.string.day_earlier)) }
                        Text(
                            titleOf(state),
                            style = MaterialTheme.typography.titleSmall, textAlign = TextAlign.Center, modifier = Modifier.weight(1f),
                        )
                        IconButton(onClick = onLater, enabled = !state.isCurrent) { Icon(EmsIcons.Forward, contentDescription = stringResource(R.string.day_later)) }
                    }
                    val key = "${state.item} ${state.period} ${state.period.startOf(state.date)}"
                    when (val view = state.view) {
                        is HistoryView.Day -> if (view.day.watts.all { it == null }) Message(R.string.day_no_readings) else Day(state.item, view.day, key)
                        is HistoryView.Energy -> if (view.bars.all { it.positiveWh == null }) Message(R.string.day_no_readings) else Energy(state.item, state.period, view.bars, key)
                        HistoryView.Waiting -> Box(Modifier.heightIn(min = 200.dp), Alignment.Center) { CircularProgressIndicator() }
                        HistoryView.SignIn -> Message(R.string.day_sign_in)
                        HistoryView.NoConnection -> Message(R.string.day_no_connection)
                        HistoryView.NoHistory -> Message(R.string.day_no_history)
                        HistoryView.Failed -> {
                            Message(R.string.day_failed)
                            TextButton(onClick = onTryAgain) { Text(stringResource(R.string.day_try_again)) }
                        }
                    }
                }
            }
            when (val view = state.view) {
                is HistoryView.Day -> Facts(factsOf(state.item, view.day))
                is HistoryView.Energy -> Facts(factsOf(state, view.bars))
                HistoryView.Waiting, HistoryView.SignIn, HistoryView.NoConnection, HistoryView.NoHistory, HistoryView.Failed -> {}
            }
        }
    }
}

@Composable
private fun titleOf(state: HistoryState): String = when (state.period) {
    HistoryPeriod.DAY ->
        if (state.isCurrent) stringResource(R.string.day_today, homeTimeFormat("dMMMM").format(state.date)) else homeTimeFormat("EEEEdMMMM").format(state.date)
    HistoryPeriod.WEEK -> state.period.startOf(state.date).let { from -> homeTimeFormat("dMMM").run { "${format(from)} – ${format(from.plusDays(6))}" } }
    HistoryPeriod.MONTH -> homeTimeFormat("yMMMM").format(state.date)
    HistoryPeriod.YEAR -> "${state.date.year}"
}

@StringRes
private fun nameOf(period: HistoryPeriod): Int = when (period) {
    HistoryPeriod.DAY -> R.string.period_day
    HistoryPeriod.WEEK -> R.string.period_week
    HistoryPeriod.MONTH -> R.string.period_month
    HistoryPeriod.YEAR -> R.string.period_year
}

/** Text that has to fit next to other text, and so grows with the phone's setting only up to [most]. */
@Composable
private fun SmallerText(most: Float, content: @Composable () -> Unit) {
    val density = LocalDensity.current
    CompositionLocalProvider(LocalDensity provides Density(density.density, density.fontScale.coerceAtMost(most)), content = content)
}

@Composable
private fun Periods(chosen: HistoryPeriod, onPeriod: (HistoryPeriod) -> Unit) = SmallerText(1.1f) {
    Row(Modifier.fillMaxWidth().clip(CircleShape).background(MaterialTheme.colorScheme.background).padding(4.dp)) {
        for (period in HistoryPeriod.entries) {
            val isChosen = period == chosen
            Text(
                stringResource(nameOf(period)), maxLines = 1, textAlign = TextAlign.Center, style = MaterialTheme.typography.labelLarge,
                color = if (isChosen) MaterialTheme.colorScheme.onPrimaryContainer else LocalEmsColors.current.quiet,
                modifier = Modifier.weight(1f).clip(CircleShape).background(if (isChosen) MaterialTheme.colorScheme.primaryContainer else Color.Transparent)
                    .selectable(isChosen, role = Role.Tab) { onPeriod(period) }.padding(vertical = 10.dp),
            )
        }
    }
}

/** One button for each item, next to each other. They scroll where they don't fit. */
@Composable
private fun Items(items: List<DayItem>, chosen: DayItem, room: Dp, onItem: (DayItem) -> Unit) {
    SmallerText(1.1f) {
        // Where they don't fit, half of one shows that there are more.
        val width = (room / items.size.coerceAtLeast(1)).let { if (it < 54.dp) room / 5.5f else it }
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

@Composable
private fun Message(@StringRes text: Int) = Text(stringResource(text), textAlign = TextAlign.Center, modifier = Modifier.padding(24.dp))

@Composable
private fun ColumnScope.Day(item: DayItem, day: DayPower, key: String) {
    val texts = textsOf(item)
    var selected by rememberSaveable(key) { mutableStateOf<Int?>(null) }
    val clock = homeTimeFormat("HHmm")

    @Composable
    fun power(watts: Int): String {
        val direction = if (watts < 0) texts.negative ?: texts.positive else texts.positive
        // Nothing flows at zero, so it has no direction either.
        return stringResource(if (watts == 0) R.string.day_moment else direction.moment, formatWatts(watts))
    }

    Totals(texts, day.positiveWh, day.negativeWh, atLeast = day.missingMinutes > 0)
    val moment = selected?.takeIf { it in day.watts.indices }
    Touched(moment, day.watts.size, moment?.let { step -> "${clock.format(day.timeOf(step))} · ${day.watts[step]?.let { power(it) } ?: stringResource(R.string.day_moment_unknown)}" })

    val highest = day.watts.indices.filter { day.watts[it] != null }.maxBy { abs(day.watts[it]!!) }
    DayChart(
        day, LocalEmsColors.current.of(item), selected, onSelect = { selected = it },
        description = stringResource(R.string.day_chart, power(day.watts[highest]!!), clock.format(day.timeOf(highest))),
        modifier = Modifier.weight(1f),
    )
}

@Composable
private fun ColumnScope.Energy(item: DayItem, period: HistoryPeriod, bars: List<ItemEnergy>, key: String) {
    val texts = textsOf(item)
    var selected by rememberSaveable(key) { mutableStateOf<Int?>(null) }
    val date = barFormat(period)

    Totals(texts, bars.total { it.positiveWh }, bars.total { it.negativeWh }, atLeast = bars.any { it.missingMinutes > 0 })
    val touched = selected?.takeIf { it in bars.indices }
    Touched(touched, bars.size, touched?.let { bars[it] }?.let { bar ->
        val amounts = listOfNotNull(bar.positiveWh?.let { it to texts.positive }, bar.negativeWh?.let { wh -> texts.negative?.let { wh to it } })
        val amount = if (amounts.isEmpty()) stringResource(R.string.day_moment_unknown)
            else amounts.map { (wh, direction) -> if (texts.negative == null) formatEnergy(wh) else "${formatEnergy(wh)} ${stringResource(direction.total)}" }.joinToString(", ")
        "${date.format(bar.from)} · $amount"
    })

    val highest = bars.filter { it.positiveWh != null }.maxBy { it.positiveWh!! }
    EnergyChart(
        period, bars, LocalEmsColors.current.of(item), touched, onSelect = { selected = it },
        description = stringResource(if (period == HistoryPeriod.YEAR) R.string.energy_chart_months else R.string.energy_chart_days, formatEnergy(highest.positiveWh!!), date.format(highest.from)),
        modifier = Modifier.weight(1f),
    )
}

/** How one bar is called: a day, or a month of a year. */
@Composable
private fun barFormat(period: HistoryPeriod) = when (period) {
    HistoryPeriod.DAY, HistoryPeriod.WEEK, HistoryPeriod.MONTH -> homeTimeFormat("dMMM")
    HistoryPeriod.YEAR -> homeDateFormat("LLLL")
}

@Composable
private fun Totals(texts: ItemTexts, positiveWh: Int?, negativeWh: Int?, atLeast: Boolean) =
    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        val name = stringResource(texts.positive.total)
        Total(positiveWh, if (atLeast) stringResource(R.string.day_at_least, name) else name, alone = texts.negative == null)
        texts.negative?.let { Total(negativeWh, stringResource(it.total), alone = false) }
    }

/** What was touched in the chart below, [step] of [steps]. Its room is always there, so that nothing jumps. */
@Composable
private fun Touched(step: Int?, steps: Int, text: String?) =
    Box(Modifier.fillMaxWidth().heightIn(min = 34.dp), Alignment.Center) {
        if (step != null && text != null) Surface(
            // Above what was touched, as far as the sides allow.
            Modifier.align(BiasAlignment(2f * step / steps - 1, 0f)),
            shape = MaterialTheme.shapes.small, color = MaterialTheme.colorScheme.onSurface, contentColor = MaterialTheme.colorScheme.surface,
        ) { Text(text, style = MaterialTheme.typography.bodyMedium, modifier = Modifier.padding(horizontal = 12.dp, vertical = 6.dp)) }
    }

@Composable
private fun RowScope.Total(wh: Int?, name: String, alone: Boolean) =
    Column(Modifier.weight(1f).semantics(mergeDescendants = true) {}, horizontalAlignment = Alignment.CenterHorizontally) {
        Text(formatEnergy(wh ?: 0), style = if (alone) MaterialTheme.typography.displaySmall else MaterialTheme.typography.headlineSmall, textAlign = TextAlign.Center)
        Text(name, style = MaterialTheme.typography.bodyMedium, color = LocalEmsColors.current.quiet, textAlign = TextAlign.Center)
    }

/** At most two things worth knowing of a day: a value, and what it is. */
@Composable
private fun factsOf(item: DayItem, day: DayPower): List<Pair<String, String>> {
    val clock = homeTimeFormat("HHmm")
    val texts = textsOf(item)
    fun at(step: Int): String = clock.format(day.timeOf(step))

    @Composable
    fun power(step: Int?, @StringRes name: Int): Pair<String, String>? = step?.let { formatWatts(day.watts[it]) to stringResource(name, at(it)) }

    return listOfNotNull(
        power(day.highest(), texts.positive.highest),
        when (item) {
            DayItem.GRID, DayItem.BATTERY -> texts.negative?.let { power(day.highest(below = true), it.highest) }
            DayItem.HOUSE -> power(day.lowest(), R.string.day_lowest)
            DayItem.SOLAR -> day.active()?.let { stringResource(R.string.day_from_to, at(it.first), at(it.last)) to stringResource(R.string.day_sun) }
            DayItem.CHARGER, DayItem.HEAT_PUMP -> day.activeMinutes().takeIf { it > 0 }?.let { stringResource(R.string.day_duration, it / 60, it % 60) to stringResource(R.string.day_in_use) }
        },
    )
}

/** The same of a longer period: the day or month with the most, and the average, or the most both ways. */
@Composable
private fun factsOf(state: HistoryState, bars: List<ItemEnergy>): List<Pair<String, String>> {
    val date = barFormat(state.period)
    val texts = textsOf(state.item)

    @Composable
    fun most(direction: Direction, wh: (ItemEnergy) -> Int?): Pair<String, String>? = bars.filter { (wh(it) ?: 0) > 0 }.maxByOrNull { wh(it)!! }
        ?.let { formatEnergy(wh(it)!!) to stringResource(direction.most, date.format(it.from)) }

    return listOfNotNull(
        most(texts.positive) { it.positiveWh },
        if (texts.negative != null) most(texts.negative) { it.negativeWh }
        else bars.averageOver(state.period, state.today)?.let { formatEnergy(it) to stringResource(if (state.period == HistoryPeriod.YEAR) R.string.energy_average_month else R.string.energy_average_day) },
    )
}

@Composable
private fun Facts(facts: List<Pair<String, String>>) {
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
