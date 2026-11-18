package com.liftr.data.repository

import android.content.Context
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import com.liftr.data.local.database.LiftDatabase
import com.liftr.data.local.database.entities.RepEntity
import com.liftr.data.local.database.entities.SetEntity
import com.liftr.data.local.database.entities.WorkoutEntity
import com.liftr.data.mapper.RepMapper
import com.liftr.data.mapper.SetMapper
import com.liftr.data.mapper.WorkoutMapper
import com.liftr.domain.model.CatchType
import com.liftr.domain.model.ExerciseType
import com.liftr.domain.model.PositionProfile
import com.liftr.domain.model.RepJumpData
import com.liftr.domain.model.VelocityProfile
import com.liftr.domain.model.Workout
import io.mockk.mockk
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import java.util.concurrent.CopyOnWriteArrayList

/**
 * Real SQLite (Robolectric): what the History list shows for tracked, manual and jump sets, and how
 * many SELECTs on workouts, sets and reps it takes to load N workouts.
 */
@RunWith(RobolectricTestRunner::class)
class WorkoutHistoryQueriesTest {

    private lateinit var db: LiftDatabase
    private lateinit var repository: WorkoutRepositoryImpl
    private val statements = CopyOnWriteArrayList<String>()

    @Before
    fun setUp() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        db = Room.inMemoryDatabaseBuilder(context, LiftDatabase::class.java)
            .allowMainThreadQueries()
            .setQueryCallback({ sql, _ -> statements += sql }, { it.run() })
            .build()
        repository = WorkoutRepositoryImpl(
            database = db,
            workoutDao = db.workoutDao(),
            setDao = db.setDao(),
            repDao = db.repDao(),
            mapper = WorkoutMapper(),
            setMapper = SetMapper(),
            repMapper = RepMapper(),
            logger = mockk(relaxed = true),
            mappingDispatcher = Dispatchers.Default
        )
    }

    @After
    fun tearDown() {
        db.close()
    }

    /** Every field a History or Home card reads. */
    private data class Shown(
        val id: Long,
        val date: Long,
        val notes: String,
        val sets: List<ShownSet>
    )

    private data class ShownSet(
        val id: Long,
        val type: ExerciseType,
        val name: String?,
        val weight: Float,
        val completedReps: Int,
        val avgVelocity: Float,
        val peakVelocity: Float,
        val jumpHeight: Float?,
        val isManual: Boolean,
        val notes: String,
        val reps: List<ShownRep>
    )

    private data class ShownRep(
        val number: Int,
        val avg: Float,
        val peak: Float,
        val catchType: CatchType?,
        val meanEccentric: Float?,
        val bottomPauseMs: Long?
    )

    private fun shown(w: Workout) = Shown(
        w.id, w.date.time, w.notes,
        w.sets.map { s ->
            ShownSet(
                s.id, s.exerciseType, s.exerciseName, s.weight.value, s.completedReps.value,
                s.avgVelocity.value, s.peakVelocity.value, s.jumpHeight?.value, s.isManual, s.notes,
                s.reps.map { r ->
                    ShownRep(
                        r.repNumber, r.avgVelocity.value, r.peakVelocity.value, r.catchType,
                        r.meanEccentricVelocity, r.bottomPauseMs
                    )
                }
            )
        }
    )

    private suspend fun seed(count: Int) {
        for (i in 1..count) {
            val workoutId = db.workoutDao().insertWorkout(
                WorkoutEntity(date = 1_000L * i, duration = 60L, notes = "note $i")
            )
            // Tracked squat with two reps (squat video analysis fields).
            val squat = db.setDao().insertSet(
                set(workoutId, ExerciseType.BACK_SQUAT, 100f + i, 2_000L, completed = 2, avg = 0.5f, peak = 0.8f)
            )
            db.repDao().insertReps(
                listOf(
                    rep(squat, 1, avg = 0.51f, peak = 0.81f, ecc = 0.4f, pause = 700L),
                    rep(squat, 2, avg = 0.49f, peak = 0.79f, ecc = 0.45f, pause = null)
                )
            )
            // Tracked snatch rep with a catch type.
            val snatch = db.setDao().insertSet(
                set(workoutId, ExerciseType.SNATCH, 60f, 2_500L, completed = 1, avg = 1.1f, peak = 1.6f)
            )
            db.repDao().insertReps(listOf(rep(snatch, 1, avg = 1.1f, peak = 1.6f, catchType = CatchType.POWER)))
            // Manual accessory set: stored without reps.
            db.setDao().insertSet(
                set(workoutId, ExerciseType.BACK_SQUAT, 20f, 3_000L, completed = 12, avg = 0f, peak = 0f, manual = true)
                    .copy(exerciseName = "Curl", notes = "slow")
            )
            // Jump set with a jump height and the JSON jump data on its reps.
            val jump = db.setDao().insertSet(
                set(workoutId, ExerciseType.VERTICAL_JUMP, 0f, 4_000L, completed = 2, avg = 2.1f, peak = 2.6f)
                    .copy(jumpHeight = 0.42f + i / 100f, avgPower = 3000f)
            )
            db.repDao().insertReps(
                listOf(
                    rep(jump, 1, avg = 2.0f, peak = 2.5f, jumpData = RepJumpData(flightHeightCm = 41f)),
                    rep(jump, 2, avg = 2.2f, peak = 2.7f, jumpData = RepJumpData(flightHeightCm = 43f))
                )
            )
        }
    }

    @Suppress("LongParameterList")
    private fun set(
        workoutId: Long,
        type: ExerciseType,
        weight: Float,
        timestamp: Long,
        completed: Int,
        avg: Float,
        peak: Float,
        manual: Boolean = false
    ) = SetEntity(
        workoutId = workoutId, exerciseType = type, weight = weight, targetReps = completed + 1,
        completedReps = completed, avgPower = 1234f + completed, avgVelocity = avg, peakVelocity = peak,
        timestamp = timestamp, isManual = manual
    )

    @Suppress("LongParameterList")
    private fun rep(
        setId: Long,
        number: Int,
        avg: Float,
        peak: Float,
        ecc: Float? = null,
        pause: Long? = null,
        catchType: CatchType? = null,
        jumpData: RepJumpData? = null
    ) = RepEntity(
        setId = setId, repNumber = number, peakVelocity = peak, avgVelocity = avg,
        timeUnderTension = 1.5f + number, rangeOfMotion = 0.51f + number / 100f,
        startPosition = 1.1f + number / 10f, endPosition = 0.4f + number / 10f,
        eccentricDuration = 0.8f + number / 10f, concentricDuration = 0.7f + number / 10f,
        velocityProfile = listOf(VelocityProfile(1L, 0.5f)), positionProfile = listOf(PositionProfile(1L, 0.9f)),
        timestamp = 5_000L + number, qualityScore = 70 + number, jumpData = jumpData, catchType = catchType,
        meanEccentricVelocity = ecc, bottomPauseMs = pause,
        depthScore = 21 + number, barPathScore = 22 + number, tempoScore = 23 + number, formScore = 24 + number
    )

    private suspend fun load(source: (WorkoutRepositoryImpl) -> Flow<List<Workout>>): List<Workout> =
        source(repository).first()

    private fun workoutQueryCount(): Int =
        statements.count { Regex("""FROM\s+`?(workouts|sets|reps)`?\b""", RegexOption.IGNORE_CASE).containsMatchIn(it) }

    private val history: (WorkoutRepositoryImpl) -> Flow<List<Workout>> = { it.getWorkouts() }
    private val summaries: (WorkoutRepositoryImpl) -> Flow<List<Workout>> = { it.getWorkoutSummaries() }

    @Test
    fun `history shows the same reps velocities jump heights and rep lines for tracked manual and jump sets`() =
        runBlocking {
            seed(2)
            assertHistoryContent(load(history).map(::shown))
        }

    @Test
    fun `summaries show the same content as the full load and leave the heavy rep columns empty`() = runBlocking {
        seed(2)
        val summaryWorkouts = load(summaries)

        assertHistoryContent(summaryWorkouts.map(::shown))
        assertEquals(load(history).map(::shown), summaryWorkouts.map(::shown))
        // Whole objects: the full load with the heavy rep columns dropped.
        val expected = load(history).map { w ->
            w.copy(sets = w.sets.map { s ->
                s.copy(
                    reps = s.reps.map {
                        it.copy(velocityProfile = emptyList(), positionProfile = emptyList(), jump = null)
                    }
                )
            })
        }
        assertEquals(expected, summaryWorkouts)
        val parts = summaryWorkouts.flatMap { it.sets }.flatMap { it.reps }.map { it.scoreParts }
        assertEquals(true, parts.isNotEmpty() && parts.all { it != null })
        val reps = summaryWorkouts.flatMap { it.sets }.flatMap { it.reps }
        assertEquals(true, reps.isNotEmpty())
        assertEquals(true, reps.all { it.velocityProfile.isEmpty() && it.positionProfile.isEmpty() && it.jump == null })
    }

    @Test
    fun `summaries of no workouts is empty and reads nothing else`() = runBlocking {
        statements.clear()
        assertEquals(emptyList<Workout>(), load(summaries))
        assertEquals(1, workoutQueryCount())
    }

    @Test
    fun `summaries query count is constant for 1, 3 and 10 workouts`() = runBlocking {
        val counts = listOf(1, 3, 10).associateWith { n ->
            db.clearAllTables()
            seed(n)
            statements.clear()
            assertEquals(n, load(summaries).size)
            workoutQueryCount()
        }
        println("Summaries SELECTs on workouts/sets/reps for N workouts: $counts")
        assertEquals(mapOf(1 to 3, 3 to 3, 10 to 3), counts)
    }

    @Test
    fun `latest workout and count take a constant number of queries and show the newest workout`() = runBlocking {
        val counts = listOf(1, 3, 10).associateWith { n ->
            db.clearAllTables()
            seed(n)
            statements.clear()
            val latest = repository.getLatestWorkout().first()
            assertEquals(n, repository.getWorkoutCount().first())
            assertEquals(1000L * n, latest?.date?.time)
            assertEquals(4, latest?.sets?.size)
            assertEquals(true, latest?.sets?.all { it.reps.isEmpty() })
            workoutQueryCount()
        }
        println("Home SELECTs on workouts/sets/reps for N workouts: $counts")
        assertEquals(mapOf(1 to 3, 3 to 3, 10 to 3), counts)
    }

    private fun assertHistoryContent(result: List<Shown>) {

        // Newest first; sets by timestamp.
        assertEquals(listOf(2000L, 1000L), result.map { it.date })
        val w2 = result[0]
        assertEquals("note 2", w2.notes)
        assertEquals(
            listOf(
                ShownSet(
                    id = w2.sets[0].id, type = ExerciseType.BACK_SQUAT, name = null, weight = 102f,
                    completedReps = 2, avgVelocity = 0.5f, peakVelocity = 0.8f, jumpHeight = null,
                    isManual = false, notes = "",
                    reps = listOf(
                        ShownRep(1, 0.51f, 0.81f, null, 0.4f, 700L),
                        ShownRep(2, 0.49f, 0.79f, null, 0.45f, null)
                    )
                ),
                ShownSet(
                    id = w2.sets[1].id, type = ExerciseType.SNATCH, name = null, weight = 60f,
                    completedReps = 1, avgVelocity = 1.1f, peakVelocity = 1.6f, jumpHeight = null,
                    isManual = false, notes = "",
                    reps = listOf(ShownRep(1, 1.1f, 1.6f, CatchType.POWER, null, null))
                ),
                ShownSet(
                    id = w2.sets[2].id, type = ExerciseType.BACK_SQUAT, name = "Curl", weight = 20f,
                    completedReps = 12, avgVelocity = 0f, peakVelocity = 0f, jumpHeight = null,
                    isManual = true, notes = "slow", reps = emptyList()
                ),
                ShownSet(
                    id = w2.sets[3].id, type = ExerciseType.VERTICAL_JUMP, name = null, weight = 0f,
                    completedReps = 2, avgVelocity = 2.1f, peakVelocity = 2.6f, jumpHeight = 0.44f,
                    isManual = false, notes = "",
                    reps = listOf(
                        ShownRep(1, 2.0f, 2.5f, null, null, null),
                        ShownRep(2, 2.2f, 2.7f, null, null, null)
                    )
                )
            ),
            w2.sets
        )
        assertEquals(listOf(101f, 60f, 20f, 0f), result[1].sets.map { it.weight })
        assertEquals(0.43f, result[1].sets[3].jumpHeight!!, 1e-6f)
    }
}
