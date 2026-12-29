package io.konektis.ems.screens

import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.semantics.ProgressBarRangeInfo
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.hasProgressBarRangeInfo
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performSemanticsAction
import io.konektis.ems.R
import io.konektis.ems.data.ControlState
import io.konektis.ems.data.model.ChargerChange
import io.konektis.ems.data.model.ChargerConnection
import io.konektis.ems.data.model.AmpRange
import io.konektis.ems.data.model.Car
import io.konektis.ems.data.model.CarBattery
import io.konektis.ems.data.model.ChargerControl
import io.konektis.ems.data.model.ChargerMode
import io.konektis.ems.data.model.ManagerMode
import io.konektis.ems.data.model.StatusState
import io.konektis.ems.ui.charger.ChargerScreen
import org.junit.Test
import org.robolectric.annotation.Config
import kotlin.test.assertEquals
import kotlin.time.Duration
import kotlin.time.Duration.Companion.hours
import kotlin.time.Duration.Companion.minutes
import kotlin.time.Duration.Companion.seconds

class ChargerScreenTest : ScreenTest() {
    private val sent = mutableListOf<ChargerControl>()
    /** Runs once the old screen is gone, before the new one is drawn. */
    private var whileAway: () -> Unit = {}
    private var control by mutableStateOf<ChargerControl?>(null)

    private fun open(
        initial: ChargerControl?,
        connection: ChargerConnection = ChargerConnection.Connected,
        mode: ManagerMode = ManagerMode.AUTO,
        controlState: ControlState = ControlState.Authenticated,
        carBattery: CarBattery? = null,
        carName: String? = null,
        linkLost: Boolean = false,
        change: ChargerChange? = null,
        amps: AmpRange = AmpRange(),
        chargerW: Int? = 0,
        chargedWh: Int? = null,
    ) {
        control = initial
        val status = StatusState(
            devices = emptyList(), totalSolarW = null, gridW = null, batteryW = null,
            batteryCharge = null, chargerW = chargerW, heatpumpW = null, chargerConnection = connection, chargerChange = change,
        )
        show {
            DisposableEffect(Unit) { onDispose { whileAway() } }
            ChargerScreen(status, controlState, control, mode, Car(carName, carBattery, linkLost), amps, chargedWh, onSetCharging = { sent += it })
        }
    }

    private fun button(id: Int) = compose.onNodeWithText(text(id))

    @Test
    fun `starting shows progress until the server confirms`() {
        open(ChargerControl(ChargerMode.SOLAR, 16, charging = false))
        button(R.string.charger_start).performScrollTo().performClick()
        assertEquals(listOf(ChargerControl(ChargerMode.SOLAR, 16, charging = true)), sent)
        button(R.string.charger_starting).assertIsNotEnabled()

        control = sent.single()
        button(R.string.charger_stop).assertIsEnabled()
    }

    @Test
    fun `stopping sends stop`() {
        open(ChargerControl(ChargerMode.SOLAR, 16, charging = true), connection = ChargerConnection.Charging)
        button(R.string.charger_stop).performScrollTo().performClick()
        assertEquals(listOf(ChargerControl(ChargerMode.SOLAR, 16, charging = false)), sent)
        button(R.string.charger_stopping).assertIsNotEnabled()
    }

    @Test
    fun `fixed power and its current apply to a running session at once`() {
        open(ChargerControl(ChargerMode.SOLAR, 16, charging = true), connection = ChargerConnection.Charging)
        button(R.string.charger_mode_fixed).performClick()
        compose.onNode(hasProgressBarRangeInfo(ProgressBarRangeInfo(16f, 6f..32f, 25)))
            .performSemanticsAction(SemanticsActions.SetProgress) { it(20f) }
        compose.onNodeWithText("20 A").assertExists()
        assertEquals(
            listOf(ChargerControl(ChargerMode.FIXED, 16, true), ChargerControl(ChargerMode.FIXED, 20, true)),
            sent,
        )
    }

    @Test
    fun `before a session, choosing fixed power is only sent with start`() {
        open(ChargerControl(ChargerMode.SOLAR, 10, charging = false))
        button(R.string.charger_mode_fixed).performClick()
        assertEquals(emptyList(), sent)
        button(R.string.charger_start).performScrollTo().performClick()
        assertEquals(listOf(ChargerControl(ChargerMode.FIXED, 10, charging = true)), sent)
    }

