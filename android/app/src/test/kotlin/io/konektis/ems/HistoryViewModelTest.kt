@file:OptIn(kotlinx.coroutines.ExperimentalCoroutinesApi::class)

package io.konektis.ems

import androidx.lifecycle.viewModelScope
import io.konektis.ems.data.ControlState
import io.konektis.ems.data.model.DayItem
import io.konektis.ems.data.model.DayPower
import io.konektis.ems.data.model.HistoryPeriod
import io.konektis.ems.data.model.ItemEnergy
import io.konektis.ems.data.model.Message
import io.konektis.ems.ui.history.HistoryView
import io.konektis.ems.ui.history.HistoryViewModel
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import java.time.LocalDate
import kotlin.test.AfterTest
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals

class HistoryViewModelTest {
    private val dispatcher = UnconfinedTestDispatcher()
    private val connection = MutableStateFlow<ControlState>(ControlState.Authenticated)
    private val hasHistory = MutableStateFlow(true)
    private val answers = MutableSharedFlow<Message.DayUpdate>()
    private val asked = mutableListOf<String>()
    private val askedItems = mutableListOf<DayItem>()
    private val hasPeriods = MutableStateFlow(true)
    private val askedEnergy = mutableListOf<Pair<HistoryPeriod, String>>()
    private var energy: List<ItemEnergy>? = listOf(ItemEnergy("2026-12-21", 9_000))
    private lateinit var looking: Job
    private var today = LocalDate.parse("2026-12-28")
    private val someDay = DayPower(0, 300, listOf(100), 8, 0)

    @BeforeTest fun setUp() = Dispatchers.setMain(dispatcher)
    @AfterTest fun tearDown() = Dispatchers.resetMain()

    private fun test(block: suspend TestScope.(HistoryViewModel) -> Unit) = runTest(dispatcher) {
        val vm = HistoryViewModel(connection, hasHistory, hasPeriods, { today }, askDay = { item, date ->
            asked += date
            askedItems += item
            answers.first { it.item == item && it.date == date }
        }, askEnergy = { item, period, date ->
            askedEnergy += period to date
            energy?.let { Message.EnergyUpdate(item, period, date, it) }
        })
        vm.open(DayItem.SOLAR)
        looking = launch { vm.keepCurrent() }
        try { block(vm) } finally { looking.cancel(); vm.viewModelScope.cancel() } // today asks again and again
    }

    private suspend fun answer(date: String, day: DayPower? = someDay, item: DayItem = DayItem.SOLAR) = answers.emit(Message.DayUpdate(item, date, day))

    @Test fun `starts with today, and shows the answer`() = test { vm ->
        assertEquals(listOf("2026-12-28"), asked)
        assertEquals(HistoryView.Waiting, vm.state.value.view)
        answer("2026-12-28")
        assertEquals(HistoryView.Day(someDay), vm.state.value.view)
        assertEquals(true, vm.state.value.isCurrent)
    }

    @Test fun `goes to earlier days and back, not beyond today`() = test { vm ->
        vm.earlier(); vm.earlier()
        assertEquals(LocalDate.parse("2026-12-26") to false, vm.state.value.run { date to isCurrent })
        vm.later(); vm.later(); vm.later()
        assertEquals(LocalDate.parse("2026-12-28") to true, vm.state.value.run { date to isCurrent })
        assertEquals(listOf("28", "27", "26", "27", "28"), asked.map { it.takeLast(2) })
    }

    @Test fun `an answer for another day is not shown`() = test { vm ->
        vm.earlier()
        answer("2026-12-28")
        assertEquals(HistoryView.Waiting, vm.state.value.view)
        answer("2026-12-27")
        assertEquals(HistoryView.Day(someDay), vm.state.value.view)
    }

    @Test fun `today is renewed every 5 minutes, also past midnight, and an earlier day is not`() = test { vm ->
        answer("2026-12-28")
        advanceTimeBy(5 * 60_000L); runCurrent()
        assertEquals(2, asked.size)
        assertEquals(HistoryView.Day(someDay), vm.state.value.view, "the old one stays until the new one is there")
        answer("2026-12-28")
        today = LocalDate.parse("2026-12-29")
        advanceTimeBy(5 * 60_000L); runCurrent()
        assertEquals("2026-12-29", asked.last())
        assertEquals(today, vm.state.value.date)
        vm.earlier()
        val before = asked.size
        advanceTimeBy(60 * 60_000L)
        assertEquals(before, asked.size)
    }

    @Test fun `a failure can be tried again`() = test { vm ->
        answer("2026-12-28", day = null)
        assertEquals(HistoryView.Failed, vm.state.value.view)
        vm.tryAgain()
        assertEquals(HistoryView.Waiting, vm.state.value.view)
        assertEquals(2, asked.size)
    }

    @Test fun `a renewal that fails leaves what is shown`() = test { vm ->
        answer("2026-12-28")
        advanceTimeBy(5 * 60_000L); runCurrent()
        answer("2026-12-28", day = null)
        assertEquals(HistoryView.Day(someDay), vm.state.value.view)
    }

