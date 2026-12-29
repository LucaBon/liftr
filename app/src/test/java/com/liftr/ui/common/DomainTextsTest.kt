package com.liftr.ui.common

import com.liftr.domain.model.CalibrationQuality
import com.liftr.domain.model.FormIssue
import com.liftr.domain.model.MeasurementIssueKind
import com.liftr.domain.model.PersonalRecordType
import com.liftr.domain.model.ScoreGrade
import com.liftr.domain.model.Severity
import com.liftr.domain.model.SquatDepthType
import com.liftr.domain.model.VbtZone
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import java.lang.reflect.Modifier

/** The texts of the domain's kinds and enums, in the language of the app. */
@RunWith(RobolectricTestRunner::class)
@Config(qualifiers = "it")
class DomainTextsTest {

    private val resources get() = RuntimeEnvironment.getApplication().resources

    private fun issue(kind: String, severity: Severity = Severity.WARNING) =
        FormIssue(severity, "English message", "English tip", kind = kind, value = 12f)

    /** Every kind constant declared by FormIssue, so that a new one cannot be forgotten here. */
    private val kinds: List<String> = FormIssue::class.java.declaredFields
        .filter { Modifier.isStatic(it.modifiers) && it.type == String::class.java }
        .map { it.isAccessible = true; it.get(null) as String }

    @Test
    fun `every kind of form issue has a message and a tip in Italian`() {
        assertTrue(kinds.size >= 18)
        kinds.forEach { kind ->
            Severity.values().forEach { severity ->
                val texts = issue(kind, severity).texts()
                assertNotNull(kind, texts)
                val raw = resources.getString(texts!!.messageRes)
                assertEquals("$kind shows its value", texts.showsValue, "%1$" in raw)
                assertFalse(resources.getString(texts.messageRes, 12f).contains('%'))
                val plainReading = kind == FormIssue.CHEST_PAUSE
                assertEquals("$kind: only a plain reading has no tip", plainReading, texts.tipRes == null)
            }
        }
    }

    @Test
    fun `a chest pause measured in milliseconds is told in seconds`() {
        val texts = issue(FormIssue.CHEST_PAUSE).texts()!!
        val shown = resources.getString(texts.messageRes, 600f * texts.valueScale)
        assertEquals("Pausa sul petto: %.1f s".format(0.6f), shown)
    }

    @Test
    fun `an unknown kind keeps the text it came with`() {
        assertNull(issue("something_new").texts())
    }

    @Test
    fun `enum values have texts of their own`() {
        fun distinct(name: String, ids: List<Int>) =
            assertEquals(name, ids.size, ids.map { resources.getString(it) }.toSet().size)
        distinct("grade", ScoreGrade.values().map { it.labelRes })
        distinct("speed zone", VbtZone.values().map { it.labelRes })
        distinct("depth", SquatDepthType.values().flatMap { listOf(it.labelRes, it.descriptionRes) })
        distinct("record", PersonalRecordType.values().map { it.labelRes })
        distinct("measurement", MeasurementIssueKind.values().map { it.labelRes })
        distinct("calibration", CalibrationQuality.values().mapNotNull { it.warningRes })
        assertNull(CalibrationQuality.OPTIMAL.warningRes)
    }

    @Test
    fun `built-in exercise names are suggested in Italian, typed ones as they are`() {
        assertEquals(
            listOf("Curl con bilanciere", "Trazioni", "Il mio esercizio"),
            suggestedExerciseNames(listOf("Barbell Curl", "Pull Up", "Il mio esercizio", "trazioni"), resources)
        )
    }
}