    @Test
    fun `the current can only be what the server says the charger may have`() {
        open(ChargerControl(ChargerMode.FIXED, 32, charging = false), amps = AmpRange(8, 16))
        compose.onNode(hasProgressBarRangeInfo(ProgressBarRangeInfo(16f, 8f..16f, 7))).assertExists()
        button(R.string.charger_start).performScrollTo().performClick()
        assertEquals(listOf(ChargerControl(ChargerMode.FIXED, 16, charging = true)), sent)
    }

    @Test
    fun `an unavailable charger can not be started or set`() {
        open(ChargerControl(ChargerMode.FIXED, 16, charging = false), connection = ChargerConnection.Unknown, chargerW = null)
        button(R.string.charger_status_unavailable).assertExists()
        button(R.string.charger_start).assertIsNotEnabled()
        button(R.string.charger_mode_solar).assertIsNotEnabled()
        button(R.string.charger_mode_fixed).assertIsNotEnabled()
        compose.onNode(hasProgressBarRangeInfo(ProgressBarRangeInfo(16f, 6f..32f, 25))).assertIsNotEnabled()
    }

    @Test
    fun `an unavailable charger can still be told to stop, for when it is back`() {
        open(ChargerControl(ChargerMode.SOLAR, 16, charging = true), connection = ChargerConnection.Unknown, chargerW = null)
        button(R.string.charger_stop).performScrollTo().performClick()
        assertEquals(listOf(ChargerControl(ChargerMode.SOLAR, 16, charging = false)), sent)
    }

    @Test
    fun `a charger that only reports its power can be started`() {
        open(ChargerControl(ChargerMode.SOLAR, 16, charging = false), connection = ChargerConnection.Unknown)
        button(R.string.charger_start).assertIsEnabled()
    }

    private fun chooseFixed(amps: Float) {
        button(R.string.charger_mode_fixed).performClick()
        compose.onNode(hasProgressBarRangeInfo(ProgressBarRangeInfo(16f, 6f..32f, 25)))
            .performSemanticsAction(SemanticsActions.SetProgress) { it(amps) }
    }

    @Test
    fun `turning the phone keeps the chosen mode and current`() {
        open(ChargerControl(ChargerMode.SOLAR, 16, charging = false))
        chooseFixed(20f)
        turnPhone()
        button(R.string.charger_start).performScrollTo().performClick()
        assertEquals(listOf(ChargerControl(ChargerMode.FIXED, 20, charging = true)), sent)
    }

    @Test
    fun `a choice from before someone else changed the charger is not brought back`() {
        open(ChargerControl(ChargerMode.SOLAR, 16, charging = false))
        chooseFixed(20f)
        whileAway = { control = ChargerControl(ChargerMode.SOLAR, 10, charging = false) }
        turnPhone()
        button(R.string.charger_start).performScrollTo().performClick()
        assertEquals(listOf(ChargerControl(ChargerMode.SOLAR, 10, charging = true)), sent)
    }

    @Test
    fun `turning the phone keeps the progress of starting`() {
        open(ChargerControl(ChargerMode.SOLAR, 16, charging = false))
        button(R.string.charger_start).performScrollTo().performClick()
        turnPhone()
        button(R.string.charger_starting).assertIsNotEnabled()
    }

    @Test
    fun `in manual, solar is unavailable and charging still works`() {
        open(ChargerControl(ChargerMode.SOLAR, 16, charging = false), mode = ManagerMode.MANUAL)
        button(R.string.charger_mode_solar).assertIsNotEnabled()
        button(R.string.charger_manual_note).assertExists()
        button(R.string.charger_start).performScrollTo().performClick()
        assertEquals(listOf(ChargerControl(ChargerMode.FIXED, 16, charging = true)), sent)
    }

    @Test
    fun `without a car there is nothing to start`() {
        open(ChargerControl(charging = false), connection = ChargerConnection.NotConnected)
        button(R.string.charger_no_car).assertExists()
        button(R.string.charger_start).assertDoesNotExist()
    }

    private fun measured(ago: Duration) = CarBattery(64, System.currentTimeMillis() - ago.inWholeMilliseconds)

