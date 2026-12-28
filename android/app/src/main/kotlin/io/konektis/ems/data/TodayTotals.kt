@file:OptIn(kotlinx.coroutines.ExperimentalCoroutinesApi::class)

package io.konektis.ems.data

import io.konektis.ems.data.model.DayItem
import io.konektis.ems.data.model.DayPower
import io.konektis.ems.data.model.Message
import io.konektis.ems.ui.HOME_ZONE
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.transformLatest
import java.time.LocalDate
import kotlin.time.Duration.Companion.minutes

/** Asks the server for one item during one day. Null without an answer. */
typealias AskDay = suspend (item: DayItem, date: String) -> Message.DayUpdate?

/** History changes slowly: what is on the screen is asked again after this. */
val RENEW_AFTER = 5.minutes

/** In watt-hours, since midnight. Null: no readings, or no such device. [usedAtLeast]: the house wasn't known all the time. */
data class TodayTotals(val producedWh: Int?, val usedWh: Int?, val usedAtLeast: Boolean, val importedWh: Int?, val chargedWh: Int? = null)

/** The totals of today, again and again while someone looks. Null when the server keeps no history. */
fun todayTotals(
    controlState: StateFlow<ControlState>, hasHistory: StateFlow<Boolean>,
    today: () -> LocalDate = { LocalDate.now(HOME_ZONE) }, ask: AskDay,
): Flow<TodayTotals?> =
    combine(controlState, hasHistory) { state, history -> (state is ControlState.Authenticated) to history }
        .distinctUntilChanged()
        .transformLatest { (signedIn, history) ->
            if (signedIn && !history) emit(null)
            while (signedIn && history) {
                val date = "${today()}"
                val (solar, house, grid, car) = listOf(DayItem.SOLAR, DayItem.HOUSE, DayItem.GRID, DayItem.CHARGER).map<DayItem, DayPower?> { ask(it, date)?.day }
                // All of the same moment, or the ones before.
                if (solar != null && house != null && grid != null && car != null)
                    emit(TodayTotals(solar.positiveWh, house.positiveWh, house.missingMinutes > 0, grid.positiveWh, car.positiveWh))
                delay(RENEW_AFTER)
            }
        }
