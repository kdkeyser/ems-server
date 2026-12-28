package io.konektis.ems.screens

import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.assertIsNotSelected
import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.swipeUp
import androidx.compose.ui.unit.dp
import io.konektis.ems.data.model.DayItem
import io.konektis.ems.data.model.DayPower
import io.konektis.ems.data.model.HistoryPeriod
import io.konektis.ems.data.model.ItemEnergy
import io.konektis.ems.ui.history.HistoryScreen
import io.konektis.ems.ui.history.HistoryState
import io.konektis.ems.ui.history.HistoryView
import org.junit.Test
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.time.LocalDate
import java.time.ZoneId
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class HistoryScreenTest : ScreenTest() {
    private val done = mutableListOf<String>()
    private val date = LocalDate.parse("2026-12-26")

    private fun open(item: DayItem, view: HistoryView, isToday: Boolean = false, items: List<DayItem> = DayItem.entries, period: HistoryPeriod = HistoryPeriod.DAY, canChoosePeriod: Boolean = true) = show {
        val today = if (isToday) date else date.plusYears(1)
        HistoryScreen(HistoryState(item, period, date, today, canChoosePeriod, view), items, onItem = { done += "$it" }, onPeriod = { done += "$it" }, onEarlier = { done += "earlier" }, onLater = { done += "later" }, onTryAgain = { done += "again" })
    }

    /** [atNoon] in the 5 minutes from noon, and [otherwise] in the rest of the day. */
    private fun day(atNoon: Int?, otherwise: Int? = 0, positiveWh: Int? = 6_400, negativeWh: Int? = 0, missing: Int = 0) = HistoryView.Day(
        DayPower(date.atStartOfDay(ZoneId.of("Europe/Brussels")).toEpochSecond(), 300, List(288) { if (it == 144) atNoon else otherwise }, positiveWh, negativeWh, missing),
    )

    private fun shown(text: String) = compose.onNodeWithText(text).assertIsDisplayed()
    /** Read out as one. */
    private fun total(power: String, name: String) = compose.onNode(hasText(power) and hasText(name)).assertIsDisplayed()
    private fun fact(value: String, name: String) = compose.onNode(hasText(value) and hasText(name)).performScrollTo().assertIsDisplayed()
    private fun missing(text: String) = compose.onNodeWithText(text, substring = true).assertDoesNotExist()

    @Test fun `shows the item, the day and what it used`() {
        open(DayItem.HEAT_PUMP, day(1_500))
        compose.onNodeWithContentDescription("Heat pump").assertIsSelected()
        shown("Saturday, December 26")
        total("6.4 kWh", "used")
        compose.onNodeWithContentDescription("Power during the day. Highest: 1.5 kW at 12:00").assertIsDisplayed()
    }

    @Test fun `another item is a tap away, and only those the house has are there`() {
        open(DayItem.SOLAR, day(0), items = listOf(DayItem.SOLAR, DayItem.GRID, DayItem.HOUSE))
        compose.onNodeWithContentDescription("Grid").assertIsNotSelected().performClick()
        assertEquals(listOf("GRID"), done)
        compose.onNodeWithContentDescription("Car").assertDoesNotExist()
    }

    @Test fun `tells the highest power, and how long something was used`() {
        open(DayItem.HEAT_PUMP, day(1_500))
        fact("1.5 kW", "highest, at 12:00")
        fact("0 h 5 min", "in use")
    }

    @Test fun `tells the highest power both ways`() {
        open(DayItem.GRID, day(-1_500, otherwise = 200))
        fact("200 W", "highest import, at 00:00")
        fact("1.5 kW", "highest export, at 12:00")
    }

    @Test fun `tells what a house always uses`() {
        open(DayItem.HOUSE, day(150, otherwise = 400))
        fact("150 W", "lowest, at 12:00")
    }

    @Test fun `tells from when to when there was sun`() {
        open(DayItem.SOLAR, day(1_500))
        fact("12:00 to 12:00", "with sun")
    }

    @Test fun `has no such facts for a day on which nothing happened`() {
        open(DayItem.CHARGER, day(0))
        missing("highest")
        missing("in use")
    }

    @Test fun `solar panels produce`() {
        open(DayItem.SOLAR, day(1_500, positiveWh = 640))
        total("640 Wh", "produced")
    }

    @Test fun `the grid and the battery have two totals`() {
        open(DayItem.GRID, day(-1_500, positiveWh = 9_000, negativeWh = 1_000))
        total("9.0 kWh", "imported")
        total("1.0 kWh", "exported")
    }

    @Test fun `a house that wasn't known all day used at least this`() {
        open(DayItem.HOUSE, day(1_500, missing = 20))
        total("6.4 kWh", "used, at least")
    }

    @Test fun `touching the chart tells the power at that moment, and what it means`() {
        open(DayItem.GRID, day(-1_500, otherwise = -1_500))
        compose.onNodeWithTag("chart").performTouchInput { down(center); up() }
        compose.onNodeWithText("1.5 kW exporting", substring = true).assertIsDisplayed()
    }

    @Test fun `a moment without a reading says so`() {
        open(DayItem.GRID, day(100, otherwise = null))
        compose.onNodeWithTag("chart").performTouchInput { down(center.copy(x = center.x / 2)); up() }
        compose.onNodeWithText("no reading", substring = true).assertIsDisplayed()
    }

    @Test fun `a day without readings has no chart`() {
        open(DayItem.CHARGER, day(null, null, null, null))
        shown("There are no readings.")
        compose.onNodeWithTag("chart").assertDoesNotExist()
    }

    @Test fun `the arrows go to other days, but not to tomorrow`() {
        open(DayItem.SOLAR, day(0), isToday = true)
        shown("Today, December 26")
        compose.onNodeWithContentDescription("Earlier").assertIsEnabled().performClick()
        compose.onNodeWithContentDescription("Later").assertIsNotEnabled()
        assertEquals(listOf("earlier"), done)
    }

    @Test fun `later is possible on an earlier day`() {
        open(DayItem.SOLAR, day(0))
        compose.onNodeWithContentDescription("Later").assertIsEnabled().performClick()
        assertEquals(listOf("later"), done)
    }

    @Test fun `a failure can be tried again`() {
        open(DayItem.SOLAR, HistoryView.Failed)
        shown("The history database does not answer.")
        compose.onNodeWithText("Try again").performClick()
        assertEquals(listOf("again"), done)
    }

    @Test fun `says why there is nothing to show`() {
        open(DayItem.SOLAR, HistoryView.NoHistory)
        shown("This server keeps no history, or is too old to show it here.")
        missing("Try again")
    }

    @Test fun `asks to sign in`() {
        open(DayItem.SOLAR, HistoryView.SignIn)
        shown("Sign in to see the history")
    }

    @Test @Config(qualifiers = "nl-w411dp-h891dp")
    fun `in Dutch`() {
        open(DayItem.BATTERY, day(-1_500, positiveWh = 2_000, negativeWh = 1_500), isToday = true)
        compose.onNodeWithContentDescription("Batterij").assertIsSelected()
        shown("Vandaag, 26 december")
        total("2,0 kWh", "geladen")
        total("1,5 kWh", "ontladen")
    }

    @Test @Config(qualifiers = "nl-w320dp-h400dp", fontScale = 2f)
    fun `everything can be reached on a small phone with large text`() {
        open(DayItem.HOUSE, day(1_500, missing = 20))
        repeat(4) { compose.onRoot().performTouchInput { swipeUp() } } // over the chart, which must not take that for a touch
        missing(" · ")
        compose.onNodeWithText("laagste, om 00:00").assertIsDisplayed()
    }

    private fun touchMiddle() = compose.onNodeWithTag("chart").performTouchInput { down(center.copy(x = center.x * 1.1f)); up() }

    /** From Monday the 21st; the fourth day is the 24th. */
    private fun week(fourth: ItemEnergy) =
        HistoryView.Energy(listOf(1_000, 2_000, 3_000, null, 500, null, null).mapIndexed { i, wh -> if (i == 3) fourth else ItemEnergy("2026-12-${21 + i}", wh, wh?.let { 100 }) })

    @Test fun `another period is a tap away`() {
        open(DayItem.SOLAR, day(0))
        compose.onNodeWithText("Day").assertIsSelected()
        for (period in listOf("Week", "Month", "Year")) compose.onNodeWithText(period).assertIsNotSelected().performClick()
        assertEquals(listOf("WEEK", "MONTH", "YEAR"), done)
    }

    @Test fun `an older server has no other periods to choose`() {
        open(DayItem.SOLAR, day(0), canChoosePeriod = false)
        compose.onNodeWithText("Week").assertDoesNotExist()
    }

    @Test fun `shows the energy of a week, and of the day that is touched`() {
        open(DayItem.HEAT_PUMP, week(ItemEnergy("2026-12-24", 5_500)), period = HistoryPeriod.WEEK)
        shown("Dec 21 – Dec 27")
        total("12.0 kWh", "used")
        fact("5.5 kWh", "most, Dec 24")
        fact("2.4 kWh", "average per day")
        compose.onNodeWithContentDescription("Energy per day. Most: 5.5 kWh, Dec 24").performScrollTo()
        touchMiddle()
        shown("Dec 24 · 5.5 kWh")
    }

    @Test fun `the grid has two amounts, also of one day`() {
        open(DayItem.GRID, week(ItemEnergy("2026-12-24", 5_500, 700)), period = HistoryPeriod.WEEK)
        total("12.0 kWh", "imported")
        total("1.1 kWh", "exported")
        fact("5.5 kWh", "most imported, Dec 24")
        fact("700 Wh", "most exported, Dec 24")
        touchMiddle()
        shown("Dec 24\n5.5 kWh imported\n700 Wh exported")
    }

    @Test fun `what is touched is told inside the chart, next to it and never outside`() {
        open(DayItem.HEAT_PUMP, week(ItemEnergy("2026-12-24", 5_500)), period = HistoryPeriod.WEEK)
        val chart = compose.onNodeWithTag("chart").getUnclippedBoundsInRoot()
        for ((where, text) in listOf(0.05f to "Dec 21 · 1.0 kWh", 0.98f to "Dec 27 · no reading")) {
            compose.onNodeWithTag("chart").performTouchInput { down(center.copy(x = width * where)); up() }
            val block = compose.onNodeWithText(text).getUnclippedBoundsInRoot()
            assertTrue(block.left >= chart.left && block.right <= chart.right && block.top >= chart.top && block.bottom <= chart.bottom, "$text: $block in $chart")
            val finger = chart.left + (chart.right - chart.left) * where
            assertTrue(finger < block.left || finger > block.right, "$text: $block covers $finger")
        }
    }

    @Test fun `a day without readings says so, and a house that wasn't known all the time used at least this`() {
        open(DayItem.HOUSE, week(ItemEnergy("2026-12-24", null, missingMinutes = 5)), period = HistoryPeriod.WEEK)
        total("6.5 kWh", "used, at least")
        touchMiddle()
        shown("Dec 24 · no reading")
    }

    @Test fun `a year is shown by month`() {
        open(DayItem.SOLAR, HistoryView.Energy((1..12).map { ItemEnergy("2026-%02d-01".format(it), it * 10_000) }), period = HistoryPeriod.YEAR, isToday = true)
        shown("2026")
        fact("120 kWh", "most, December")
        fact("60.0 kWh", "average per month")
        compose.onNodeWithContentDescription("Later").assertIsNotEnabled()
    }

    @Test fun `a month without readings has no chart`() {
        open(DayItem.CHARGER, HistoryView.Energy(listOf(ItemEnergy("2026-12-01", null))), period = HistoryPeriod.MONTH)
        shown("December 2026")
        shown("There are no readings.")
        compose.onNodeWithTag("chart").assertDoesNotExist()
    }

    /** What is left of a phone of 800 dp between the title and the tabs. With the real font, as it is about how text wraps. */
    @Test @Config(qualifiers = "nl-w390dp-h620dp") @GraphicsMode(GraphicsMode.Mode.NATIVE)
    fun `everything fits on one screen, without scrolling`() {
        open(DayItem.GRID, HistoryView.Energy((1..12).map { ItemEnergy("2026-%02d-01".format(it), it * 100_000, it * 90_000) }), period = HistoryPeriod.YEAR)
        val bottom = compose.onRoot().getUnclippedBoundsInRoot().bottom
        val facts = compose.onNode(hasText("meeste van het net, december")).getUnclippedBoundsInRoot()
        assertTrue(facts.bottom <= bottom, "$facts of $bottom")
        touchMiddle()
        assertEquals(facts, compose.onNode(hasText("meeste van het net, december")).getUnclippedBoundsInRoot(), "nothing jumps")
    }

    @Test @Config(qualifiers = "en-w390dp-h1000dp")
    fun `on a high screen the chart is higher`() {
        open(DayItem.SOLAR, day(1_500))
        val chart = compose.onNodeWithTag("chart").getUnclippedBoundsInRoot()
        assertTrue(chart.bottom - chart.top > 400.dp, "$chart")
    }
}
