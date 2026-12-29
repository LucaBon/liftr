package com.liftr.ui.screens.workout

import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performTextReplacement
import androidx.compose.ui.unit.Density
import com.liftr.domain.model.ExerciseType
import com.liftr.domain.model.TempoPrescription
import com.liftr.domain.value.Kilograms
import com.liftr.ui.theme.LiftrTheme
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/** What is on screen before a set is filmed, in Italian with large text on a 360 dp phone. */
@RunWith(RobolectricTestRunner::class)
@Config(qualifiers = "it-w360dp-h640dp-xhdpi")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class CameraSetupPanelComposeTest {

    @get:Rule
    val compose = createComposeRule()

    private val state = mutableStateOf(
        WorkoutState(selectedExercise = ExerciseType.BACK_SQUAT, weight = Kilograms(100f))
    )
    private var started = 0

    private fun show(highSpeedMissing: Boolean = false) = compose.setContent {
        Large {
            CameraSetupPanel(
                state = state.value,
                highSpeedMissing = highSpeedMissing,
                actions = CameraSetupActions(
                    onTempoModeChanged = { state.value = state.value.copy(tempoModeEnabled = it) },
                    onTempoChanged = { state.value = state.value.copy(tempoPrescription = it) },
                    onStart = { started++ }
                ),
                modifier = Modifier.fillMaxSize()
            )
        }
    }

    @Composable
    private fun Large(content: @Composable () -> Unit) = LiftrTheme {
        CompositionLocalProvider(LocalDensity provides Density(LocalDensity.current.density, 1.3f), content = content)
    }

    private fun startButton() = compose.onNodeWithText("Inizia a registrare", substring = true)

    @Test
    fun `at first only exercise, weight and reps are asked`() {
        show()
        listOf("Esercizio", "Peso (kg)", "Ripetizioni").forEach { compose.onNodeWithText(it).assertIsDisplayed() }
        compose.onAllNodesWithText("Allenati con un ritmo").assertCountEquals(0)
        startButton().assertIsDisplayed().performClick()
        assertEquals(1, started)
    }

    @Test
    fun `the record button stays on screen with every option open`() {
        show()
        compose.onNodeWithText("Opzioni").performClick()
        compose.onNodeWithText("Allenati con un ritmo").performScrollTo().performClick()
        startButton().assertIsDisplayed()
        compose.onNodeWithText("Pausa").performScrollTo().assertIsDisplayed()
        startButton().assertIsDisplayed()
    }

    @Test
    fun `a tempo that is on is named while the options are closed`() {
        state.value = state.value.copy(tempoModeEnabled = true, tempoPrescription = TempoPrescription.EXPLOSIVE)
        show()
        compose.onNodeWithText("Ritmo attivo: 1-0-X-0").assertIsDisplayed()
    }

    @Test
    fun `an explosive way up can be chosen and taken back`() {
        state.value = state.value.copy(tempoModeEnabled = true, tempoPrescription = TempoPrescription(3f, 1f, 2f, 0f))
        show()
        compose.onNodeWithText("Opzioni").performClick()
        val explosive = compose.onNodeWithText("Su più veloce che puoi (X)").performScrollTo()

        explosive.performClick()
        assertEquals("3-1-X-0", state.value.tempoPrescription.toDisplayString())
        explosive.performClick()
        assertEquals("3-1-1-0", state.value.tempoPrescription.toDisplayString())

        explosive.performClick()
        compose.onNodeWithContentDescription("Salita, secondi").performTextReplacement("4")
        assertEquals("3-1-4-0", state.value.tempoPrescription.toDisplayString())
    }

    @Test
    fun `being filmed from the front replaces the hint with the whole warning`() {
        state.value = state.value.copy(cameraViewWarning = true)
        show()
        compose.onNodeWithText("La fotocamera ti vede di fronte.", substring = true).assertIsDisplayed()
        compose.onAllNodesWithText("Filma di lato, a corpo intero").assertCountEquals(0)
    }

    @Test
    fun `the short hint opens the whole explanation`() {
        show(highSpeedMissing = true)
        compose.onNodeWithText("Filma di lato, meglio al rallentatore").performClick()
        compose.onNodeWithText("Come filmare").assertIsDisplayed()
        compose.onNodeWithText("Importa video").assertIsDisplayed()
        compose.onNodeWithText("Ho capito").performClick()
        compose.onAllNodesWithText("Come filmare").assertCountEquals(0)
    }
}
