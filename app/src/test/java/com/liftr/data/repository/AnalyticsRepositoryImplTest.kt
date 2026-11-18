package com.liftr.data.repository

import com.liftr.data.local.database.dao.RepDao
import com.liftr.data.local.database.dao.SetDao
import com.liftr.data.local.database.dao.WorkoutDao
import com.liftr.data.local.database.entities.RepEntity
import com.liftr.data.local.database.entities.SetEntity
import com.liftr.data.mapper.RepMapper
import com.liftr.data.mapper.SetMapper
import com.liftr.data.mapper.WorkoutMapper
import com.liftr.domain.model.ExerciseType
import com.liftr.domain.model.PersonalRecordType
import com.liftr.domain.model.RepJumpData
import com.liftr.domain.model.Set
import com.liftr.domain.value.Kilograms
import com.liftr.domain.value.Meters
import com.liftr.domain.value.MetersPerSecond
import com.liftr.domain.value.RepCount
import io.mockk.coEvery
import io.mockk.mockk
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** Which personal records a finished set earns against what the DAOs already hold. */
class AnalyticsRepositoryImplTest {

    private val setDao = mockk<SetDao>()
    private val repDao = mockk<RepDao>()
    private val repository = AnalyticsRepositoryImpl(
        setDao, repDao, mockk<WorkoutDao>(), SetMapper(), RepMapper(), WorkoutMapper()
    )

    private fun set(
        type: ExerciseType,
        weight: Float,
        reps: Int,
        peakVelocity: Float,
        jumpHeight: Float? = null
    ) = Set(
        workoutId = 1, exerciseType = type, weight = Kilograms(weight), targetReps = RepCount(reps),
        completedReps = RepCount(reps), avgVelocity = MetersPerSecond(peakVelocity / 2),
        peakVelocity = MetersPerSecond(peakVelocity), jumpHeight = jumpHeight?.let { Meters(it) },
        timestamp = 1_000L
    )

    private fun stored(type: ExerciseType, weight: Float, reps: Int, jumpHeight: Float? = null) = SetEntity(
        workoutId = 1, exerciseType = type, weight = weight, targetReps = reps, completedReps = reps,
        avgVelocity = 0f, peakVelocity = 0f, jumpHeight = jumpHeight, timestamp = 0L
    )

    private fun nothingStored(type: ExerciseType) {
        coEvery { setDao.getHeaviestSet(type) } returns null
        coEvery { setDao.getHighestVolumeSet(type) } returns null
        coEvery { setDao.getHighestJumpSet(type) } returns null
        coEvery { repDao.getFastestRep(type) } returns null
    }

    @Test
    fun `first set of an exercise is a PR for weight, speed and volume`() = runTest {
        nothingStored(ExerciseType.BACK_SQUAT)

        val records = repository.checkForNewPRs(
            ExerciseType.BACK_SQUAT, set(ExerciseType.BACK_SQUAT, weight = 100f, reps = 5, peakVelocity = 0.8f), 1234f
        )

        assertEquals(
            setOf(
                PersonalRecordType.HEAVIEST_SET,
                PersonalRecordType.FASTEST_REP,
                PersonalRecordType.HIGHEST_VOLUME_SET
            ),
            records.map { it.type }.toSet()
        )
        assertEquals(3, records.size)
        assertEquals(100f, records.first { it.type == PersonalRecordType.HEAVIEST_SET }.numericValue, 1e-4f)
        assertEquals(0.8f, records.first { it.type == PersonalRecordType.FASTEST_REP }.numericValue, 1e-4f)
        assertEquals(500f, records.first { it.type == PersonalRecordType.HIGHEST_VOLUME_SET }.numericValue, 1e-4f)
    }

    private fun storedFastestJump(peakVelocity: Float) = RepEntity(
        setId = 1, repNumber = 1, peakVelocity = peakVelocity, avgVelocity = peakVelocity / 2,
        timeUnderTension = 0f, rangeOfMotion = 0f, startPosition = 0f, endPosition = 0f,
        eccentricDuration = 0f, concentricDuration = 0f, velocityProfile = emptyList(),
        positionProfile = emptyList(), timestamp = 0L, jumpData = RepJumpData(30f)
    )

