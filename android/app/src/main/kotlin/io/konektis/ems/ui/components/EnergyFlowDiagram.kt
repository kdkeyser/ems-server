package io.konektis.ems.ui.components

import androidx.annotation.StringRes
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.State
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import io.konektis.ems.R
import io.konektis.ems.data.model.ChargerChange
import io.konektis.ems.data.model.DayItem
import io.konektis.ems.data.model.DeviceCategory
import io.konektis.ems.data.model.DeviceHealth
import io.konektis.ems.data.model.StatusState
import io.konektis.ems.ui.theme.LocalEmsColors

// The house is in the middle, with solar above it, the grid and the battery next to it, and what it feeds below.
private val SOLAR_Y = 38.dp
private val ROW_Y = 164.dp
private val BELOW_Y = 292.dp
private val HEIGHT = 382.dp

/** Smaller where the lines between them would otherwise have no room. */
private class Sizes(val circle: Dp, val house: Dp)
private val NORMAL = Sizes(circle = 64.dp, house = 96.dp)
private val NARROW = Sizes(circle = 54.dp, house = 80.dp)
private val NARROW_BELOW = 310.dp

/** From the side of the drawing to the middle of the circles next to the house. */
private val FROM_SIDE = 54.dp
/** A circle with its text below it, which together can be tapped. Those next to the house reach a little outside the drawing. */
private val NODE_WIDTH = 116.dp
/** From the edge of a circle to the line that comes to it. */
private val GAP = 5.dp
private val BEND = 20.dp
private val LINE = 4.dp
private val DOTS_APART = 12.dp
/** Larger text wouldn't fit around the circles. The same numbers are on the System screen, in any size. */
private const val LARGEST_FONT_SCALE = 1.2f

/** One circle of the drawing: all devices of a [category] together. [words] say what they do now, for who can't see the icon. */
private class Node(val category: DeviceCategory, val item: DayItem, val name: String, val watts: Int?, @StringRes val words: Int)

private fun wordsFor(watts: Int?, @StringRes positive: Int, @StringRes negative: Int = positive, @StringRes zero: Int = R.string.flow_idle): Int =
    if (watts == null || watts == 0) zero else if (watts > 0) positive else negative

private fun carWords(state: StatusState): Int = when (state.chargerChange) {
    ChargerChange.STARTING -> R.string.flow_starting
    ChargerChange.STOPPING -> R.string.flow_stopping
    null -> when (carIcon(state.chargerConnection, state.chargerW)) {
        CarIcon.NO_CAR -> R.string.flow_not_connected
        CarIcon.CONNECTED -> R.string.flow_not_charging
        CarIcon.CHARGING -> R.string.flow_charging
    }
}

/**
 * Where power comes from and goes to right now, with one circle for each kind of device the house has. The
 * house's own number is everything it uses, car and heat pump included. Green brings power and red uses it. Dots
 * move the way it goes, unless the readings are old ([live] is false). A tap on anything calls [onOpen].
 */
