package com.liftr.ui.screens.analytics

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.liftr.domain.model.AnalyticsSummary
import com.liftr.domain.model.ExerciseType
import com.liftr.domain.model.TimeRange
import com.liftr.domain.usecase.GetAnalyticsSummaryUseCase
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import timber.log.Timber
import javax.inject.Inject

@HiltViewModel
class AnalyticsViewModel @Inject constructor(
    private val getAnalyticsSummaryUseCase: GetAnalyticsSummaryUseCase
) : ViewModel() {

    private val _uiState = MutableStateFlow(AnalyticsState())
    val uiState: StateFlow<AnalyticsState> = _uiState.asStateFlow()

    /** Until the person chooses, or the last exercise is known, the first load looks it up. */
    private var exerciseChosen = false

    init {
        loadAnalytics()
    }

    fun setExerciseFilter(exerciseType: ExerciseType?) {
        exerciseChosen = true
        _uiState.update { it.copy(selectedExercise = exerciseType) }
        loadAnalytics()
    }

    fun setTimeRange(timeRange: TimeRange) {
        _uiState.update { it.copy(selectedTimeRange = timeRange) }
        loadAnalytics()
    }

    private var loadJob: Job? = null

    private fun loadAnalytics() {
        val state = _uiState.value
        // A slower earlier load must not overwrite the newer selection's result.
        loadJob?.cancel()
        loadJob = viewModelScope.launch {
            _uiState.update { it.copy(isLoading = true, loadFailed = false) }
            try {
                var exercise = state.selectedExercise
                var summary = summaryFor(exercise, state.selectedTimeRange)
                if (!exerciseChosen) {
                    exerciseChosen = true
                    exercise = summary.lastExercise()
                    if (exercise != null) summary = summaryFor(exercise, state.selectedTimeRange)
                }
                _uiState.update {
                    it.copy(
                        isLoading = false,
                        selectedExercise = exercise,
                        summary = summary
                    )
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Timber.e(e, "Loading the analytics failed")
                _uiState.update {
                    it.copy(isLoading = false, loadFailed = true)
                }
            }
        }
    }

    private suspend fun summaryFor(exercise: ExerciseType?, timeRange: TimeRange) =
        getAnalyticsSummaryUseCase(GetAnalyticsSummaryUseCase.Params(exercise, timeRange))

    /** The one trained last. Sets typed in by hand measured nothing, so they have no charts to open on. */
    private fun AnalyticsSummary.lastExercise(): ExerciseType? =
        recentWorkouts.sortedByDescending { it.date }
            .firstNotNullOfOrNull { workout -> workout.sets.lastOrNull { !it.isManual }?.exerciseType }
}

data class AnalyticsState(
    val isLoading: Boolean = true,
    val selectedExercise: ExerciseType? = null,
    val selectedTimeRange: TimeRange = TimeRange.THREE_MONTHS,
    val summary: AnalyticsSummary? = null,
    val loadFailed: Boolean = false
)