    // Open product question (owner): should jumps compete for FASTEST_REP on takeoff velocity?
    // If not, the check and the PR listing must change together.
    @Test
    fun `a vertical jump set earns best jump and fastest rep`() = runTest {
        // A real jump set carries its best takeoff velocity as the set's peak velocity.
        nothingStored(ExerciseType.VERTICAL_JUMP)
        coEvery { setDao.getHighestJumpSet(ExerciseType.VERTICAL_JUMP) } returns
            stored(ExerciseType.VERTICAL_JUMP, 0f, 3, jumpHeight = 0.30f)
        coEvery { repDao.getFastestRep(ExerciseType.VERTICAL_JUMP) } returns storedFastestJump(2.4f)

        val records = repository.checkForNewPRs(
            ExerciseType.VERTICAL_JUMP,
            set(ExerciseType.VERTICAL_JUMP, weight = 0f, reps = 3, peakVelocity = 2.5f, jumpHeight = 0.32f), 0f
        )

        assertEquals(
            setOf(PersonalRecordType.BEST_JUMP_HEIGHT, PersonalRecordType.FASTEST_REP),
            records.map { it.type }.toSet()
        )
        assertEquals(2, records.size)
        assertEquals(0.32f, records.first { it.type == PersonalRecordType.BEST_JUMP_HEIGHT }.numericValue, 1e-4f)
        assertEquals(2.5f, records.first { it.type == PersonalRecordType.FASTEST_REP }.numericValue, 1e-4f)
    }

    @Test
    fun `a lower jump earns nothing`() = runTest {
        nothingStored(ExerciseType.VERTICAL_JUMP)
        coEvery { setDao.getHighestJumpSet(ExerciseType.VERTICAL_JUMP) } returns
            stored(ExerciseType.VERTICAL_JUMP, 0f, 3, jumpHeight = 0.30f)
        coEvery { repDao.getFastestRep(ExerciseType.VERTICAL_JUMP) } returns storedFastestJump(2.4f)

        val records = repository.checkForNewPRs(
            ExerciseType.VERTICAL_JUMP,
            set(ExerciseType.VERTICAL_JUMP, weight = 0f, reps = 3, peakVelocity = 2.2f, jumpHeight = 0.25f), 0f
        )

        assertTrue("a slower, lower jump earns nothing: $records", records.isEmpty())
    }

    @Test
    fun `a loaded jump set earns best jump, heaviest set and fastest rep`() = runTest {
        nothingStored(ExerciseType.LOADED_JUMP)
        coEvery { setDao.getHeaviestSet(ExerciseType.LOADED_JUMP) } returns
            stored(ExerciseType.LOADED_JUMP, 20f, 3, jumpHeight = 0.22f)
        coEvery { setDao.getHighestJumpSet(ExerciseType.LOADED_JUMP) } returns
            stored(ExerciseType.LOADED_JUMP, 20f, 3, jumpHeight = 0.22f)
        coEvery { repDao.getFastestRep(ExerciseType.LOADED_JUMP) } returns storedFastestJump(2.0f)

        val records = repository.checkForNewPRs(
            ExerciseType.LOADED_JUMP,
            set(ExerciseType.LOADED_JUMP, weight = 30f, reps = 3, peakVelocity = 2.2f, jumpHeight = 0.25f), 0f
        )

        assertEquals(
            setOf(
                PersonalRecordType.BEST_JUMP_HEIGHT,
                PersonalRecordType.HEAVIEST_SET,
                PersonalRecordType.FASTEST_REP
            ),
            records.map { it.type }.toSet()
        )
        assertEquals(3, records.size)
    }

    @Test
    fun `bodyweight set never makes a heaviest-set PR`() = runTest {
        nothingStored(ExerciseType.AIR_SQUAT)

        val records = repository.checkForNewPRs(
            ExerciseType.AIR_SQUAT, set(ExerciseType.AIR_SQUAT, weight = 0f, reps = 20, peakVelocity = 0.9f), 0f
        )

        assertFalse(records.any { it.type == PersonalRecordType.HEAVIEST_SET })
        assertFalse(records.any { it.type == PersonalRecordType.HIGHEST_VOLUME_SET })
        assertEquals(listOf(PersonalRecordType.FASTEST_REP), records.map { it.type })
    }
}
