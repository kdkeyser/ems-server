@file:OptIn(kotlinx.coroutines.ExperimentalCoroutinesApi::class)

package io.konektis.ems

import io.konektis.ems.data.ControlState
import io.konektis.ems.data.TodayTotals
import io.konektis.ems.data.model.DayItem
import io.konektis.ems.data.model.DayPower
import io.konektis.ems.data.model.Message
import io.konektis.ems.data.todayTotals
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.toList
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import java.time.LocalDate
import kotlin.test.Test
import kotlin.test.assertEquals

class TodayTotalsTest {
    private val connection = MutableStateFlow<ControlState>(ControlState.Authenticated)
    private val hasHistory = MutableStateFlow(true)
    private var today = LocalDate.parse("2026-12-28")
    private val asked = mutableListOf<String>()
    private var fails = false
    private val totals = mutableListOf<TodayTotals?>()

    private fun test(block: suspend TestScope.() -> Unit) = runTest {
        val collecting = launch {
            todayTotals(connection, hasHistory, { today }) { item, date ->
                asked += "$item $date"
                val wh = when (item) { DayItem.SOLAR -> 14_200; DayItem.HOUSE -> 11_800; DayItem.GRID -> 3_100; DayItem.CHARGER -> 8_200; else -> error("not needed: $item") }
                Message.DayUpdate(item, date, if (fails) null else DayPower(0, 300, listOf(1), wh, 0, missingMinutes = if (item == DayItem.HOUSE) 20 else 0))
            }.toList(totals)
        }
        runCurrent()
        block()
        collecting.cancel()
    }

    private val known = TodayTotals(14_200, 11_800, usedAtLeast = true, 3_100, 8_200)

    @Test fun `adds what was produced, used, imported and charged today`() = test {
        assertEquals(listOf<TodayTotals?>(known), totals)
        assertEquals(listOf("SOLAR 2026-12-28", "HOUSE 2026-12-28", "GRID 2026-12-28", "CHARGER 2026-12-28"), asked)
    }

    @Test fun `renews them every 5 minutes, also past midnight`() = test {
        today = LocalDate.parse("2026-12-29")
        advanceTimeBy(5 * 60_000L); runCurrent()
        assertEquals("CHARGER 2026-12-29", asked.last())
    }

    @Test fun `keeps the last ones when a renewal fails`() = test {
        fails = true
        advanceTimeBy(5 * 60_000L); runCurrent()
        assertEquals(listOf<TodayTotals?>(known), totals)
    }

    @Test fun `doesn't ask without a connection or without history`() {
        connection.value = ControlState.Connecting
        test {
            assertEquals(emptyList(), asked)
            connection.value = ControlState.Authenticated
            runCurrent()
            assertEquals(4, asked.size)
            hasHistory.value = false
            runCurrent()
            assertEquals(null, totals.last())
        }
    }
}
