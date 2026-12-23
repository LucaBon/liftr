package com.liftr.data.local.database

import android.content.Context
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import com.liftr.data.local.database.dao.SetFastestRep
import com.liftr.data.local.database.dao.SetTotals
import com.liftr.data.local.database.entities.RepEntity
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

    @Test
    fun `a manual set typed as a jump with a height never becomes the highest jump set`() = runBlocking {
        val workoutId = db.workoutDao().insertWorkout(WorkoutEntity(date = 1_000L, duration = 60L))
        val type = ExerciseType.VERTICAL_JUMP
        val setDao = db.setDao()
        val trackedId = setDao.insertSet(set(workoutId, type, weight = 0f, timestamp = 2_000L).copy(jumpHeight = 0.40f))
        setDao.insertSet(
            set(workoutId, type, weight = 0f, timestamp = 3_000L, isManual = true).copy(jumpHeight = 0.90f)
        )

        assertEquals(trackedId, setDao.getHighestJumpSet(type)?.id)
    }

    @Test
    fun `sets with the same timestamp come out in id order in the per-workout and the all-sets query`() = runBlocking {
        val setDao = db.setDao()
        val first = db.workoutDao().insertWorkout(WorkoutEntity(date = 1_000L, duration = 60L))
        val second = db.workoutDao().insertWorkout(WorkoutEntity(date = 2_000L, duration = 60L))
        val type = ExerciseType.BACK_SQUAT
        val ids = listOf(first, second, first, second, first).map {
            setDao.insertSet(set(it, type, weight = 20f, timestamp = 5_000L, isManual = true))
        }

        val all = setDao.getAllSetsSync()
        for (workoutId in listOf(first, second)) {
            val expected = ids.filter { id -> all.first { it.id == id }.workoutId == workoutId }
            assertEquals(expected, setDao.getSetsForWorkoutSync(workoutId).map { it.id })
            assertEquals(expected, all.filter { it.workoutId == workoutId }.map { it.id })
        }
    }

    @Test
    fun `totals count workouts, sets and reps of the range and exercise, skipping manual sets`() = runBlocking {
        val setDao = db.setDao()
        val workouts = (1L..12L).map { db.workoutDao().insertWorkout(WorkoutEntity(date = it, duration = 1L)) }
        // Twelve workouts of two squat sets each, a bench set in the first, and a manual set.
        workouts.forEachIndexed { i, id ->
            setDao.insertSet(set(id, ExerciseType.BACK_SQUAT, 100f, timestamp = 1_000L + i))
            setDao.insertSet(set(id, ExerciseType.BACK_SQUAT, 100f, timestamp = 1_000L + i))
        }
        setDao.insertSet(set(workouts[0], ExerciseType.BENCH_PRESS, 60f, timestamp = 1_000L))
        setDao.insertSet(set(workouts[0], ExerciseType.BACK_SQUAT, 20f, timestamp = 1_000L, isManual = true))

        setDao.insertSet(set(workouts[0], ExerciseType.BACK_SQUAT, 100f, timestamp = 1_000L).copy(completedReps = 0))

        val all = setDao.getTotals(0L)
        assertEquals(SetTotals(workouts = 12, sets = 25, reps = 125), all)
        val squat = ExerciseType.BACK_SQUAT
        assertEquals(SetTotals(workouts = 12, sets = 24, reps = 120), setDao.getTotalsForExercise(squat, 0L))
        val bench = setDao.getTotalsForExercise(ExerciseType.BENCH_PRESS, 0L)
        assertEquals(SetTotals(workouts = 1, sets = 1, reps = 5), bench)
        // Sets before the range start are not counted.
        assertEquals(SetTotals(workouts = 2, sets = 4, reps = 20), setDao.getTotalsForExercise(squat, 1_010L))
        assertEquals(SetTotals(0, 0, 0), setDao.getTotals(9_999L))
    }

    @Test
    fun `each tracked set gives the mean velocity of its fastest rep, oldest set first`() = runBlocking {
        val workoutId = db.workoutDao().insertWorkout(WorkoutEntity(date = 1_000L, duration = 60L))
        val type = ExerciseType.BACK_SQUAT
        val setDao = db.setDao()
        suspend fun insert(set: SetEntity, vararg velocities: Float) {
            val id = setDao.insertSet(set)
            db.repDao().insertReps(velocities.mapIndexed { i, v -> rep(id, i + 1, v) })
        }
        insert(set(workoutId, type, 100f, timestamp = 3_000L), 0.5f, 0.75f, 0.25f)
        insert(set(workoutId, type, 80f, timestamp = 2_000L), 0f, 1f)
        // None of these measures anything for the squat in the range.
        insert(set(workoutId, type, 60f, timestamp = 1_000L), 1.5f)
        insert(set(workoutId, type, 90f, timestamp = 2_500L), 0f)
        insert(set(workoutId, type, 90f, timestamp = 2_500L).copy(completedReps = 0), 0.5f)
        insert(set(workoutId, type, 90f, timestamp = 2_500L, isManual = true), 0.5f)
        insert(set(workoutId, ExerciseType.BENCH_PRESS, 90f, timestamp = 2_500L), 0.5f)
        insert(set(workoutId, type, 90f, timestamp = 2_500L))

        assertEquals(
            listOf(SetFastestRep(2_000L, 80f, 1f), SetFastestRep(3_000L, 100f, 0.75f)),
            setDao.getFastestRepPerSet(type, 2_000L)
        )
    }

    private fun rep(setId: Long, number: Int, velocity: Float) = RepEntity(
        setId = setId, repNumber = number, peakVelocity = 2f, avgVelocity = velocity,
        timeUnderTension = 0f, rangeOfMotion = 0f, startPosition = 0f, endPosition = 0f,
        eccentricDuration = 0f, concentricDuration = 0f, velocityProfile = emptyList(),
        positionProfile = emptyList(), timestamp = 0L
    )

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
