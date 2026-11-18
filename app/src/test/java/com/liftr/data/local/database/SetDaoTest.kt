package com.liftr.data.local.database

import android.content.Context
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import com.liftr.data.local.database.entities.SetEntity
import com.liftr.data.local.database.entities.WorkoutEntity
import com.liftr.domain.model.ExerciseType
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

/** Runs the `SetDao` queries on an in-memory SQLite database, so the SQL filters are really executed. */
@RunWith(RobolectricTestRunner::class)
class SetDaoTest {

    private lateinit var db: LiftDatabase

    @Before
    fun setUp() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        db = Room.inMemoryDatabaseBuilder(context, LiftDatabase::class.java)
            .allowMainThreadQueries()
            .build()
    }

    @After
    fun tearDown() {
        db.close()
    }

    @Test
    fun `manual sets never become heaviest set or feed range queries`() = runBlocking {
        val workoutId = db.workoutDao().insertWorkout(WorkoutEntity(date = 1_000L, duration = 60L))
        val type = ExerciseType.BACK_SQUAT
        val setDao = db.setDao()
        val loggedId = setDao.insertSet(set(workoutId, type, weight = 100f, timestamp = 2_000L))
        val manualId = setDao.insertSet(
            set(workoutId, type, weight = 300f, timestamp = 3_000L, isManual = true).copy(exerciseName = "Curl")
        )

        assertEquals(loggedId, setDao.getHeaviestSet(type)?.id)
        assertEquals(loggedId, setDao.getHighestVolumeSet(type)?.id)
        assertEquals(listOf(100f), setDao.getDistinctWeights(type))
        assertEquals(listOf(loggedId), setDao.getSetsForExerciseInRange(type, 0L).map { it.id })
        assertEquals(listOf(loggedId), setDao.getAllSetsInRange(0L).map { it.id })
        assertEquals(listOf(loggedId), setDao.getRecentSetsForExercise(type, 10).first().map { it.id })
        // The manual set is stored, only the analytics queries skip it.
        assertNotNull(setDao.getSetsForWorkoutSync(workoutId).firstOrNull { it.id == manualId })
    }

    private fun set(
        workoutId: Long,
        type: ExerciseType,
        weight: Float,
        timestamp: Long,
        isManual: Boolean = false
    ) = SetEntity(
        workoutId = workoutId,
        exerciseType = type,
        weight = weight,
        targetReps = 5,
        completedReps = 5,
        avgVelocity = if (isManual) 0f else 0.5f,
        peakVelocity = if (isManual) 0f else 0.8f,
        timestamp = timestamp,
        isManual = isManual
    )
}
