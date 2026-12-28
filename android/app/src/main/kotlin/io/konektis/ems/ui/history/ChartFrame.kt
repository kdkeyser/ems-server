package io.konektis.ems.ui.history

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.drawText
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.unit.dp
import io.konektis.ems.ui.theme.LocalEmsColors
import kotlin.math.ceil
import kotlin.math.floor

private const val MOST_INTERVALS = 3

/** Lower than this it can't be read well. */
private val LOWEST_CHART = 170.dp

/** Round numbers from below the lowest to above the highest value, with zero among them. For watts and for watt-hours. */
fun valueTicks(values: List<Int?>): List<Int> {
    val known = values.filterNotNull()
    val min = minOf(known.minOrNull() ?: 0, 0)
    val max = maxOf(known.maxOrNull() ?: 0, 0).let { if (it == 0 && min == 0) 100 else it }
    val steps = generateSequence(10) { it * 10 }.flatMap { sequenceOf(it, 2 * it, 5 * it) }.dropWhile { it < 50 }
    for (step in steps) {
        val low = floor(min / step.toDouble()).toInt()
        val high = ceil(max / step.toDouble()).toInt()
        if (high - low <= MOST_INTERVALS) return (low..high).map { it * step }
    }
    error("steps never end")
}

/** Where things are in a chart of [steps] next to each other. */
class Plot(val area: Rect, private val steps: Int, private val lowest: Int, private val highest: Int) {
    val stepWidth: Float get() = area.width / steps
    /** The middle of [step]. */
    fun x(step: Int): Float = area.left + (step + 0.5f) * stepWidth
    fun y(value: Int): Float = area.bottom - (value - lowest) / (highest - lowest).toFloat() * area.height
}

/** A label below the chart, at [position] in steps from the left. With a [line], it marks a moment. */
class TimeLabel(val position: Float, val text: String, val line: Boolean)

/** What the charts have in common: the values at the left, the time below, and a touch that selects a step. */
@Composable
fun ChartFrame(
    steps: Int, ticks: List<Int>, tickLabel: (Int) -> String, times: List<TimeLabel>, onSelect: (Int) -> Unit,
    description: String, modifier: Modifier = Modifier, draw: DrawScope.(Plot) -> Unit,
) {
    val measurer = rememberTextMeasurer()
    val ink = LocalEmsColors.current.quiet
    val grid = MaterialTheme.colorScheme.outlineVariant
    val style = MaterialTheme.typography.labelMedium.copy(color = ink)

    val tickLabels = ticks.map { measurer.measure(tickLabel(it), style, maxLines = 1) }
    val timeLabels = times.map { it to measurer.measure(it.text, style, maxLines = 1) }
    val left = tickLabels.maxOf { it.size.width } + 16
    val select by rememberUpdatedState { x: Float, width: Int ->
        onSelect(((x - left) / (width - left) * steps).toInt().coerceIn(0, steps - 1))
    }

    Canvas(
        modifier.fillMaxWidth().heightIn(min = LOWEST_CHART).testTag("chart").semantics { contentDescription = description }
            .pointerInput(Unit) { detectTapGestures { select(it.x, size.width) } }
            // Only sideways: up and down scrolls the screen.
            .pointerInput(Unit) { detectHorizontalDragGestures { change, _ -> select(change.position.x, size.width) } },
    ) {
        val labelHeight = tickLabels.first().size.height.toFloat()
        val area = Rect(left.toFloat(), labelHeight / 2, size.width, size.height - labelHeight - 6.dp.toPx())
        val plot = Plot(area, steps, ticks.first(), ticks.last())

        for ((value, label) in ticks.zip(tickLabels)) {
            drawLine(if (value == 0) ink else grid, Offset(area.left, plot.y(value)), Offset(area.right, plot.y(value)), 1.dp.toPx())
            drawText(label, topLeft = Offset(area.left - 16 / 2 - label.size.width, plot.y(value) - label.size.height / 2))
        }
        var free = 0f // on a narrow screen with large text, a label without room is left out
        for ((time, label) in timeLabels) {
            val at = area.left + time.position * plot.stepWidth
            val start = (at - label.size.width / 2).coerceIn(0f, maxOf(0f, size.width - label.size.width))
            if (time.line) drawLine(grid, Offset(at, area.top), Offset(at, area.bottom), 1.dp.toPx())
            if (start < free) continue
            drawText(label, topLeft = Offset(start, size.height - label.size.height))
            free = start + label.size.width + 4.dp.toPx()
        }
        draw(plot)
    }
}
