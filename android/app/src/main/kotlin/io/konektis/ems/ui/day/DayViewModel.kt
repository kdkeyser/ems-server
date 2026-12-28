package io.konektis.ems.ui.day

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import io.konektis.ems.data.ControlState
import io.konektis.ems.data.model.ClientMessage
import io.konektis.ems.data.model.DayItem
import io.konektis.ems.data.model.DayPower
import io.konektis.ems.data.model.Message
import io.konektis.ems.ui.HOME_ZONE
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import java.time.LocalDate
import kotlin.time.Duration.Companion.minutes

data class DayState(val date: LocalDate, val isToday: Boolean, val view: DayView)

sealed interface DayView {
    data class Shown(val day: DayPower) : DayView
    data object Waiting : DayView
    data object SignIn : DayView
    data object NoConnection : DayView
    data object NoHistory : DayView
    /** The server couldn't read its history. */
    data object Failed : DayView
}

/** One [item], a day at a time. Asks the server whenever there is a connection, and for today every 5 minutes. */
class DayViewModel(
    val item: DayItem,
    private val controlState: StateFlow<ControlState>,
    private val hasHistory: StateFlow<Boolean>,
    answers: Flow<Message.DayUpdate>,
    private val today: () -> LocalDate = { LocalDate.now(HOME_ZONE) },
    private val send: (ClientMessage) -> Unit,
) : ViewModel() {
    /** Null follows today, also past midnight. */
    private val chosen = MutableStateFlow<LocalDate?>(null)
    private val date = MutableStateFlow(today())
    private val attempt = MutableStateFlow(0)
    private val answer = MutableStateFlow<Message.DayUpdate?>(null)

    val state: StateFlow<DayState> = combine(chosen, date, answer, controlState, hasHistory) { _, _, _, _, _ -> now() }
        .stateIn(viewModelScope, SharingStarted.Eagerly, now())

    init {
        viewModelScope.launch {
            answers.collect { new ->
                val old = answer.value
                val failsToRenew = new.day == null && old?.day != null && old.item == new.item && old.date == new.date
                if (!failsToRenew) answer.value = new
            }
        }
        viewModelScope.launch {
            val canAsk = combine(controlState, hasHistory) { state, history -> state is ControlState.Authenticated && history }
            combine(chosen, canAsk, attempt, ::Triple).collectLatest { (day, ask) ->
                do {
                    date.value = day ?: today()
                    if (ask) send(ClientMessage.GetDay(item, "${date.value}"))
                    delay(RENEW_AFTER)
                } while (day == null)
            }
        }
    }

    private fun now() = DayState(date.value, isToday = chosen.value == null, view())

    private fun view(): DayView {
        val latest = answer.value?.takeIf { it.item == item && it.date == "${date.value}" }
        return when (controlState.value) {
            ControlState.Unauthenticated -> DayView.SignIn
            ControlState.Authenticated ->
                if (!hasHistory.value) DayView.NoHistory
                else if (latest == null) DayView.Waiting
                else latest.day?.let(DayView::Shown) ?: DayView.Failed
            // What was read stays readable without a connection.
            ControlState.Connecting -> latest?.day?.let(DayView::Shown) ?: DayView.Waiting
            is ControlState.Disconnected -> latest?.day?.let(DayView::Shown) ?: DayView.NoConnection
        }
    }

    fun earlier() = goTo(date.value.minusDays(1))
    fun later() = goTo(date.value.plusDays(1))

    private fun goTo(day: LocalDate) {
        chosen.value = day.takeIf { it < today() }
    }

    fun tryAgain() {
        answer.value = null
        attempt.value++
    }

    private companion object {
        val RENEW_AFTER = 5.minutes
    }
}
