package com.liftr.ui.screens.analytics

import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.unit.Density
import com.liftr.domain.model.ExerciseType
import com.liftr.domain.model.Set
import com.liftr.domain.model.TimeRange
import com.liftr.domain.model.Workout
import com.liftr.domain.repository.AnalyticsRepository
import com.liftr.domain.usecase.GetAnalyticsSummaryUseCase
import com.liftr.domain.value.Kilograms
import com.liftr.domain.value.MetersPerSecond
import com.liftr.domain.value.RepCount
import com.liftr.ui.theme.LiftrTheme
import io.mockk.coEvery
import io.mockk.mockk
import java.util.Date
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/** What Progress opens on, and choosing something else. */
@RunWith(RobolectricTestRunner::class)
@Config(qualifiers = "it-w360dp-h800dp-xhdpi")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class AnalyticsFiltersComposeTest {

    @get:Rule
    val compose = createComposeRule()

    private fun set(type: ExerciseType, manual: Boolean = false) = Set(
        workoutId = 1,
        exerciseType = type,
        weight = Kilograms(100f),
        targetReps = RepCount(5),
        completedReps = RepCount(5),
        avgVelocity = MetersPerSecond(.55f),
        peakVelocity = MetersPerSecond(.91f),
        timestamp = 1,
        isManual = manual
    )

    private fun show(vararg workouts: Workout): AnalyticsViewModel {
        val repository = mockk<AnalyticsRepository>(relaxed = true) {
            coEvery { getRecentWorkouts() } returns workouts.toList()
            coEvery { getScoreBreakdown(any(), any()) } returns null
        }
        val viewModel = AnalyticsViewModel(GetAnalyticsSummaryUseCase(repository))
        compose.setContent {
            LiftrTheme {
                CompositionLocalProvider(LocalDensity provides Density(LocalDensity.current.density, 1.3f)) {
                    AnalyticsScreen(onNavigateBack = {}, viewModel = viewModel)
                }
            }
        }
        compose.waitForIdle()
        return viewModel
    }

    private fun workout(id: Long, vararg sets: Set) =
        Workout(id = id, date = Date(id * 1_000_000), duration = 60, sets = sets.toList())

    @Test
    fun `it opens on the exercise measured last`() {
        val viewModel = show(
            workout(1, set(ExerciseType.DEADLIFT)),
            workout(
                2,
                set(ExerciseType.BENCH_PRESS),
                set(ExerciseType.FRONT_SQUAT),
                set(ExerciseType.CLEAN, manual = true)
            )
        )
        assertEquals(ExerciseType.FRONT_SQUAT, viewModel.uiState.value.selectedExercise)
        compose.onNodeWithText("Front squat").assertIsDisplayed()
        compose.onNodeWithText("3 mesi").assertIsDisplayed()
    }

    @Test
    fun `going back to all exercises stays there when the period changes`() {
        val viewModel = show(workout(1, set(ExerciseType.DEADLIFT)))
        compose.onNodeWithText("Esercizio").performClick()
        compose.onNodeWithText("Tutti").performScrollTo().performClick()
        compose.waitForIdle()
        assertNull(viewModel.uiState.value.selectedExercise)

        compose.onNodeWithText("Periodo").performClick()
        compose.onNodeWithText("1 anno").performScrollTo().performClick()
        compose.waitForIdle()
        assertEquals(TimeRange.ONE_YEAR, viewModel.uiState.value.selectedTimeRange)
        assertNull(viewModel.uiState.value.selectedExercise)
    }

    @Test
    fun `with nothing measured it opens on all exercises`() {
        val viewModel = show(workout(1, set(ExerciseType.CLEAN, manual = true)))
        assertNull(viewModel.uiState.value.selectedExercise)
        compose.onNodeWithText("Tutti").assertIsDisplayed()
    }
}
