package com.liftr.ui.screens.workout

import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import com.liftr.domain.model.AggregateFormIssue
import com.liftr.domain.model.BarTrackSource
import com.liftr.domain.model.CameraView
import com.liftr.domain.model.ExerciseType
import com.liftr.domain.model.FormIssue
import com.liftr.domain.model.RepQualityScore
import com.liftr.domain.model.SetSummary
import com.liftr.domain.model.Severity
import com.liftr.domain.model.aggregateFormIssues
import com.liftr.domain.value.Kilograms
import com.liftr.domain.value.Meters
import com.liftr.domain.value.MetersPerSecond
import com.liftr.domain.value.RepCount
import com.liftr.ui.theme.LiftrTheme
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/** The first view of the set summary, in Italian on a 360x800 dp phone, and what opens from it. */
@RunWith(RobolectricTestRunner::class)
@Config(qualifiers = "it-w360dp-h800dp-xhdpi")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class SetSummaryComposeTest {

    @get:Rule
    val compose = createComposeRule()

    private var closed = 0

    /** [SHEET_TOP] is what the sheet's handle and the status bar take. */
    private fun show(summary: SetSummary, fontScale: Float = 1.3f) = compose.setContent {
        LiftrTheme {
            CompositionLocalProvider(LocalDensity provides Density(LocalDensity.current.density, fontScale)) {
                SetSummaryContent(
                    summary,
                    onDismiss = { closed++ },
                    modifier = Modifier.fillMaxSize().padding(top = SHEET_TOP),
                    plateNotice = if (summary.barIsEstimated) {
                        { PlateNotFoundNotice(null, loadPlateFrame = { null }, onPlateTapped = {}) }
                    } else null
                )
            }
        }
    }

    private val lean = FormIssue(Severity.WARNING, "lean", "tip", FormIssue.TORSO_ANGLE, value = 41f)

    private val scores = listOf(
        RepQualityScore(88, 30, 17, 15, 26, depthAchieved = true, formIssues = emptyList()),
        RepQualityScore(66, 14, 14, 12, 22, depthAchieved = false, formIssues = listOf(lean)),
        RepQualityScore(35, 4, 14, 10, 7, depthAchieved = false, formIssues = listOf(lean))
    )

    private val squat = SetSummary(
        exerciseType = ExerciseType.BACK_SQUAT,
        weight = Kilograms(100f),
        targetReps = RepCount(5),
        completedReps = RepCount(3),
        repScores = scores,
        repVelocities = listOf(.6f, .5f, .4f).map(::MetersPerSecond),
        avgVelocity = MetersPerSecond(.5f),
        peakVelocity = MetersPerSecond(.9f),
        velocityLossPercent = .33f,
        overallScore = 63,
        bestRepIndex = 0,
        worstRepIndex = 2,
        aggregateFormIssues = aggregateFormIssues(scores),
        cameraView = CameraView.SIDE
    )

    private fun assertShown(vararg texts: String) =
        texts.forEach { compose.onNodeWithText(it, useUnmergedTree = true).assertIsDisplayed() }

    private fun assertAbsent(vararg texts: String) =
        texts.forEach { compose.onAllNodesWithText(it, useUnmergedTree = true).assertCountEquals(0) }

    private fun openDetails() {
        compose.onNodeWithText("Dettagli").performScrollTo().performClick()
    }

    @Test
    fun `the score, the best thing and the one to correct fit without scrolling`() {
        show(squat)
        assertShown(
            "63/100",
            "Discreto",
            "Su 100. Contano: profondità, traiettoria, ritmo, tecnica.",
            "La ripetizione 1, con 88 punti",
            "La discesa non è abbastanza profonda (ripetizioni 2, 3)",
            "Prova così: Scendi di più prima di risalire. Se non riesci, usa meno peso.",
            "1 altro consiglio nei dettagli",
            "Dettagli",
            "Chiudi"
        )
        assertAbsent("Rip.", "VELOCITÀ MEDIA")
    }

    @Test
    fun `the details have the tables, with marks explained and grades in words`() {
        show(squat)
        openDetails()
        listOf("88 ★\nBuono", "35 ▼\nDa rivedere", "30 ✓").forEach {
            compose.onNodeWithText(it, useUnmergedTree = true).assertExists()
        }
        listOf("VELOCITÀ MEDIA", "★ ripetizione migliore", "▼ ripetizione peggiore", "✓ profondità raggiunta").forEach {
            compose.onNodeWithText(it, useUnmergedTree = true).performScrollTo().assertIsDisplayed()
        }
        assertShown("Chiudi")
        compose.onNodeWithText("Chiudi").performClick()
        assertEquals(1, closed)
    }

    @Test
    fun `a set filmed from the front says so and gives no advice`() {
        show(squat.copy(cameraView = CameraView.FRONT, barTrackSource = BarTrackSource.LANDMARKS))
        assertShown(
            "Ripresa frontale: tecnica e punteggi possono essere sbagliati. Filma di lato.",
            "63/100",
            "Disco non trovato — velocità stimate dal corpo"
        )
        assertAbsent("La cosa migliore", "Da correggere")
    }

    @Test
    fun `a set without reps has no score to read`() {
        show(squat.copy(completedReps = RepCount(0), repScores = emptyList(), overallScore = 0))
        assertShown("Nessuna ripetizione trovata: controlla che si vedano tutto il corpo e il bilanciere", "Chiudi")
        assertAbsent("0/100", "Dettagli", "La cosa migliore", "Da correggere")
    }

    @Test
    fun `jumps show their heights instead of a score`() {
        val landing = FormIssue(Severity.WARNING, "stiff", "tip", FormIssue.STIFF_LANDING, value = 24f)
        show(
            squat.copy(
                exerciseType = ExerciseType.VERTICAL_JUMP,
                repScores = emptyList(),
                overallScore = 0,
                aggregateFormIssues = listOf(AggregateFormIssue(landing, listOf(2))),
                repJumpHeights = listOf(.38f, .41f, .35f).map(::Meters)
            )
        )
        assertShown("SALTO MIGLIORE", "41 cm", "38 cm", "Da correggere")
        assertAbsent("0/100", "La cosa migliore")
        openDetails()
        compose.onNodeWithText("Salto 3").performScrollTo().assertIsDisplayed()
    }

    private companion object {
        val SHEET_TOP = 72.dp
    }
}
