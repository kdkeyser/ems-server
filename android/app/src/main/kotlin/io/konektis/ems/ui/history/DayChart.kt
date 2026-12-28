package io.konektis.ems.ui.history

import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.unit.dp
import io.konektis.ems.data.model.DayPower
import io.konektis.ems.ui.HOME_ZONE
import io.konektis.ems.ui.components.formatWatts
import io.konektis.ems.ui.homeTimeFormat
import java.time.Instant
import java.time.ZonedDateTime

fun DayPower.timeOf(step: Int): ZonedDateTime = Instant.ofEpochSecond(from + step.toLong() * stepSeconds).atZone(HOME_ZONE)

/** Every sixth hour of the clock at home, with the step that begins then. */
fun timeTicks(day: DayPower): List<Pair<Int, ZonedDateTime>> =
    day.watts.indices.map { it to day.timeOf(it) }.filter { (_, time) -> time.hour % 6 == 0 && time.minute == 0 }

/** The power through the day, above and below zero. A gap means there is no reading. */
@Composable
fun DayChart(day: DayPower, color: Color, touched: Touched?, onSelect: (Int) -> Unit, description: String, modifier: Modifier = Modifier) {
    val clock = homeTimeFormat("HHmm")
    val marker = MaterialTheme.colorScheme.onSurface
    val times = timeTicks(day).map { (step, time) -> TimeLabel(step.toFloat(), clock.format(time), line = true) }
    ChartFrame(day.watts.size, valueTicks(day.watts), ::formatWatts, times, touched, onSelect, description, modifier) { plot ->
        drawPower(day, color, plot.y(0), plot::x, plot::y)
        if (touched != null) {
            val x = plot.x(touched.step)
            drawLine(marker, Offset(x, plot.area.top), Offset(x, plot.area.bottom), 1.dp.toPx())
            day.watts[touched.step]?.let { drawCircle(marker, 4.dp.toPx(), Offset(x, plot.y(it))) }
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
    drawPath(line, color, style = Stroke(2.5.dp.toPx(), cap = StrokeCap.Round, join = StrokeJoin.Round))
}
