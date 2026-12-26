package io.konektis.dashboards

import java.time.Instant
import java.time.LocalDate
import kotlin.test.*

class PeriodsTest {
    private val now = Instant.parse("2026-12-26T13:07:30Z") // Saturday, 14:07 in Belgium

    private fun range(period: Period, at: Instant = now) = period.window(at).let { "${Instant.ofEpochSecond(it.from)} ${Instant.ofEpochSecond(it.to)}" }

    @Test fun `relative periods are whole Belgian days, except the last 24 hours`() {
        assertEquals("2026-12-25T23:00:00Z 2026-12-26T23:00:00Z", range(Period.Relative(Range.TODAY)))
        assertEquals("2026-12-24T23:00:00Z 2026-12-25T23:00:00Z", range(Period.Relative(Range.YESTERDAY)))
        assertEquals("2026-12-25T13:10:00Z 2026-12-26T13:10:00Z", range(Period.Relative(Range.LAST_24_HOURS)))
        assertEquals("2026-12-19T23:00:00Z 2026-12-26T23:00:00Z", range(Period.Relative(Range.LAST_7_DAYS)))
        assertEquals("2026-11-26T23:00:00Z 2026-12-26T23:00:00Z", range(Period.Relative(Range.LAST_30_DAYS)))
        assertEquals("2025-12-31T23:00:00Z 2026-12-31T23:00:00Z", range(Period.Relative(Range.LAST_12_MONTHS)))
        assertEquals("2026-12-20T23:00:00Z 2026-12-27T23:00:00Z", range(Period.Relative(Range.THIS_WEEK)))
        assertEquals("2026-11-30T23:00:00Z 2026-12-31T23:00:00Z", range(Period.Relative(Range.THIS_MONTH)))
        assertEquals("2025-12-31T23:00:00Z 2026-12-31T23:00:00Z", range(Period.Relative(Range.THIS_YEAR)))
    }

    @Test fun `two dates include the last day`() = assertEquals(
        "2026-03-27T23:00:00Z 2026-03-29T22:00:00Z", range(Period.Fixed(LocalDate.parse("2026-03-28"), LocalDate.parse("2026-03-29"))),
    )

    @Test fun `an exact range is taken as it is, in detail when short`() {
        val from = Instant.parse("2026-12-22T13:10:00Z").epochSecond
        fun zoom(minutes: Long) = Period.Exact(from, from + 60 * minutes).window(now)
        assertEquals("2026-12-22T13:10:00Z 2026-12-22T15:35:00Z", range(Period.Exact(from, from + 60 * 145)))
        assertEquals(listOf(Step.ONE_MINUTE, Step.FIVE_MINUTES), listOf(145L, 24 * 60).map { Step.AUTO.resolve(zoom(it), few = false) })
        assertEquals(listOf(Step.ONE_MINUTE, Step.FIVE_MINUTES, Step.QUARTER), listOf(30L, 145, 600).map { Step.AUTO.resolve(zoom(it), few = true) })
        assertEquals(145, Step.ONE_MINUTE.starts(zoom(145)).count())
    }

    private fun steps(step: Step, from: String, to: String) =
        step.starts(Period.Fixed(LocalDate.parse(from), LocalDate.parse(to)).window(now)).toList()

    @Test fun `steps follow the clock at home when it changes`() {
        assertEquals(23, steps(Step.HOUR, "2026-03-29", "2026-03-29").size)
        assertEquals(25, steps(Step.HOUR, "2026-10-25", "2026-10-25").size)
        assertEquals(listOf("2026-10-24T22:00:00Z", "2026-10-25T23:00:00Z"), steps(Step.DAY, "2026-10-25", "2026-10-26").map { "${Instant.ofEpochSecond(it)}" })
        assertEquals(3, steps(Step.WEEK, "2026-12-13", "2026-12-26").size) // a Sunday, a whole week, and one without Sunday
        assertEquals(listOf("2025-12-31T23:00:00Z", "2026-01-31T23:00:00Z", "2026-02-28T23:00:00Z", "2026-03-31T22:00:00Z"),
            steps(Step.MONTH, "2026-01-15", "2026-04-02").map { "${Instant.ofEpochSecond(it)}" })
    }

    @Test fun `the automatic step suits the length and the kind of drawing`() {
        fun auto(range: Range, few: Boolean) = Step.AUTO.resolve(Period.Relative(range).window(now), few)
        assertEquals(listOf(Step.FIVE_MINUTES, Step.QUARTER, Step.HOUR, Step.DAY), listOf(Range.TODAY, Range.LAST_7_DAYS, Range.LAST_30_DAYS, Range.THIS_YEAR).map { auto(it, false) })
        assertEquals(listOf(Step.HOUR, Step.DAY, Step.DAY, Step.MONTH), listOf(Range.TODAY, Range.LAST_7_DAYS, Range.LAST_30_DAYS, Range.THIS_YEAR).map { auto(it, true) })
        assertEquals(Step.WEEK, Step.WEEK.resolve(Period.Relative(Range.TODAY).window(now), false))
    }
}
