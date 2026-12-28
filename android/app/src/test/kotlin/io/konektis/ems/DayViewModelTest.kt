@file:OptIn(kotlinx.coroutines.ExperimentalCoroutinesApi::class)

package io.konektis.ems

import androidx.lifecycle.viewModelScope
import io.konektis.ems.data.ControlState
import io.konektis.ems.data.model.DayItem
import io.konektis.ems.data.model.DayPower
import io.konektis.ems.data.model.Message
import io.konektis.ems.ui.day.DayView
import io.konektis.ems.ui.day.DayViewModel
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

class DayViewModelTest {
    private val dispatcher = UnconfinedTestDispatcher()
    private val connection = MutableStateFlow<ControlState>(ControlState.Authenticated)
    private val hasHistory = MutableStateFlow(true)
    private val answers = MutableSharedFlow<Message.DayUpdate>()
    private val asked = mutableListOf<String>()
    private val askedItems = mutableListOf<DayItem>()
    private lateinit var looking: Job
    private var today = LocalDate.parse("2026-12-28")
    private val someDay = DayPower(0, 300, listOf(100), 8, 0)

    @BeforeTest fun setUp() = Dispatchers.setMain(dispatcher)
    @AfterTest fun tearDown() = Dispatchers.resetMain()

    private fun test(block: suspend TestScope.(DayViewModel) -> Unit) = runTest(dispatcher) {
        val vm = DayViewModel(connection, hasHistory, { today }) { item, date ->
            asked += date
            askedItems += item
            answers.first { it.item == item && it.date == date }
        }
        vm.open(DayItem.SOLAR)
        looking = launch { vm.keepCurrent() }
        try { block(vm) } finally { looking.cancel(); vm.viewModelScope.cancel() } // today asks again and again
    }

    private suspend fun answer(date: String, day: DayPower? = someDay, item: DayItem = DayItem.SOLAR) = answers.emit(Message.DayUpdate(item, date, day))

    @Test fun `starts with today, and shows the answer`() = test { vm ->
        assertEquals(listOf("2026-12-28"), asked)
        assertEquals(DayView.Waiting, vm.state.value.view)
        answer("2026-12-28")
        assertEquals(DayView.Shown(someDay), vm.state.value.view)
        assertEquals(true, vm.state.value.isToday)
    }

    @Test fun `goes to earlier days and back, not beyond today`() = test { vm ->
        vm.earlier(); vm.earlier()
        assertEquals(LocalDate.parse("2026-12-26") to false, vm.state.value.run { date to isToday })
        vm.later(); vm.later(); vm.later()
        assertEquals(LocalDate.parse("2026-12-28") to true, vm.state.value.run { date to isToday })
        assertEquals(listOf("28", "27", "26", "27", "28"), asked.map { it.takeLast(2) })
    }

    @Test fun `an answer for another day is not shown`() = test { vm ->
        vm.earlier()
        answer("2026-12-28")
        assertEquals(DayView.Waiting, vm.state.value.view)
        answer("2026-12-27")
        assertEquals(DayView.Shown(someDay), vm.state.value.view)
    }

    @Test fun `today is renewed every 5 minutes, also past midnight, and an earlier day is not`() = test { vm ->
        answer("2026-12-28")
        advanceTimeBy(5 * 60_000L); runCurrent()
        assertEquals(2, asked.size)
        assertEquals(DayView.Shown(someDay), vm.state.value.view, "the old one stays until the new one is there")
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
        assertEquals(DayView.Failed, vm.state.value.view)
        vm.tryAgain()
        assertEquals(DayView.Waiting, vm.state.value.view)
        assertEquals(2, asked.size)
    }

    @Test fun `a renewal that fails leaves what is shown`() = test { vm ->
        answer("2026-12-28")
        advanceTimeBy(5 * 60_000L); runCurrent()
        answer("2026-12-28", day = null)
        assertEquals(DayView.Shown(someDay), vm.state.value.view)
    }

    @Test fun `asks once it is signed in, and again after the connection was lost`() {
        connection.value = ControlState.Connecting
        test { vm ->
            assertEquals(emptyList(), asked)
            assertEquals(DayView.Waiting, vm.state.value.view)
            connection.value = ControlState.Authenticated
            assertEquals(1, asked.size)
            answer("2026-12-28")
            connection.value = ControlState.Disconnected()
            assertEquals(DayView.Shown(someDay), vm.state.value.view)
            connection.value = ControlState.Authenticated
            assertEquals(2, asked.size)
        }
    }

    @Test fun `without a login it says so`() {
        connection.value = ControlState.Unauthenticated
        test { vm -> assertEquals(DayView.SignIn, vm.state.value.view) }
    }

    @Test fun `without a connection it says so`() {
        connection.value = ControlState.Disconnected()
        test { vm -> assertEquals(DayView.NoConnection, vm.state.value.view) }
    }

    @Test fun `a server without history is not asked`() {
        hasHistory.value = false
        test { vm ->
            assertEquals(DayView.NoHistory, vm.state.value.view)
            assertEquals(emptyList(), asked)
        }
    }

    @Test fun `another item is shown on the same day`() = test { vm ->
        vm.earlier()
        answer("2026-12-27")
        vm.select(DayItem.GRID)
        assertEquals(DayItem.GRID to LocalDate.parse("2026-12-27"), vm.state.value.run { item to date })
        assertEquals(DayView.Waiting, vm.state.value.view, "not the readings of the item before")
        answer("2026-12-27", item = DayItem.GRID)
        assertEquals(DayView.Shown(someDay), vm.state.value.view)
        assertEquals(DayItem.GRID, askedItems.last())
    }

    @Test fun `opening an item from the first screen goes back to today`() = test { vm ->
        vm.earlier()
        vm.open(DayItem.HEAT_PUMP)
        assertEquals(Triple(DayItem.HEAT_PUMP, today, true), vm.state.value.run { Triple(item, date, isToday) })
    }

    @Test fun `nothing is asked while nobody looks`() = test { _ ->
        answer("2026-12-28")
        looking.cancel()
        advanceTimeBy(60 * 60_000L)
        assertEquals(1, asked.size)
    }
}
