package io.konektis.ems.ui.day

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.clipRect
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.drawText
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import io.konektis.ems.data.model.DayPower
import io.konektis.ems.ui.HOME_ZONE
import io.konektis.ems.ui.components.formatWatts
import io.konektis.ems.ui.homeTimeFormat
import io.konektis.ems.ui.theme.LocalEmsColors
import java.time.Instant
import java.time.ZonedDateTime
import kotlin.math.ceil
import kotlin.math.floor

private const val MOST_INTERVALS = 3

/** Round numbers of watts from below the lowest to above the highest value, with zero among them. */
fun powerTicks(watts: List<Int?>): List<Int> {
    val known = watts.filterNotNull()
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

fun DayPower.timeOf(step: Int): ZonedDateTime = Instant.ofEpochSecond(from + step.toLong() * stepSeconds).atZone(HOME_ZONE)

/** Every sixth hour of the clock at home, with the step that begins then. */
fun timeTicks(day: DayPower): List<Pair<Int, ZonedDateTime>> =
    day.watts.indices.map { it to day.timeOf(it) }.filter { (_, time) -> time.hour % 6 == 0 && time.minute == 0 }

/** The power through the day: [above] zero in one color and [below] it in another. A gap means there is no reading. */
@Composable
fun DayChart(day: DayPower, above: Color, below: Color, selected: Int?, onSelect: (Int) -> Unit, description: String, modifier: Modifier = Modifier) {
    val measurer = rememberTextMeasurer()
    val ink = LocalEmsColors.current.idle
    val grid = MaterialTheme.colorScheme.outlineVariant
    val marker = MaterialTheme.colorScheme.onSurface
    val labels = TextStyle(fontSize = 12.sp, color = ink)
    val clock = homeTimeFormat("HHmm")

    val ticks = powerTicks(day.watts)
    val powerLabels = ticks.map { measurer.measure(formatWatts(it), labels, maxLines = 1) }
    val timeLabels = timeTicks(day).map { (step, time) -> step to measurer.measure(clock.format(time), labels, maxLines = 1) }
    val left = powerLabels.maxOf { it.size.width } + 16
    val select by rememberUpdatedState { x: Float, width: Int ->
        onSelect(((x - left) / (width - left) * day.watts.size).toInt().coerceIn(day.watts.indices))
    }

    Canvas(
        modifier.fillMaxWidth().height(260.dp).testTag("chart").semantics { contentDescription = description }
            .pointerInput(Unit) { detectTapGestures { select(it.x, size.width) } }
            // Only sideways: up and down scrolls the screen.
            .pointerInput(Unit) { detectHorizontalDragGestures { change, _ -> select(change.position.x, size.width) } },
    ) {
        val labelHeight = powerLabels.first().size.height.toFloat()
        val plot = Rect(left.toFloat(), labelHeight / 2, size.width, size.height - labelHeight - 6.dp.toPx())
        fun y(watts: Int) = plot.bottom - (watts - ticks.first()) / (ticks.last() - ticks.first()).toFloat() * plot.height
        fun x(step: Int) = plot.left + (step + 0.5f) / day.watts.size * plot.width

        for ((watts, label) in ticks.zip(powerLabels)) {
            drawLine(if (watts == 0) ink else grid, Offset(plot.left, y(watts)), Offset(plot.right, y(watts)), 1.dp.toPx())
            drawText(label, topLeft = Offset(plot.left - 16 / 2 - label.size.width, y(watts) - label.size.height / 2))
        }
        var free = 0f // on a narrow screen with large text, a label without room is left out
        for ((step, label) in timeLabels) {
            val at = plot.left + step.toFloat() / day.watts.size * plot.width
            val start = (at - label.size.width / 2).coerceIn(0f, maxOf(0f, size.width - label.size.width))
            drawLine(grid, Offset(at, plot.top), Offset(at, plot.bottom), 1.dp.toPx())
            if (start < free) continue
            drawText(label, topLeft = Offset(start, size.height - label.size.height))
            free = start + label.size.width + 8.dp.toPx()
        }

        clipRect(bottom = y(0)) { drawPower(day, above, y(0), ::x, ::y) }
        clipRect(top = y(0)) { drawPower(day, below, y(0), ::x, ::y) }

        if (selected != null) {
            drawLine(marker, Offset(x(selected), plot.top), Offset(x(selected), plot.bottom), 1.dp.toPx())
            day.watts[selected]?.let { drawCircle(marker, 4.dp.toPx(), Offset(x(selected), y(it))) }
        }
    }
}

/** A line with the space between it and zero filled, for each part of the day that has readings. */
private fun DrawScope.drawPower(day: DayPower, color: Color, zero: Float, x: (Int) -> Float, y: (Int) -> Float) {
    val line = Path()
    val area = Path()
    var last: Int? = null
    fun close() = last?.let { area.lineTo(x(it), zero); area.close() }
    day.watts.forEachIndexed { step, watts ->
        if (watts == null) {
            close()
            last = null
            return@forEachIndexed
        }
        val at = Offset(x(step), y(watts))
        if (last == null) {
            line.moveTo(at.x, at.y)
            area.moveTo(at.x, zero)
        }
        // Also for a single reading, which a line to itself draws as a dot.
        line.lineTo(at.x, at.y)
        area.lineTo(at.x, at.y)
        last = step
    }
    close()
    drawPath(area, color.copy(alpha = 0.25f))
    drawPath(line, color, style = Stroke(2.dp.toPx(), cap = StrokeCap.Round, join = StrokeJoin.Round))
}
