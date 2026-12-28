package io.konektis.ems.ui.history

import io.konektis.ems.data.model.HistoryPeriod
import java.time.DayOfWeek
import java.time.LocalDate
import java.time.temporal.TemporalAdjusters.previousOrSame

/** The first day of the period around [date]. As the server's own HistoryPeriod. */
fun HistoryPeriod.startOf(date: LocalDate): LocalDate = when (this) {
    HistoryPeriod.DAY -> date
    HistoryPeriod.WEEK -> date.with(previousOrSame(DayOfWeek.MONDAY))
    HistoryPeriod.MONTH -> date.withDayOfMonth(1)
    HistoryPeriod.YEAR -> date.withDayOfYear(1)
}

/** The first day of the period [by] further, or back below zero. */
fun HistoryPeriod.move(date: LocalDate, by: Long): LocalDate = startOf(date).let {
    when (this) {
        HistoryPeriod.DAY -> it.plusDays(by)
        HistoryPeriod.WEEK -> it.plusWeeks(by)
        HistoryPeriod.MONTH -> it.plusMonths(by)
        HistoryPeriod.YEAR -> it.plusYears(by)
    }
}