@Composable
fun EnergyFlowDiagram(state: StatusState, live: Boolean, onOpen: (DayItem) -> Unit, modifier: Modifier = Modifier) {
    val ems = LocalEmsColors.current
    val nodes = listOf(
        Node(DeviceCategory.SOLAR, DayItem.SOLAR, stringResource(R.string.flow_solar), state.totalSolarW,
            wordsFor(state.totalSolarW, R.string.flow_producing, zero = R.string.flow_not_producing)),
        Node(DeviceCategory.GRID, DayItem.GRID, stringResource(R.string.flow_grid), state.gridW,
            wordsFor(state.gridW, R.string.flow_importing, R.string.flow_exporting)),
        Node(DeviceCategory.BATTERY, DayItem.BATTERY, stringResource(R.string.flow_battery), state.batteryW,
            wordsFor(state.batteryW, R.string.flow_charging, R.string.flow_supplying)),
        Node(DeviceCategory.CHARGER, DayItem.CHARGER, stringResource(R.string.flow_charger), state.chargerW, carWords(state)),
        Node(DeviceCategory.HEAT_PUMP, DayItem.HEAT_PUMP, stringResource(R.string.flow_heatpump), state.heatpumpW,
            if (state.storingHeat) R.string.flow_storing_heat else wordsFor(state.heatpumpW, R.string.flow_in_use)),
    ).filter { node -> state.devices.any { it.category == node.category } }

    val density = LocalDensity.current
    CompositionLocalProvider(LocalDensity provides Density(density.density, density.fontScale.coerceAtMost(LARGEST_FONT_SCALE))) {
        BoxWithConstraints(modifier.widthIn(max = 420.dp).fillMaxWidth().height(HEIGHT)) {
            val width = maxWidth
            val middle = width / 2
            val sizes = if (width < NARROW_BELOW) NARROW else NORMAL
            val belowWidth = minOf(width / 2, 140.dp)
            fun centerX(item: DayItem): Dp = when (item) {
                DayItem.SOLAR, DayItem.HOUSE -> middle
                DayItem.GRID -> FROM_SIDE
                DayItem.BATTERY -> width - FROM_SIDE
                DayItem.CHARGER -> maxOf(width * 0.26f, belowWidth / 2)
                DayItem.HEAT_PUMP -> minOf(width * 0.74f, width - belowWidth / 2)
            }

            val moved = if (live) movingDots() else remember { mutableFloatStateOf(0f) }
            Canvas(Modifier.matchParentSize()) {
                for (node in nodes) {
                    val direction = flowFromHouse(node.category, node.watts)
                    drawFlow(line(node.item, centerX(node.item), middle, sizes), ems.of(powerSign(node.category, node.watts)), direction, moved.value)
                }
            }

            House(formatWatts(houseLoadW(state)), Modifier.offset(x = middle - sizes.house / 2, y = ROW_Y - sizes.house / 2).size(sizes.house)) { onOpen(DayItem.HOUSE) }

            for (node in nodes) {
                val devices = state.devices.filter { it.category == node.category }
                val offline = devices.filter { it.health is DeviceHealth.Offline }
                val words = stringResource(node.words)
                val open = Modifier.clip(RoundedCornerShape(24.dp)).clickable { onOpen(node.item) }.semantics { if (offline.isEmpty()) stateDescription = words }
                val sign = powerSign(node.category, node.watts)
                val texts = @Composable { align: TextAlign ->
                    if (offline.size == devices.size) {
                        Text(stringResource(R.string.status_offline), color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.titleSmall)
                        Explains(node.name, align)
                    } else {
                        Text(formatWatts(node.watts), color = ems.of(sign), style = MaterialTheme.typography.titleMedium, maxLines = 1)
                        Explains(node.name, align)
                        // Only inverters come in numbers, and there is room next to theirs.
                        if (offline.isNotEmpty()) Text(
                            stringResource(R.string.flow_offline, offline.joinToString { it.name }), color = MaterialTheme.colorScheme.error,
                            style = MaterialTheme.typography.bodySmall, maxLines = 3, overflow = TextOverflow.Ellipsis,
                        )
                    }
                }
                val x = centerX(node.item)
                when (node.item) {
                    DayItem.SOLAR -> Row(
                        Modifier.offset(x = x - sizes.circle / 2, y = SOLAR_Y - sizes.circle / 2).widthIn(max = width - x + sizes.circle / 2).then(open).padding(end = 8.dp),
                        horizontalArrangement = Arrangement.spacedBy(10.dp), verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Ring(sizes.circle, sign, width = 3.dp) { NodeIcon(node.item, state, sizes.circle, live) }
                        Column { texts(TextAlign.Start) }
                    }
                    DayItem.GRID, DayItem.BATTERY, DayItem.HOUSE, DayItem.CHARGER, DayItem.HEAT_PUMP -> {
                        val nextToHouse = node.item == DayItem.GRID || node.item == DayItem.BATTERY
                        val nodeWidth = if (nextToHouse) NODE_WIDTH else belowWidth
                        Column(
                            Modifier.offset(x = x - nodeWidth / 2, y = (if (nextToHouse) ROW_Y else BELOW_Y) - sizes.circle / 2).width(nodeWidth).then(open),
                            horizontalAlignment = Alignment.CenterHorizontally,
                        ) {
                            Ring(sizes.circle, sign, width = 3.dp) { NodeIcon(node.item, state, sizes.circle, live) }
                            Column(Modifier.padding(vertical = 4.dp), horizontalAlignment = Alignment.CenterHorizontally) { texts(TextAlign.Center) }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun Explains(text: String, align: TextAlign) =
    Text(text, color = LocalEmsColors.current.quiet, style = MaterialTheme.typography.bodySmall, textAlign = align)

@Composable
private fun House(power: String, modifier: Modifier, onClick: () -> Unit) {
    val name = stringResource(R.string.flow_home)
    Surface(
        onClick, modifier.semantics { contentDescription = name },
        // Not green or red: those tell what a device does.
        shape = RoundedCornerShape(32.dp), color = MaterialTheme.colorScheme.onSurface, contentColor = MaterialTheme.colorScheme.surface,
    ) {
        Column(horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(2.dp, Alignment.CenterVertically)) {
            Icon(EmsIcons.House, contentDescription = null, modifier = Modifier.size(30.dp))
            Text(power, style = MaterialTheme.typography.titleMedium, maxLines = 1)
        }
    }
}

/** From 0 to 1 and again. Stands still on a phone that is set to show no animations. */
@Composable
private fun movingDots(): State<Float> =
    rememberInfiniteTransition(label = "flow").animateFloat(0f, 1f, infiniteRepeatable(tween(600, easing = LinearEasing)), label = "dots")

/** From the house to the circle of [item]. Those below leave the house next to each other and turn outward. */
private fun DrawScope.line(item: DayItem, x: Dp, middle: Dp, sizes: Sizes): Path = Path().apply {
    fun move(x: Dp, y: Dp) = moveTo(x.toPx(), y.toPx())
    fun line(x: Dp, y: Dp) = lineTo(x.toPx(), y.toPx())
    val half = sizes.house / 2
    val end = sizes.circle / 2 + GAP
    fun below(side: Int) {
        val from = middle + 13.dp * side
        move(from, ROW_Y + half)
        line(from, BELOW_Y - BEND)
        quadraticTo(from.toPx(), BELOW_Y.toPx(), (from + BEND * side).toPx(), BELOW_Y.toPx())
        line(x - end * side, BELOW_Y)
    }
    when (item) {
        DayItem.SOLAR -> { move(middle, ROW_Y - half); line(middle, SOLAR_Y + end) }
        DayItem.GRID -> { move(middle - half, ROW_Y); line(x + end, ROW_Y) }
        DayItem.BATTERY -> { move(middle + half, ROW_Y); line(x - end, ROW_Y) }
        DayItem.CHARGER -> below(-1)
        DayItem.HEAT_PUMP -> below(1)
        DayItem.HOUSE -> {}
    }
}

/** A pale line, with dots on it while there is power. [moved]: how far they are on their way to the place of the next one. */
private fun DrawScope.drawFlow(line: Path, color: Color, direction: FlowDirection, moved: Float) {
    val apart = DOTS_APART.toPx()
    val phase = if (direction == FlowDirection.FORWARD) apart * (1 - moved) else apart * moved
    drawPath(line, color.copy(alpha = 0.35f), style = Stroke(LINE.toPx(), cap = StrokeCap.Round))
    if (direction != FlowDirection.NONE) drawPath(line, color, style = Stroke(LINE.toPx(), cap = StrokeCap.Round, pathEffect = PathEffect.dashPathEffect(floatArrayOf(0.1f, apart - 0.1f), phase)))
}
