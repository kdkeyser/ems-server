package io.konektis.ems.ui.history

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.layout
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.drawText
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.unit.dp
import io.konektis.ems.ui.theme.LocalEmsColors
import kotlin.math.roundToInt

private const val MOST_LINES = 5

/** Lower than this it can't be read well. */
private val LOWEST_CHART = 170.dp

/** The values a chart goes from and to, with a line at every [step]. */
data class Scale(val lowest: Int, val highest: Int, val step: Int) {
    /** Zero is always among them. */
    val lines: List<Int> get() = (lowest / step..highest / step).map { it * step }
}

/** Just around the values and zero, so that they fill the chart, with a few lines at round numbers. For watts and for watt-hours. */
fun scaleOf(values: List<Int?>): Scale {
    val known = values.filterNotNull()
    val lowest = minOf(known.minOrNull() ?: 0, 0)
    // At least 100 from low to high: the noise of a day of nothing is no mountain.
    val highest = maxOf(known.maxOrNull() ?: 0, 0, lowest + 100)
    val steps = generateSequence(10) { it * 10 }.flatMap { sequenceOf(it, 2 * it, 5 * it) }.dropWhile { it < 50 }
    return steps.map { Scale(lowest, highest, it) }.first { it.lines.size <= MOST_LINES }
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

/** The [step] that was touched, and what to say about it. */
class Touched(val step: Int, val text: String)

/** What the charts have in common: the values at the left, the time below, and a touch that selects a step. */
@Composable
fun ChartFrame(
    steps: Int, scale: Scale, valueLabel: (Int) -> String, times: List<TimeLabel>, touched: Touched?, onSelect: (Int) -> Unit,
    description: String, modifier: Modifier = Modifier, draw: DrawScope.(Plot) -> Unit,
) {
    val measurer = rememberTextMeasurer()
    val ink = LocalEmsColors.current.quiet
    val grid = MaterialTheme.colorScheme.outlineVariant
    val style = MaterialTheme.typography.labelMedium.copy(color = ink)

    val valueLabels = scale.lines.map { measurer.measure(valueLabel(it), style, maxLines = 1) }
    val timeLabels = times.map { it to measurer.measure(it.text, style, maxLines = 1) }
    val left = valueLabels.maxOf { it.size.width } + 16
    val select by rememberUpdatedState { x: Float, width: Int ->
        onSelect(((x - left) / (width - left) * steps).toInt().coerceIn(0, steps - 1))
    }

    Box(modifier.fillMaxWidth().heightIn(min = LOWEST_CHART)) {
        Canvas(
            Modifier.matchParentSize().testTag("chart").semantics { contentDescription = description }
                .pointerInput(Unit) { detectTapGestures { select(it.x, size.width) } }
                // Only sideways: up and down scrolls the screen.
                .pointerInput(Unit) { detectHorizontalDragGestures { change, _ -> select(change.position.x, size.width) } },
        ) {
            val labelHeight = valueLabels.first().size.height.toFloat()
            val area = Rect(left.toFloat(), labelHeight / 2, size.width, size.height - labelHeight - 6.dp.toPx())
            val plot = Plot(area, steps, scale.lowest, scale.highest)

            for ((value, label) in scale.lines.zip(valueLabels)) {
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
        if (touched != null) Text(
            touched.text, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.surface,
            // Only drawn, so that a finger on it still touches the chart.
            modifier = Modifier.beside(left, touched.step, steps).clip(MaterialTheme.shapes.small)
                .background(MaterialTheme.colorScheme.onSurface).padding(horizontal = 10.dp, vertical = 6.dp),
        )
    }
}

/** At the right of [step], or at the left where there is no room, so that it stays in sight itself. [left]: where the chart begins. */
private fun Modifier.beside(left: Int, step: Int, steps: Int) = layout { measurable, constraints ->
    val text = measurable.measure(constraints.copy(minWidth = 0, minHeight = 0))
    val width = if (constraints.hasBoundedWidth) constraints.maxWidth else text.width
    layout(width, text.height) {
        val stepWidth = (width - left) / steps.toFloat()
        val middle = left + (step + 0.5f) * stepWidth
        val gap = stepWidth / 2 + 6.dp.toPx()
        val right = (middle + gap).roundToInt()
        val x = if (right + text.width <= width) right else (middle - gap - text.width).roundToInt()
        text.place(x.coerceIn(0, maxOf(0, width - text.width)), 0)
    }
}
