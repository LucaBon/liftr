package com.liftr.ui.screens.history

import androidx.compose.foundation.layout.Column
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.assertHasNoClickAction
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.unit.Density
import com.liftr.domain.model.ExerciseType
import com.liftr.domain.model.Rep
import com.liftr.domain.model.Set
import com.liftr.domain.model.Workout
import com.liftr.domain.value.Kilograms
import com.liftr.domain.value.Meters
import com.liftr.domain.value.MetersPerSecond
import com.liftr.domain.value.RepCount
import com.liftr.ui.screens.home.LastWorkoutCard
import com.liftr.ui.theme.LiftrTheme
import java.util.Date
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/** Past workouts in Italian, with large text on a 360 dp phone. */
@RunWith(RobolectricTestRunner::class)
@Config(qualifiers = "it-w360dp-h800dp-xhdpi")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class HistoryComposeTest {

    @get:Rule
    val compose = createComposeRule()

    private fun show(content: @Composable () -> Unit) = compose.setContent {
        LiftrTheme {
            CompositionLocalProvider(LocalDensity provides Density(LocalDensity.current.density, 1.3f)) {
                Column { content() }
            }
        }
    }

    private val rep = Rep(
        setId = 1,
        repNumber = 1,
        peakVelocity = MetersPerSecond(.91f),
        avgVelocity = MetersPerSecond(.58f),
        timeUnderTension = 2f,
        rangeOfMotion = Meters(.6f),
        startPosition = Meters(0f),
        endPosition = Meters(0f),
        eccentricDuration = 1f,
        concentricDuration = 1f,
        velocityProfile = emptyList(),
        positionProfile = emptyList(),
        timestamp = 0,
        meanEccentricVelocity = .45f,
        bottomPauseMs = 300
    )

    private val squat = Set(
        id = 1,
        workoutId = 1,
        exerciseType = ExerciseType.BACK_SQUAT,
        weight = Kilograms(100f),
        targetReps = RepCount(5),
        completedReps = RepCount(5),
        avgVelocity = MetersPerSecond(.55f),
        peakVelocity = MetersPerSecond(.91f),
        timestamp = 1,
        reps = listOf(rep)
    )
    private val curl = squat.copy(
        id = 2,
        weight = Kilograms(20f),
        completedReps = RepCount(12),
        isManual = true,
        exerciseName = "Curl con manubri",
        reps = emptyList()
    )

    private val workout = Workout(1, Date(1_764_000_000_000L), 3_000_000, "", listOf(squat, curl))

    @Test
    fun `a set is one line and its reps open with a tap`() {
        show { HistorySetRow(squat) }
        compose.onNodeWithText("Back squat", useUnmergedTree = true).assertIsDisplayed()
        compose.onNodeWithText("100 kg × 5", useUnmergedTree = true).assertIsDisplayed()
        compose.onAllNodesWithText("0,58").assertCountEquals(0)

        compose.onNodeWithText("Back squat").performClick()
        listOf("Salita media (m/s)", "0,58", "0,91", "0,45", "0,3 s").forEach {
            compose.onNodeWithText(it).assertExists()
        }

        compose.onNodeWithText("Back squat").performClick()
        compose.onAllNodesWithText("0,58").assertCountEquals(0)
    }

    @Test
    fun `a set with nothing more to say does not open, one with notes does`() {
        show {
            HistorySetRow(curl)
            HistorySetRow(curl.copy(id = 3, exerciseName = "Lat machine", notes = "Presa larga"))
        }
        compose.onNodeWithText("Curl con manubri").assertHasNoClickAction()
        compose.onNodeWithText("Lat machine").performClick()
        compose.onNodeWithText("Presa larga").assertIsDisplayed()
    }

    @Test
    fun `sets without a load say reps, or how high the jump was`() {
        show {
            HistorySetRow(squat.copy(exerciseType = ExerciseType.AIR_SQUAT, weight = Kilograms(0f)))
            HistorySetRow(
                squat.copy(
                    id = 4,
                    exerciseType = ExerciseType.VERTICAL_JUMP,
                    weight = Kilograms(0f),
                    completedReps = RepCount(3),
                    jumpHeight = Meters(.41f),
                    reps = emptyList()
                )
            )
        }
        compose.onNodeWithText("5 ripetizioni", useUnmergedTree = true).assertIsDisplayed()
        compose.onNodeWithText("3 salti · 41 cm", useUnmergedTree = true).assertIsDisplayed()
    }

    @Test
    fun `deleting a workout is confirmed first`() {
        var deleted = 0
        show { WorkoutCard(workout, onDelete = { deleted++ }) }
        compose.onNodeWithContentDescription("Elimina allenamento").performClick()
        assertEquals(0, deleted)
        compose.onNodeWithText("Elimina").performClick()
        assertEquals(1, deleted)
    }

    @Test
    fun `the last workout on the first screen opens the history`() {
        var opened = 0
        show { LastWorkoutCard(workout, onClick = { opened++ }) }
        compose.onNodeWithText("ULTIMO ALLENAMENTO").performClick()
        assertEquals(1, opened)
    }
}
