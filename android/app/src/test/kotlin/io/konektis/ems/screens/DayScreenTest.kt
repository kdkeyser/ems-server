package io.konektis.ems.screens

import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.swipeUp
import io.konektis.ems.data.model.DayItem
import io.konektis.ems.data.model.DayPower
import io.konektis.ems.ui.day.DayScreen
import io.konektis.ems.ui.day.DayState
import io.konektis.ems.ui.day.DayView
import org.junit.Test
import org.robolectric.annotation.Config
import java.time.LocalDate
import java.time.ZoneId
import kotlin.test.assertEquals

class DayScreenTest : ScreenTest() {
    private val done = mutableListOf<String>()
    private val date = LocalDate.parse("2026-12-26")

    private fun open(item: DayItem, view: DayView, isToday: Boolean = false) = show {
        DayScreen(item, DayState(date, isToday, view), onEarlier = { done += "earlier" }, onLater = { done += "later" }, onTryAgain = { done += "again" }, onBack = { done += "back" })
    }

    /** [atNoon] in the 5 minutes from noon, and [otherwise] in the rest of the day. */
    private fun day(atNoon: Int?, otherwise: Int? = 0, positiveWh: Int? = 6_400, negativeWh: Int? = 0, missing: Int = 0) = DayView.Shown(
        DayPower(date.atStartOfDay(ZoneId.of("Europe/Brussels")).toEpochSecond(), 300, List(288) { if (it == 144) atNoon else otherwise }, positiveWh, negativeWh, missing),
    )

    private fun shown(text: String) = compose.onNodeWithText(text).assertIsDisplayed()
    private fun missing(text: String) = compose.onNodeWithText(text, substring = true).assertDoesNotExist()

    @Test fun `shows the item, the day and what it used`() {
        open(DayItem.HEAT_PUMP, day(1_500))
        shown("Heat pump")
        shown("Saturday, December 26")
        shown("6.4 kWh used")
        compose.onNodeWithContentDescription("Power during the day. Highest: 1.5 kW at 12:00").assertIsDisplayed()
    }

    @Test fun `solar panels produce`() {
        open(DayItem.SOLAR, day(1_500, positiveWh = 640))
        shown("640 Wh produced")
    }

    @Test fun `the grid and the battery have two totals`() {
        open(DayItem.GRID, day(-1_500, positiveWh = 9_000, negativeWh = 1_000))
        shown("9.0 kWh imported")
        shown("1.0 kWh exported")
    }

    @Test fun `a house that wasn't known all day used at least this`() {
        open(DayItem.HOUSE, day(1_500, missing = 20))
        shown("At least 6.4 kWh used")
    }

    @Test fun `touching the chart tells the power at that moment, and what it means`() {
        open(DayItem.GRID, day(-1_500, otherwise = -1_500))
        shown("Touch the chart for the power at a moment")
        compose.onNodeWithTag("chart").performTouchInput { down(center); up() }
        compose.onNodeWithText("1.5 kW exporting", substring = true).assertIsDisplayed()
        missing("Touch the chart")
    }

    @Test fun `a moment without a reading says so`() {
        open(DayItem.GRID, day(100, otherwise = null))
        compose.onNodeWithTag("chart").performTouchInput { down(center.copy(x = center.x / 2)); up() }
        compose.onNodeWithText("no reading", substring = true).assertIsDisplayed()
    }

    @Test fun `a day without readings has no chart`() {
        open(DayItem.CHARGER, day(null, null, null, null))
        shown("There are no readings for this day.")
        compose.onNodeWithTag("chart").assertDoesNotExist()
    }

    @Test fun `the arrows go to other days, but not to tomorrow`() {
        open(DayItem.SOLAR, day(0), isToday = true)
        shown("Today, December 26")
        compose.onNodeWithContentDescription("Earlier").assertIsEnabled().performClick()
        compose.onNodeWithContentDescription("Later").assertIsNotEnabled()
        compose.onNodeWithContentDescription("Back").performClick()
        assertEquals(listOf("earlier", "back"), done)
    }

    @Test fun `later is possible on an earlier day`() {
        open(DayItem.SOLAR, day(0))
        compose.onNodeWithContentDescription("Later").assertIsEnabled().performClick()
        assertEquals(listOf("later"), done)
    }

    @Test fun `a failure can be tried again`() {
        open(DayItem.SOLAR, DayView.Failed)
        shown("The history database does not answer.")
        compose.onNodeWithText("Try again").performClick()
        assertEquals(listOf("again"), done)
    }

    @Test fun `says why there is nothing to show`() {
        open(DayItem.SOLAR, DayView.NoHistory)
        shown("This server keeps no history, or is too old to show it here.")
        missing("Try again")
    }

    @Test fun `asks to sign in`() {
        open(DayItem.SOLAR, DayView.SignIn)
        shown("Sign in via Settings to see the history")
    }

    @Test @Config(qualifiers = "nl-w411dp-h891dp")
    fun `in Dutch`() {
        open(DayItem.BATTERY, day(-1_500, positiveWh = 2_000, negativeWh = 1_500), isToday = true)
        shown("Batterij")
        shown("Vandaag, 26 december")
        shown("2,0 kWh geladen")
        shown("1,5 kWh ontladen")
        shown("Raak de grafiek aan voor het vermogen op een moment")
    }

    @Test @Config(qualifiers = "nl-w320dp-h400dp", fontScale = 2f)
    fun `everything can be reached on a small phone with large text`() {
        open(DayItem.HOUSE, day(1_500, missing = 20))
        repeat(2) { compose.onRoot().performTouchInput { swipeUp() } } // over the chart, which must not take that for a touch
        shown("Raak de grafiek aan voor het vermogen op een moment")
    }
}
