package com.liftr.ui.screens.workout

import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.SemanticsNode
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.unit.Density
import com.liftr.domain.model.AggregateFormIssue
import com.liftr.domain.model.ExerciseType
import com.liftr.domain.model.FormIssue
import com.liftr.domain.model.RepQualityScore
import com.liftr.domain.model.Severity
import com.liftr.domain.value.MetersPerSecond
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/** Parts of the workout screen laid out by real Compose on a 360 dp phone. */
@RunWith(RobolectricTestRunner::class)
@Config(qualifiers = "w360dp-h800dp-xhdpi")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class WorkoutPiecesComposeTest {

    @get:Rule
    val compose = createComposeRule()

    private val headers = listOf("Rep", "Score", "Speed (m/s)", "Depth", "Bar path", "Tempo", "Form")

    private fun showTable(fontScale: Float) {
        val score = RepQualityScore(81, 26, 17, 14, 24, depthAchieved = true, formIssues = emptyList())
        compose.setContent {
            val density = LocalDensity.current.density
            CompositionLocalProvider(LocalDensity provides Density(density, fontScale)) {
                RepScoreTable(
                    scores = listOf(score, score),
                    exerciseType = ExerciseType.BACK_SQUAT,
                    velocities = listOf(MetersPerSecond(0.52f), MetersPerSecond(0.49f)),
                    bestIndex = 0,
                    worstIndex = 1
                )
            }
        }
    }

    private fun assertColumnsSideBySide() {
        val cells: List<SemanticsNode> = headers.map { compose.onNodeWithText(it).fetchSemanticsNode() }
        cells.forEach { assertTrue("a column has room for its text", it.size.width > MIN_CELL_PX) }
        cells.zipWithNext { a, b ->
            assertTrue("columns do not overlap", a.positionInRoot.x + a.size.width <= b.positionInRoot.x + 1f)
        }
    }

    @Test
    fun `the score table has readable columns at the default font size`() {
        showTable(fontScale = 1f)
        assertColumnsSideBySide()
        compose.onNodeWithText("Score").assertIsDisplayed()
    }

    @Test
    fun `the score table has readable columns with large text`() {
        showTable(fontScale = 1.3f)
        assertColumnsSideBySide()
    }

    @Test
    fun `an issue shows how to correct it, a plain reading does not`() {
        val lean = FormIssue(Severity.WARNING, "Forward lean", "Keep your chest up")
        val pause = FormIssue(Severity.INFO, "Chest pause: 600 ms", "", scored = false)
        compose.setContent {
            FormIssuesSection(listOf(AggregateFormIssue(lean, listOf(4, 5)), AggregateFormIssue(pause, listOf(1))))
        }

        compose.onNodeWithText("Forward lean (reps 4, 5)", substring = true).assertIsDisplayed()
        compose.onNodeWithText("Try this: Keep your chest up").assertIsDisplayed()
        compose.onNodeWithText("Chest pause: 600 ms (rep 1)", substring = true).assertIsDisplayed()
        compose.onAllNodesWithText("Try this", substring = true).assertCountEquals(1)
    }

    @Test
    fun `without the camera a set can still be entered by hand`() {
        val manual = mutableStateOf(false)
        var logged: String? = null
        compose.setContent {
            NoCameraPanel(
                manual = manual.value,
                onToggleMode = { manual.value = !manual.value },
                manualEntry = {
                    androidx.compose.material3.Button(onClick = { logged = "set" }) {
                        androidx.compose.material3.Text("Log")
                    }
                },
                permissionButton = { androidx.compose.material3.Text("Grant") }
            )
        }

        compose.onNodeWithText("Grant").assertIsDisplayed()
        compose.onNodeWithText("By hand").performClick()
        compose.onNodeWithText("Log").performClick()

        assertTrue(logged == "set")
        compose.onAllNodesWithText("Grant").assertCountEquals(0)
    }

    private companion object {
        /** 20 dp at xhdpi: a collapsed column is 0. */
        const val MIN_CELL_PX = 40
    }
}
