package io.konektis.ems.ui.day

import androidx.annotation.StringRes
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowLeft
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowRight
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import io.konektis.ems.R
import io.konektis.ems.data.model.DayItem
import io.konektis.ems.data.model.DayPower
import io.konektis.ems.ui.components.PowerSign
import io.konektis.ems.ui.components.formatEnergy
import io.konektis.ems.ui.components.formatWatts
import io.konektis.ems.ui.components.powerSign
import io.konektis.ems.ui.homeTimeFormat
import io.konektis.ems.ui.theme.LocalEmsColors
import io.konektis.ems.ui.theme.powerColor
import kotlin.math.abs

/** What power above or below zero is called: the total of the day, and the power at one moment. */
private class Direction(@StringRes val total: Int, @StringRes val moment: Int)

/** [negative] only where power goes both ways. */
private class ItemTexts(@StringRes val title: Int, val positive: Direction, val negative: Direction? = null)

private fun textsOf(item: DayItem): ItemTexts {
    val used = Direction(R.string.day_used, R.string.day_moment)
    return when (item) {
        DayItem.SOLAR -> ItemTexts(R.string.flow_solar, Direction(R.string.day_produced, R.string.day_moment))
        DayItem.GRID -> ItemTexts(R.string.day_grid, Direction(R.string.day_imported, R.string.day_importing), Direction(R.string.day_exported, R.string.day_exporting))
        DayItem.BATTERY -> ItemTexts(R.string.flow_battery, Direction(R.string.day_charged, R.string.day_charging), Direction(R.string.day_discharged, R.string.day_discharging))
        DayItem.HOUSE -> ItemTexts(R.string.flow_home, used)
        DayItem.CHARGER -> ItemTexts(R.string.flow_charger, used)
        DayItem.HEAT_PUMP -> ItemTexts(R.string.flow_heatpump, used)
    }
}

/** What one box of the Overview did during a day. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun DayScreen(item: DayItem, state: DayState, onEarlier: () -> Unit, onLater: () -> Unit, onTryAgain: () -> Unit, onBack: () -> Unit) {
    val texts = textsOf(item)
    Column(Modifier.fillMaxSize()) {
        TopAppBar(
            title = { Text(stringResource(texts.title)) },
            navigationIcon = {
                IconButton(onClick = onBack) { Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = stringResource(R.string.action_back)) }
            },
        )
        Column(
            Modifier.fillMaxSize().verticalScroll(rememberScrollState()).navigationBarsPadding().padding(horizontal = 12.dp, vertical = 8.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                IconButton(onClick = onEarlier) { Icon(Icons.AutoMirrored.Filled.KeyboardArrowLeft, contentDescription = stringResource(R.string.day_earlier)) }
                Text(
                    if (state.isToday) stringResource(R.string.day_today, homeTimeFormat("dMMMM").format(state.date)) else homeTimeFormat("EEEEdMMMM").format(state.date),
                    textAlign = TextAlign.Center, modifier = Modifier.weight(1f),
                )
                IconButton(onClick = onLater, enabled = !state.isToday) { Icon(Icons.AutoMirrored.Filled.KeyboardArrowRight, contentDescription = stringResource(R.string.day_later)) }
            }
            when (val view = state.view) {
                is DayView.Shown -> Day(item, texts, view.day, key = state.date.toString())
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
}

@Composable
private fun Message(@StringRes text: Int) = Text(stringResource(text), textAlign = TextAlign.Center, modifier = Modifier.padding(24.dp))

@Composable
private fun Day(item: DayItem, texts: ItemTexts, day: DayPower, key: String) {
    if (day.watts.all { it == null }) return Message(R.string.day_no_readings)
    val above = powerColor(powerSign(1, positiveIsConsumption = item != DayItem.SOLAR))
    val below = powerColor(PowerSign.PRODUCING)
    var selected by rememberSaveable(key) { mutableStateOf<Int?>(null) }
    val clock = homeTimeFormat("HHmm")

    @Composable
    fun power(watts: Int): String {
        val direction = if (watts < 0) texts.negative ?: texts.positive else texts.positive
        // Nothing flows at zero, so it has no direction either.
        return stringResource(if (watts == 0) R.string.day_moment else direction.moment, formatWatts(watts))
    }

    Column(horizontalAlignment = Alignment.CenterHorizontally) {
        val total = stringResource(texts.positive.total, formatEnergy(day.positiveWh ?: 0))
        Total(if (day.missingMinutes > 0) stringResource(R.string.day_at_least, total) else total, above)
        texts.negative?.let { Total(stringResource(it.total, formatEnergy(day.negativeWh ?: 0)), below) }
    }

    val highest = day.watts.indices.filter { day.watts[it] != null }.maxBy { abs(day.watts[it]!!) }
    DayChart(
        day, above, below, selected, onSelect = { selected = it },
        description = stringResource(R.string.day_chart, power(day.watts[highest]!!), clock.format(day.timeOf(highest))),
    )
    val moment = selected?.takeIf { it in day.watts.indices }
    Text(
        if (moment == null) stringResource(R.string.day_touch)
        else "${clock.format(day.timeOf(moment))} · ${day.watts[moment]?.let { power(it) } ?: stringResource(R.string.day_moment_unknown)}",
        fontSize = 16.sp, textAlign = TextAlign.Center,
        color = if (moment == null) LocalEmsColors.current.idle else LocalEmsColors.current.onTile,
    )
}

@Composable
private fun Total(text: String, color: androidx.compose.ui.graphics.Color) =
    Text(text, color = color, fontSize = 22.sp, lineHeight = 28.sp, fontWeight = FontWeight.SemiBold, textAlign = TextAlign.Center)
