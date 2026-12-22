package com.liftr.data.repository

import android.content.Context
import com.liftr.data.mapper.RepMapper
import com.liftr.data.mapper.SetMapper
import com.liftr.domain.model.ExerciseType
import com.liftr.domain.model.Rep
import com.liftr.domain.model.RepJumpData
import com.liftr.domain.model.RepScoreParts
import com.liftr.domain.model.Set
import com.liftr.domain.model.WorkoutDraft
import com.liftr.domain.value.Kilograms
import com.liftr.domain.value.Meters
import com.liftr.domain.value.MetersPerSecond
import com.liftr.domain.value.RepCount
import io.mockk.every
import io.mockk.mockk
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File

class WorkoutDraftRepositoryImplTest {

    @get:Rule val temp = TemporaryFolder()
    private val context = mockk<Context>()

    @Before
    fun setUp() {
        every { context.noBackupFilesDir } answers { temp.root }
    }

    /** A fresh instance, as after the app was killed. */
    private fun repository() = WorkoutDraftRepositoryImpl(context, SetMapper(), RepMapper(), mockk(relaxed = true))

    private fun rep(peak: Float = 0.7f) = Rep(
        setId = 0, repNumber = 1, peakVelocity = MetersPerSecond(peak), avgVelocity = MetersPerSecond(0.5f),
        timeUnderTension = 2.4f, rangeOfMotion = Meters(0.6f), startPosition = Meters(0f), endPosition = Meters(0f),
        eccentricDuration = 1.2f, concentricDuration = 0.9f,
        velocityProfile = emptyList(), positionProfile = emptyList(),
        timestamp = 5_000, qualityScore = 88, jump = RepJumpData(41.5f), scoreParts = RepScoreParts(28, 18, 16, 26),
        meanEccentricVelocity = 0.5f, bottomPauseMs = 300
    )

    private fun draft(vararg weights: Float) = WorkoutDraft(
        startedAtMs = 1_000,
        sets = weights.map {
            Set(
                workoutId = 0, exerciseType = ExerciseType.LOADED_JUMP, weight = Kilograms(it),
                targetReps = RepCount(5), completedReps = RepCount(1), avgVelocity = MetersPerSecond(0.5f),
                peakVelocity = MetersPerSecond(0.7f), jumpHeight = Meters(0.415f), timestamp = 5_000,
                notes = "belt", reps = listOf(rep())
            )
        } + Set(
            workoutId = 0, exerciseType = ExerciseType.BACK_SQUAT, weight = Kilograms(22.5f),
            targetReps = RepCount(10), completedReps = RepCount(10), avgVelocity = MetersPerSecond(0f),
            peakVelocity = MetersPerSecond(0f), timestamp = 6_000,
            isManual = true, exerciseName = "Curl \u00e0 la \"barre\""
        )
    )

    @Test
    fun `a draft comes back whole after the app is killed`() = runBlocking {
        repository().save(draft(20f))

        assertEquals(draft(20f), repository().load())
    }

    @Test
    fun `saving again replaces the draft`() = runBlocking {
        repository().save(draft(20f))
        repository().save(draft(20f, 25f))

        assertEquals(draft(20f, 25f), repository().load())
        assertEquals(listOf("workout_draft.json"), temp.root.list()!!.toList())
    }

    @Test
    fun `nothing stored, cleared or unreadable reads as no draft`() = runBlocking {
        assertNull(repository().load())

        repository().save(draft(20f))
        repository().clear()
        assertNull(repository().load())
        repository().clear()

        File(temp.root, "workout_draft.json").writeText("{ half a fi")
        assertNull(repository().load())
    }

    @Test
    fun `a NaN measurement does not lose the draft`() = runBlocking {
        val draft = draft(20f).let { d -> d.copy(sets = d.sets.map { it.copy(reps = listOf(rep(peak = Float.NaN))) }) }

        repository().save(draft)

        assertTrue(repository().load()!!.sets.first().reps.single().peakVelocity.value.isNaN())
    }
}
