package io.konektis.ems.ui.history

import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp
import io.konektis.ems.data.model.HistoryPeriod
import io.konektis.ems.data.model.ItemEnergy
import io.konektis.ems.ui.components.formatEnergyAxis
import io.konektis.ems.ui.homeDateFormat
import java.time.LocalDate
import kotlin.math.abs

val ItemEnergy.from: LocalDate get() = LocalDate.parse(date)

/** One bar for each day or month: up what came in or was used, down what was exported or discharged. */
@Composable
fun EnergyChart(period: HistoryPeriod, bars: List<ItemEnergy>, color: Color, touched: Touched?, onSelect: (Int) -> Unit, description: String, modifier: Modifier = Modifier) {
    val name = homeDateFormat(if (period == HistoryPeriod.WEEK) "EEE" else "LLLLL")
    val times = bars.mapIndexedNotNull { i, bar ->
        val text = when (period) {
            HistoryPeriod.DAY, HistoryPeriod.WEEK, HistoryPeriod.YEAR -> name.format(bar.from)
            HistoryPeriod.MONTH -> if (i % 7 == 0) "${i + 1}" else return@mapIndexedNotNull null
        }
        TimeLabel(i + 0.5f, text, line = false)
    }
    val ticks = valueTicks(bars.map { it.positiveWh } + bars.map { bar -> bar.negativeWh?.let { -it } })
    ChartFrame(bars.size, ticks, { formatEnergyAxis(it, step = ticks[1] - ticks[0]) }, times, touched, onSelect, description, modifier) { plot ->
        val width = minOf(plot.stepWidth * 0.7f, 28.dp.toPx())
        bars.forEachIndexed { i, bar ->
            // The others step back, so that it is clear which one the numbers are of.
            val alpha = if (touched == null || touched.step == i) 1f else 0.4f
            for ((value, strength) in listOf(bar.positiveWh to 1f, bar.negativeWh?.let { -it } to 0.55f)) {
                if (value == null || value == 0) continue
                val top = minOf(plot.y(value), plot.y(0))
                drawRect(color.copy(alpha = alpha * strength), Offset(plot.x(i) - width / 2, top), Size(width, abs(plot.y(value) - plot.y(0))))
            }
        }
    }
}
