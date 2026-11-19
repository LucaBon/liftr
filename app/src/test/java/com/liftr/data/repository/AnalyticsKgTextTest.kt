package com.liftr.data.repository

import com.liftr.data.local.database.dao.RepDao
import com.liftr.data.local.database.dao.SetDao
import com.liftr.data.local.database.dao.WorkoutDao
import com.liftr.data.local.database.entities.SetEntity
import com.liftr.data.mapper.RepMapper
import com.liftr.data.mapper.SetMapper
import com.liftr.data.mapper.WorkoutMapper
import com.liftr.domain.model.ExerciseType
import com.liftr.domain.model.PersonalRecordType
import com.liftr.domain.model.Set
import com.liftr.domain.value.Kilograms
import com.liftr.domain.value.MetersPerSecond
import com.liftr.domain.value.RepCount
import io.mockk.coEvery
import io.mockk.mockk
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Test

/** The kilogram text analytics builds must not truncate a 102.5 kg set. */
class AnalyticsKgTextTest {

    private val setDao = mockk<SetDao>()
    private val repDao = mockk<RepDao>()
    private val repository = AnalyticsRepositoryImpl(
        setDao, repDao, mockk<WorkoutDao>(), SetMapper(), RepMapper(), WorkoutMapper()
    )

    @Test
    fun `new heaviest set and volume records keep the half kilo`() = runTest {
        val type = ExerciseType.BACK_SQUAT
        coEvery { setDao.getHeaviestSet(type) } returns null
        coEvery { setDao.getHighestVolumeSet(type) } returns null
        coEvery { repDao.getFastestRep(type) } returns null
        val set = Set(
            workoutId = 1, exerciseType = type, weight = Kilograms(102.5f), targetReps = RepCount(5),
            completedReps = RepCount(5), avgVelocity = MetersPerSecond(0.4f),
            peakVelocity = MetersPerSecond(0.8f), timestamp = 1L
        )

        val records = repository.checkForNewPRs(type, set, 1234f).associateBy { it.type }

        assertEquals("102.5 kg x 5", records[PersonalRecordType.HEAVIEST_SET]!!.value)
        assertEquals("512.5 kg", records[PersonalRecordType.HIGHEST_VOLUME_SET]!!.value)
    }

    @Test
    fun `stored heaviest set record keeps the half kilo`() = runTest {
        val type = ExerciseType.BACK_SQUAT
        val entity = SetEntity(
            workoutId = 1, exerciseType = type, weight = 102.5f, targetReps = 3, completedReps = 3,
            avgVelocity = 0f, peakVelocity = 0f, timestamp = 0L
        )
        coEvery { setDao.getHeaviestSet(type) } returns entity
        coEvery { setDao.getHighestVolumeSet(type) } returns entity
        coEvery { setDao.getHighestJumpSet(type) } returns null
        coEvery { setDao.getSetsForExerciseInRange(type, 0L) } returns emptyList()
        coEvery { repDao.getFastestRep(type) } returns null
        coEvery { repDao.getBestQualityRep(type) } returns null

        val records = repository.getPersonalRecords(type).associateBy { it.type }

        assertEquals("102.5 kg x 3", records[PersonalRecordType.HEAVIEST_SET]!!.value)
        assertEquals("307.5 kg", records[PersonalRecordType.HIGHEST_VOLUME_SET]!!.value)
    }
}