    @Test fun `asks once it is signed in, and again after the connection was lost`() {
        connection.value = ControlState.Connecting
        test { vm ->
            assertEquals(emptyList(), asked)
            assertEquals(HistoryView.Waiting, vm.state.value.view)
            connection.value = ControlState.Authenticated
            assertEquals(1, asked.size)
            answer("2026-12-28")
            connection.value = ControlState.Disconnected()
            assertEquals(HistoryView.Day(someDay), vm.state.value.view)
            connection.value = ControlState.Authenticated
            assertEquals(2, asked.size)
        }
    }

    @Test fun `without a login it says so`() {
        connection.value = ControlState.Unauthenticated
        test { vm -> assertEquals(HistoryView.SignIn, vm.state.value.view) }
    }

    @Test fun `without a connection it says so`() {
        connection.value = ControlState.Disconnected()
        test { vm -> assertEquals(HistoryView.NoConnection, vm.state.value.view) }
    }

    @Test fun `a server without history is not asked`() {
        hasHistory.value = false
        test { vm ->
            assertEquals(HistoryView.NoHistory, vm.state.value.view)
            assertEquals(emptyList(), asked)
        }
    }

    @Test fun `another item is shown on the same day`() = test { vm ->
        vm.earlier()
        answer("2026-12-27")
        vm.select(DayItem.GRID)
        assertEquals(DayItem.GRID to LocalDate.parse("2026-12-27"), vm.state.value.run { item to date })
        assertEquals(HistoryView.Waiting, vm.state.value.view, "not the readings of the item before")
        answer("2026-12-27", item = DayItem.GRID)
        assertEquals(HistoryView.Day(someDay), vm.state.value.view)
        assertEquals(DayItem.GRID, askedItems.last())
    }

    @Test fun `opening an item from the first screen goes back to today`() = test { vm ->
        vm.earlier()
        vm.open(DayItem.HEAT_PUMP)
        assertEquals(Triple(DayItem.HEAT_PUMP, today, true), vm.state.value.run { Triple(item, date, isCurrent) })
    }

    @Test fun `nothing is asked while nobody looks`() = test { _ ->
        answer("2026-12-28")
        looking.cancel()
        advanceTimeBy(60 * 60_000L)
        assertEquals(1, asked.size)
    }

    @Test fun `shows the week, month or year around the day`() = test { vm ->
        vm.earlier() // Sunday the 27th
        vm.show(HistoryPeriod.WEEK)
        assertEquals(HistoryView.Energy(energy!!), vm.state.value.view)
        vm.show(HistoryPeriod.MONTH)
        vm.show(HistoryPeriod.YEAR)
        assertEquals(listOf(HistoryPeriod.WEEK to "2026-12-21", HistoryPeriod.MONTH to "2026-12-01", HistoryPeriod.YEAR to "2026-01-01"), askedEnergy)
        assertEquals(true, vm.state.value.isCurrent)
        vm.show(HistoryPeriod.DAY)
        assertEquals(LocalDate.parse("2026-12-27") to false, vm.state.value.run { date to isCurrent }, "back at the same day")
    }

    @Test fun `goes to earlier months and back, not beyond this one`() = test { vm ->
        vm.show(HistoryPeriod.MONTH)
        vm.earlier(); vm.earlier()
        assertEquals("2026-10-01" to false, vm.state.value.run { "$date" to isCurrent })
        vm.later(); vm.later(); vm.later()
        assertEquals("2026-12-28" to true, vm.state.value.run { "$date" to isCurrent })
        assertEquals(listOf("12", "11", "10", "11", "12"), askedEnergy.map { it.second.substring(5, 7) })
    }

    @Test fun `a period that isn't over is renewed, also when an earlier day in it was chosen`() = test { vm ->
        vm.earlier(); vm.earlier()
        vm.show(HistoryPeriod.MONTH)
        advanceTimeBy(5 * 60_000L); runCurrent()
        assertEquals(2, askedEnergy.size)
        today = LocalDate.parse("2027-01-01") // once more, for the last minutes of December
        advanceTimeBy(60 * 60_000L); runCurrent()
        assertEquals(3, askedEnergy.size)
        assertEquals("2026-12-26" to false, vm.state.value.run { "$date" to isCurrent })
    }

    @Test fun `energy that can't be read is a failure`() {
        energy = null
        test { vm ->
            vm.show(HistoryPeriod.YEAR)
            assertEquals(HistoryView.Failed, vm.state.value.view)
        }
    }

    @Test fun `an older server only shows days, and is not asked for more`() {
        hasPeriods.value = false
        test { vm ->
            vm.show(HistoryPeriod.WEEK)
            assertEquals(HistoryPeriod.DAY to false, vm.state.value.run { period to canChoosePeriod })
            assertEquals(emptyList(), askedEnergy)
        }
    }
}
