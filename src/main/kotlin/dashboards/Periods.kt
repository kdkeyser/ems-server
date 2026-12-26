package io.konektis.dashboards

import io.konektis.history.HOME_ZONE
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import java.time.DayOfWeek
import java.time.Instant
import java.time.LocalDate
import java.time.temporal.TemporalAdjusters.previousOrSame

@Serializable
enum class Range {
    @SerialName("today") TODAY,
    @SerialName("yesterday") YESTERDAY,
    @SerialName("last_24_hours") LAST_24_HOURS,
    /** These count today, or this month, as the last one. */
    @SerialName("last_7_days") LAST_7_DAYS,
    @SerialName("last_30_days") LAST_30_DAYS,
    @SerialName("last_12_months") LAST_12_MONTHS,
    @SerialName("this_week") THIS_WEEK,
    @SerialName("this_month") THIS_MONTH,
    @SerialName("this_year") THIS_YEAR,
}

@Serializable
enum class Step(internal val seconds: Long? = null) {
    @SerialName("auto") AUTO,
    @SerialName("one_minute") ONE_MINUTE(60),
    @SerialName("five_minutes") FIVE_MINUTES(300),
    @SerialName("quarter") QUARTER(900),
    @SerialName("hour") HOUR(3600),
    @SerialName("day") DAY,
    @SerialName("week") WEEK,
    @SerialName("month") MONTH,
}

/** Seconds since 1970, [to] not included. */
data class Window(val from: Long, val to: Long)

private fun LocalDate.epoch() = atStartOfDay(HOME_ZONE).toEpochSecond()
private fun Long.day() = Instant.ofEpochSecond(this).atZone(HOME_ZONE).toLocalDate()
private fun LocalDate.monday() = with(previousOrSame(DayOfWeek.MONDAY))

fun Period.window(now: Instant): Window {
    val today = now.epochSecond.day()
    fun days(from: LocalDate, until: LocalDate) = Window(from.epoch(), until.epoch())
    return when (this) {
        is Period.Exact -> Window(from, to)
        is Period.Fixed -> days(from, to.plusDays(1))
        is Period.Relative -> when (range) {
            Range.TODAY -> days(today, today.plusDays(1))
            Range.YESTERDAY -> days(today.minusDays(1), today)
            // Up to the end of the current 5 minutes.
            Range.LAST_24_HOURS -> ((now.epochSecond / 300 + 1) * 300).let { Window(it - 86_400, it) }
            Range.LAST_7_DAYS -> days(today.minusDays(6), today.plusDays(1))
            Range.LAST_30_DAYS -> days(today.minusDays(29), today.plusDays(1))
            Range.LAST_12_MONTHS -> today.withDayOfMonth(1).plusMonths(1).let { days(it.minusMonths(12), it) }
            Range.THIS_WEEK -> today.monday().let { days(it, it.plusWeeks(1)) }
            Range.THIS_MONTH -> today.withDayOfMonth(1).let { days(it, it.plusMonths(1)) }
            Range.THIS_YEAR -> today.withDayOfYear(1).let { days(it, it.plusYears(1)) }
        }
    }
}

/** The start of every step in the [window]; the first may lie before it, for a week or month that had already begun. */
fun Step.starts(window: Window): Sequence<Long> {
    val first = window.from.day()
    val starts = when (this) {
        Step.AUTO -> error("Resolve the automatic step first")
        Step.ONE_MINUTE, Step.FIVE_MINUTES, Step.QUARTER, Step.HOUR -> seconds!!.let { s -> generateSequence(window.from / s * s) { it + s } }
        Step.DAY -> generateSequence(first) { it.plusDays(1) }.map { it.epoch() }
        Step.WEEK -> generateSequence(first.monday()) { it.plusWeeks(1) }.map { it.epoch() }
        Step.MONTH -> generateSequence(first.withDayOfMonth(1)) { it.plusMonths(1) }.map { it.epoch() }
    }
    return starts.takeWhile { it < window.to }
}

/** The steps in the [window] that lie partly outside it, or that [now] is in. */
fun Step.incomplete(window: Window, now: Instant): List<Long> {
    val all = starts(window).toList()
    val ends = starts(Window(window.from, Long.MAX_VALUE)).drop(1)
    return all.zip(ends.take(all.size).toList())
        .filter { (start, end) -> start < window.from || end > window.to || now.epochSecond in start until end }
        .map { it.first }
}

/** The finest step that still reads well: bars need more room than lines, so [few] of them. */
fun Step.resolve(window: Window, few: Boolean): Step {
    if (this != Step.AUTO) return this
    val most = if (few) 45 else 750
    return Step.entries.first { it != Step.AUTO && (it == Step.MONTH || it.starts(window).take(most + 1).count() <= most) }
}