    @Test
    fun `the car battery shows with its age when the car is away`() {
        open(ChargerControl(), connection = ChargerConnection.NotConnected, carBattery = measured(3.hours + 1.minutes))
        compose.onNodeWithText("3 hours ago").assertExists()
    }

    @Test
    @Config(qualifiers = "nl-w411dp-h891dp")
    fun `the car battery age in Dutch`() {
        open(ChargerControl(), connection = ChargerConnection.NotConnected, carBattery = measured(49.hours))
        compose.onNodeWithText("2 dagen geleden").assertExists()
    }

    @Test
    fun `a current car battery level shows without an age, which appears as time passes`() {
        open(ChargerControl(), carBattery = measured(4.minutes + 59.5.seconds))
        compose.onNodeWithText("64%").assertExists()
        compose.onNodeWithText("ago", substring = true).assertDoesNotExist()
        Thread.sleep(600)
        compose.mainClock.advanceTimeBy(61_000)
        compose.onNodeWithText("5 minutes ago").assertExists()
    }

    @Test
    fun `nothing is shown before the car has ever sent a level`() {
        open(ChargerControl())
        compose.onNodeWithContentDescription("Car battery").assertDoesNotExist()
        compose.onNodeWithText("%", substring = true).assertDoesNotExist()
    }

    @Test
    fun `the car has its name, and a working link is not worth a word`() {
        open(ChargerControl(), connection = ChargerConnection.NotConnected, carBattery = measured(3.hours + 1.minutes), carName = "BMW iX1")
        compose.onNodeWithText("BMW iX1").assertExists()
        compose.onNodeWithText("Not plugged in").assertExists()
        compose.onNodeWithText("No contact with BMW").assertDoesNotExist()
    }

    @Test
    fun `a lost link is told beside the last known level`() {
        open(ChargerControl(), carBattery = measured(3.hours + 1.minutes), linkLost = true)
        compose.onNodeWithText("No contact with BMW").assertExists()
        compose.onNodeWithText("64%").assertExists()
        compose.onNodeWithText("3 hours ago").assertExists()
    }

    @Test
    fun `a lost link is told before there was ever a level`() {
        open(ChargerControl(), linkLost = true)
        compose.onNodeWithText("No contact with BMW").assertExists()
    }

    @Test
    fun `not signed in explains why there are no controls`() {
        open(ChargerControl(charging = false), controlState = ControlState.Unauthenticated)
        button(R.string.charger_control_unavailable).assertExists()
        button(R.string.charger_start).assertDoesNotExist()
    }

    @Test
    fun `tells how fast it charges and what went into the car today`() {
        open(ChargerControl(), connection = ChargerConnection.Charging, chargerW = 1_400, chargedWh = 8_200)
        compose.onNodeWithText("Charging with 1.4 kW").assertExists()
        compose.onNodeWithText("8.2 kWh today").assertExists()
    }

    @Test
    fun `a session that has just begun says it can take a while, and can be stopped`() {
        open(ChargerControl(), connection = ChargerConnection.Charging, change = ChargerChange.STARTING)
        compose.onNodeWithText("Starting to charge").assertExists()
        compose.onNodeWithText("This can take about a minute").assertExists()
        button(R.string.charger_stop).assertIsEnabled()
    }

    @Test
    fun `a session that is on its way to end doesn't look like it goes on`() {
        open(ChargerControl(charging = false), connection = ChargerConnection.Charging, chargerW = 7_400, change = ChargerChange.STOPPING)
        compose.onNodeWithText("Stopping").assertExists()
        compose.onNodeWithText("This can take about a minute").assertExists()
        compose.onNodeWithText("Charging with", substring = true).assertDoesNotExist()
    }

    @Test
    fun `a car that is told to charge but doesn't says why`() {
        open(ChargerControl(ChargerMode.SOLAR, 16, charging = true))
        compose.onNodeWithText("Ready to charge").assertExists()
        compose.onNodeWithText("Waiting for more sun, or the car is full").assertExists()
        control = ChargerControl(ChargerMode.FIXED, 16, charging = true)
        compose.onNodeWithText("The car takes no power now").assertExists()
    }

    @Test
    fun `a day without charging is not mentioned`() {
        open(ChargerControl(charging = false), chargedWh = 0)
        compose.onNodeWithText("Plugged in, not charging").assertExists()
        compose.onNodeWithText("today", substring = true).assertDoesNotExist()
    }
}
