package com.example.comeback.ui

import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.viewModelScope
import com.example.comeback.data.RoutineStateDao
import com.example.comeback.data.RoutineStateEntity
import com.example.comeback.domain.GoalShrinker
import com.example.comeback.domain.ShrinkSource
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import java.time.Instant
import java.time.ZoneId

sealed interface ComebackUiState {
    /** [isSaving] is also true for the brief moment while the saved row is being loaded. */
    data class Setup(val isSaving: Boolean = false) : ComebackUiState

    data class Comeback(
        val actionText: String,
        val gapDays: Int,
        val lastComebackDays: Int?,
        val fastestReturnDays: Int?,
        val shrinkLevel: Int,
        val canShrinkMore: Boolean,
        val isMedicalBypass: Boolean,
    ) : ComebackUiState

    data class ActiveTimer(
        val actionText: String,
        val secondsRemaining: Int,
        val totalSeconds: Int,
    ) : ComebackUiState

    data class Closed(
        val returnedInDays: Int,
        val fullSizeTomorrow: Boolean,
        val isMedicalBypass: Boolean,
    ) : ComebackUiState
}

class ComebackViewModel(
    private val dao: RoutineStateDao,
    private val callModel: (suspend (String) -> String)? = null,
    private val clockMillis: () -> Long = { System.currentTimeMillis() },
) : ViewModel() {

    private val _state = MutableStateFlow<ComebackUiState>(ComebackUiState.Setup(isSaving = true))
    val state: StateFlow<ComebackUiState> = _state.asStateFlow()

    private val lock = Mutex()
    private var entity: RoutineStateEntity? = null
    private var timerJob: Job? = null

    init {
        refresh()
    }

    /** Called on init and on every Lifecycle.Event.ON_RESUME. */
    fun refresh() {
        if (_state.value is ComebackUiState.ActiveTimer) return
        viewModelScope.launch {
            lock.withLock {
                if (_state.value is ComebackUiState.ActiveTimer) return@withLock
                loadAndRender()
            }
        }
    }

    private suspend fun loadAndRender() {
        val stored = dao.get()
        if (stored == null) {
            entity = null
            _state.value = ComebackUiState.Setup(isSaving = false)
            return
        }

        val now = clockMillis()
        val last = stored.lastCompletedAt ?: now
        val gapHours = (now - last).coerceAtLeast(0L) / HOUR_MS
        val medical = stored.shrinkSource == ShrinkSource.MEDICAL_BYPASS.name

        var level = if (medical) 0 else stored.shrinkLevel
        var fullSizeTomorrow = stored.fullSizeTomorrow && !medical
        if (!medical) {
            if (gapHours >= 48L && level < 1) {
                level = 1
                fullSizeTomorrow = false
            } else if (fullSizeTomorrow && gapHours < 48L && isLaterDay(now, last)) {
                // "Tomorrow" means a later calendar day, not just a screen resume today.
                level = 0
                fullSizeTomorrow = false
            }
        }

        val updated = stored.copy(
            gapHours = gapHours,
            shrinkLevel = level,
            fullSizeTomorrow = fullSizeTomorrow,
        )
        if (updated != stored) dao.upsert(updated)
        entity = updated
        _state.value = comebackState(updated)
    }

    fun saveGoal(text: String) {
        val cleaned = text.trim()
        if (cleaned.isEmpty()) return
        if ((_state.value as? ComebackUiState.Setup)?.isSaving == true) return
        _state.value = ComebackUiState.Setup(isSaving = true)
        viewModelScope.launch {
            lock.withLock {
                // Called once, at save time; the result is cached in Room and never re-fetched.
                val shrunk = GoalShrinker.shrinkGoalOnce(cleaned, callModel = callModel)
                val fresh = RoutineStateEntity(
                    goalText = cleaned,
                    twoMin = shrunk.twoMin,
                    thirtySec = shrunk.thirtySec,
                    shrinkSource = shrunk.source.name,
                    lastCompletedAt = clockMillis(),
                )
                dao.upsert(fresh)
                entity = fresh
                _state.value = comebackState(fresh)
            }
        }
    }

    fun shrinkMore() {
        viewModelScope.launch {
            lock.withLock {
                val current = entity ?: return@withLock
                if (_state.value !is ComebackUiState.Comeback) return@withLock
                if (current.shrinkSource == ShrinkSource.MEDICAL_BYPASS.name) return@withLock
                val newLevel = (current.shrinkLevel + 1).coerceAtMost(2)
                if (newLevel == current.shrinkLevel) return@withLock
                val updated = current.copy(shrinkLevel = newLevel)
                dao.upsert(updated)
                entity = updated
                _state.value = comebackState(updated)
            }
        }
    }

    fun startTimer() {
        val current = _state.value as? ComebackUiState.Comeback ?: return
        val total = if (current.shrinkLevel == 2) 30 else 120
        timerJob?.cancel()
        _state.value = ComebackUiState.ActiveTimer(current.actionText, total, total)
        timerJob = viewModelScope.launch {
            var remaining = total
            while (remaining > 0) {
                delay(1_000L)
                remaining -= 1
                _state.value = ComebackUiState.ActiveTimer(current.actionText, remaining, total)
            }
            completeSession()
        }
    }

    fun finishEarly() {
        if (_state.value !is ComebackUiState.ActiveTimer) return
        timerJob?.cancel()
        timerJob = null
        viewModelScope.launch { completeSession() }
    }

    fun doFullSizeTomorrow() {
        viewModelScope.launch {
            lock.withLock {
                val current = entity ?: return@withLock
                if (current.shrinkSource == ShrinkSource.MEDICAL_BYPASS.name) return@withLock
                val updated = current.copy(fullSizeTomorrow = true)
                dao.upsert(updated)
                entity = updated
                val shown = _state.value
                if (shown is ComebackUiState.Closed) {
                    _state.value = shown.copy(fullSizeTomorrow = true)
                }
            }
        }
    }

    private suspend fun completeSession() {
        lock.withLock {
            if (_state.value !is ComebackUiState.ActiveTimer) return@withLock
            val current = entity ?: return@withLock
            val now = clockMillis()
            val last = current.lastCompletedAt ?: now
            val activeGapDays = ((now - last).coerceAtLeast(0L) / HOUR_MS / 24L).toInt()
            val history = if (activeGapDays > 0) {
                (parseHistory(current.comebackHistoryDays) + activeGapDays).joinToString(",")
            } else {
                current.comebackHistoryDays
            }
            val updated = current.copy(
                lastCompletedAt = now,
                gapHours = 0L,
                comebackHistoryDays = history,
            )
            dao.upsert(updated)
            entity = updated
            _state.value = ComebackUiState.Closed(
                returnedInDays = activeGapDays,
                fullSizeTomorrow = updated.fullSizeTomorrow,
                isMedicalBypass = updated.shrinkSource == ShrinkSource.MEDICAL_BYPASS.name,
            )
        }
    }

    private fun comebackState(e: RoutineStateEntity): ComebackUiState.Comeback {
        val medical = e.shrinkSource == ShrinkSource.MEDICAL_BYPASS.name
        val level = if (medical) 0 else e.shrinkLevel
        val action = when {
            medical -> e.goalText
            level == 0 -> e.goalText
            level == 1 -> e.twoMin
            else -> e.thirtySec
        }
        val history = parseHistory(e.comebackHistoryDays)
        return ComebackUiState.Comeback(
            actionText = action,
            gapDays = (e.gapHours / 24L).toInt(),
            lastComebackDays = history.lastOrNull(),
            fastestReturnDays = history.minOrNull(),
            shrinkLevel = level,
            canShrinkMore = !medical && level < 2,
            isMedicalBypass = medical,
        )
    }

    private fun parseHistory(csv: String): List<Int> =
        csv.split(",").mapNotNull { it.trim().toIntOrNull() }

    private fun isLaterDay(now: Long, last: Long): Boolean {
        val zone = ZoneId.systemDefault()
        val today = Instant.ofEpochMilli(now).atZone(zone).toLocalDate()
        val lastDay = Instant.ofEpochMilli(last).atZone(zone).toLocalDate()
        return today.isAfter(lastDay)
    }

    private companion object {
        const val HOUR_MS = 3_600_000L
    }
}

class ComebackViewModelFactory(
    private val dao: RoutineStateDao,
    private val callModel: (suspend (String) -> String)? = null,
) : ViewModelProvider.Factory {
    @Suppress("UNCHECKED_CAST")
    override fun <T : ViewModel> create(modelClass: Class<T>): T =
        ComebackViewModel(dao, callModel) as T
}
