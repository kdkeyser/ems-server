package io.konektis.ems.ui.history

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import io.konektis.ems.data.AskDay
import io.konektis.ems.data.ControlState
import io.konektis.ems.data.RENEW_AFTER
import io.konektis.ems.data.model.DayItem
import io.konektis.ems.data.model.DayPower
import io.konektis.ems.data.model.HistoryPeriod
import io.konektis.ems.data.model.ItemEnergy
import io.konektis.ems.data.model.Message
import io.konektis.ems.ui.HOME_ZONE
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.stateIn
import java.time.LocalDate

/** [date] is a day in the [period]. [canChoosePeriod]: an older server only knows days. */
data class HistoryState(
    val item: DayItem, val period: HistoryPeriod, val date: LocalDate, val today: LocalDate, val canChoosePeriod: Boolean, val view: HistoryView,
) {
    /** Whether today is in it. */
    val isCurrent: Boolean get() = period.startOf(date) == period.startOf(today)
}

sealed interface HistoryView {
    /** What was read. */
    sealed interface Shown : HistoryView
    data class Day(val day: DayPower) : Shown
    /** Energy per day, or per month of a year. */
    data class Energy(val bars: List<ItemEnergy>) : Shown
    data object Waiting : HistoryView
    data object SignIn : HistoryView
    data object NoConnection : HistoryView
    data object NoHistory : HistoryView
    /** The server couldn't read its history. */
    data object Failed : HistoryView
}

/** Asks the server for the energy of one item. Null without an answer. */
typealias AskEnergy = suspend (item: DayItem, period: HistoryPeriod, date: String) -> Message.EnergyUpdate?

/** One item, a day, week, month or year at a time. */
class HistoryViewModel(
    private val controlState: StateFlow<ControlState>,
    private val hasHistory: StateFlow<Boolean>,
    private val hasPeriods: StateFlow<Boolean>,
    private val today: () -> LocalDate = { LocalDate.now(HOME_ZONE) },
    private val askDay: AskDay,
    private val askEnergy: AskEnergy,
) : ViewModel() {
    /** What is looked at. A null [date] follows today, also past midnight. */
    private data class Choice(val item: DayItem, val period: HistoryPeriod, val date: LocalDate?)
    /** [date]: the first day of the period, so that another day in it is the same question. */
    private data class Question(val item: DayItem, val period: HistoryPeriod, val date: LocalDate)
    private data class Answer(val question: Question, val shown: HistoryView.Shown?)

    private val choice = MutableStateFlow(Choice(DayItem.HOUSE, HistoryPeriod.DAY, null))
    private val now = MutableStateFlow(today())
    private val attempt = MutableStateFlow(0)
    private val answer = MutableStateFlow<Answer?>(null)

    private val question: Flow<Question> = combine(choice, now, hasPeriods) { _, _, _ -> currentQuestion() }.distinctUntilChanged()

    val state: StateFlow<HistoryState> = combine(combine(choice, now, hasPeriods, ::Triple), answer, controlState, hasHistory) { _, _, _, _ -> currentState() }
        .stateIn(viewModelScope, SharingStarted.Eagerly, currentState())

    /** Asks the server whenever there is a connection, and every 5 minutes for a period that isn't over. For as long as someone looks. */
    suspend fun keepCurrent() {
        now.value = today()
        val canAsk = combine(controlState, hasHistory) { state, history -> state is ControlState.Authenticated && history }
        combine(question, canAsk, attempt, ::Triple).collectLatest { (question, canAsk) ->
            if (canAsk) renew(question)
            while (true) {
                delay(RENEW_AFTER)
                val wasOver = question.period.startOf(now.value) != question.date
                now.value = today() // past midnight this can be another question, which ends this one
                if (canAsk && !wasOver) renew(question)
            }
        }
    }

    /** What [item] does today. */
    fun open(item: DayItem) {
        now.value = today()
        choice.value = Choice(item, HistoryPeriod.DAY, null)
    }

    /** [item] in the period that is shown. */
    fun select(item: DayItem) {
        choice.value = choice.value.copy(item = item)
    }

    /** The [period] around the day that is shown. */
    fun show(period: HistoryPeriod) {
        choice.value = choice.value.copy(period = period)
    }

    private suspend fun renew(question: Question) {
        val date = "${question.date}"
        val shown = when (question.period) {
            HistoryPeriod.DAY -> askDay(question.item, date)?.day?.let(HistoryView::Day)
            HistoryPeriod.WEEK, HistoryPeriod.MONTH, HistoryPeriod.YEAR -> askEnergy(question.item, question.period, date)?.bars?.let(HistoryView::Energy)
        }
        val old = answer.value
        val failsToRenew = shown == null && old?.shown != null && old.question == question
        if (!failsToRenew) answer.value = Answer(question, shown)
    }

    private fun period() = if (hasPeriods.value) choice.value.period else HistoryPeriod.DAY
    private fun date() = choice.value.date ?: now.value
    private fun currentQuestion() = Question(choice.value.item, period(), period().startOf(date()))
    private fun currentState() = HistoryState(choice.value.item, period(), date(), now.value, hasPeriods.value, view())

    private fun view(): HistoryView {
        val latest = answer.value?.takeIf { it.question == currentQuestion() }
        return when (controlState.value) {
            ControlState.Unauthenticated -> HistoryView.SignIn
            ControlState.Authenticated ->
                if (!hasHistory.value) HistoryView.NoHistory
                else if (latest == null) HistoryView.Waiting
                else latest.shown ?: HistoryView.Failed
            // What was read stays readable without a connection.
            ControlState.Connecting -> latest?.shown ?: HistoryView.Waiting
            is ControlState.Disconnected -> latest?.shown ?: HistoryView.NoConnection
        }
    }

    fun earlier() = move(-1)
    fun later() = move(1)

    private fun move(by: Long) {
        now.value = today()
        val date = period().move(date(), by)
        choice.value = choice.value.copy(date = date.takeIf { it < period().startOf(now.value) })
    }

    fun tryAgain() {
        answer.value = null
        attempt.value++
    }
}
