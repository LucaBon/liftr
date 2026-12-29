package com.liftr.ui.screens.workout

import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.Composable
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.SemanticsNodeInteraction
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.unit.Density
import com.liftr.domain.model.ExerciseType
import com.liftr.domain.model.RepQualityScore
import com.liftr.domain.value.MetersPerSecond
import com.liftr.ui.components.common.StatItem
import com.liftr.ui.components.common.StatRow
import com.liftr.ui.theme.LiftrTheme
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/** Finishing a workout and reading a summary in Italian, the longer language, on a 360 dp phone. */
@RunWith(RobolectricTestRunner::class)
@Config(qualifiers = "it-w360dp-h800dp-xhdpi")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class FinishWorkoutComposeTest {

    @get:Rule
    val compose = createComposeRule()

    private fun show(fontScale: Float = 1.3f, content: @Composable () -> Unit) = compose.setContent {
        LiftrTheme {
            val density = Density(LocalDensity.current.density, fontScale)
            CompositionLocalProvider(LocalDensity provides density) { content() }
        }
    }

    /** The text is all there: no line ends in an ellipsis, none breaks inside a word. */
    private fun SemanticsNodeInteraction.assertWhole(): SemanticsNodeInteraction {
        val results = mutableListOf<TextLayoutResult>()
        fetchSemanticsNode().config[SemanticsActions.GetTextLayoutResult].action!!(results)
        val layout = results.first()
        val text = layout.layoutInput.text
        for (line in 0 until layout.lineCount) {
            assertFalse("'$text' is cut", layout.isLineEllipsized(line))
            val end = layout.getLineEnd(line)
            if (end < text.length) assertEquals("'$text' breaks inside a word", ' ', text[end - 1])
        }
        return this
    }

    private fun assertWordsWhole(text: String) {
        compose.onNodeWithText(text, useUnmergedTree = true).assertWhole()
    }

    @Test
    fun `the bar offers Finish only once a set is logged`() {
        val sets = mutableStateOf(0)
        var finished = 0
        show { WorkoutTopBar(sets.value, onBack = {}, onFinish = { finished++ }) }
        compose.onAllNodesWithText("Termina").assertCountEquals(0)

        sets.value = 12
        compose.onNodeWithText("Allenamento", useUnmergedTree = true).assertWhole()
        compose.onNodeWithText("12 serie registrate", useUnmergedTree = true).assertWhole()
        compose.onNodeWithText("Termina").assertIsDisplayed().performClick()
        assertEquals(1, finished)
    }

    @Test
    fun `deleting the workout is asked twice`() {
        var discarded = 0
        show { FinishWorkoutDialog(2, onSave = {}, onContinue = {}, onDiscard = { discarded++ }) }

        compose.onNodeWithText("Elimina allenamento").performClick()
        assertEquals("the first tap deletes nothing", 0, discarded)
        compose.onNodeWithText("Verranno eliminate 2 serie. Non si può annullare.").assertIsDisplayed()

        compose.onNodeWithText("Torna indietro").performClick()
        compose.onNodeWithText("Salva allenamento").assertIsDisplayed()

        compose.onNodeWithText("Elimina allenamento").performClick()
        compose.onNodeWithText("Elimina").performClick()
        assertEquals(1, discarded)
    }

    @Test
    fun `the dialog saves or goes back to the workout`() {
        val calls = mutableListOf<String>()
        show { FinishWorkoutDialog(1, onSave = { calls += "save" }, onContinue = { calls += "go on" }, onDiscard = {}) }

        compose.onNodeWithText("Hai registrato 1 serie. Salvala per ritrovarla nella cronologia.").assertIsDisplayed()
        compose.onNodeWithText("Salva allenamento").performClick()
        compose.onNodeWithText("Continua ad allenarti").performClick()
        assertEquals(listOf("save", "go on"), calls)
    }

    @Test
    fun `a logged set is confirmed once the screen is clear`() {
        val clear = mutableStateOf(false)
        val host = SnackbarHostState()
        val shown = mutableListOf<LoggedSet>()
        show {
            SnackbarHost(host)
            LoggedSetMessage(LoggedSet(3), clear.value, announced = false, host, onShown = { shown += it })
        }
        compose.onAllNodesWithText("Serie 3 registrata").assertCountEquals(0)

        clear.value = true
        compose.onNodeWithText("Serie 3 registrata").assertIsDisplayed()
        assertTrue(shown.isEmpty())
    }

    @Test
    fun `a set another message already announced is not confirmed again`() {
        val host = SnackbarHostState()
        val shown = mutableListOf<LoggedSet>()
        show {
            SnackbarHost(host)
            LoggedSetMessage(LoggedSet(3), clear = true, announced = true, host, onShown = { shown += it })
        }
        compose.waitForIdle()
        compose.onAllNodesWithText("Serie 3 registrata").assertCountEquals(0)
        assertEquals(listOf(LoggedSet(3)), shown)
    }

    private fun showTable(fontScale: Float) = show(fontScale) {
        val score = RepQualityScore(81, 26, 17, 14, 24, depthAchieved = true, formIssues = emptyList())
        RepScoreTable(
            scores = listOf(score, score),
            exerciseType = ExerciseType.BACK_SQUAT,
            velocities = listOf(MetersPerSecond(0.52f), MetersPerSecond(0.49f)),
            bestIndex = 0,
            worstIndex = 1
        )
    }

    private val headers = listOf("Rip.", "Punti", "Velocità (m/s)", "Profondità", "Traiettoria", "Ritmo", "Tecnica")

    @Test
    fun `no header of the score table is broken inside a word`() {
        showTable(fontScale = 1f)
        headers.forEach { assertWordsWhole(it) }
    }

    @Test
    fun `no header of the score table is broken with large text`() {
        showTable(fontScale = 1.3f)
        headers.forEach { assertWordsWhole(it) }
        compose.onNodeWithText("Punti").assertIsDisplayed()
    }

    @Test
    fun `statistics with long names stay whole`() {
        val labels = listOf("Velocità media", "Rallentamento", "Reattività (RSI), migliori 5")
        show { StatRow { labels.forEach { StatItem(label = it, value = "0,52 m/s") } } }
        labels.forEach { label ->
            compose.onNodeWithText(label.uppercase(), useUnmergedTree = true).assertIsDisplayed().assertWhole()
        }
    }
}
