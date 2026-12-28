package io.konektis.ems.ui.history

import io.konektis.ems.data.model.HistoryPeriod
import io.konektis.ems.data.model.ItemEnergy
import java.time.LocalDate

/** Null when none of them is known. */
fun List<ItemEnergy>.total(wh: (ItemEnergy) -> Int?): Int? = mapNotNull(wh).takeIf { it.isNotEmpty() }?.sum()

/** Per day, or per month of a year. Without the one that isn't over yet, and only when there are several. */
fun List<ItemEnergy>.averageOver(period: HistoryPeriod, today: LocalDate): Int? {
    val current = (if (period == HistoryPeriod.YEAR) HistoryPeriod.MONTH else HistoryPeriod.DAY).startOf(today)
    return filter { it.from != current }.mapNotNull { it.positiveWh }.takeIf { it.size > 1 }?.average()?.toInt()
}
