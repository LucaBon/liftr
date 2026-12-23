package com.liftr.data.local.database.dao

import androidx.room.*
import com.liftr.data.local.database.entities.SetEntity
import com.liftr.domain.model.ExerciseType
import kotlinx.coroutines.flow.Flow

/** Counts over a range of tracked sets: distinct workouts, sets, and completed reps. */
data class SetTotals(val workouts: Int, val sets: Int, val reps: Int)

/** A tracked set's load and the mean velocity of its fastest rep. */
data class SetFastestRep(val timestamp: Long, val weight: Float, val velocity: Float)

@Dao
interface SetDao {
    @Insert
    suspend fun insertSet(set: SetEntity): Long

    @Query("SELECT * FROM sets WHERE workoutId = :workoutId")
    fun getSetsForWorkout(workoutId: Long): Flow<List<SetEntity>>

    @Query("SELECT * FROM sets WHERE workoutId = :workoutId ORDER BY timestamp ASC, id ASC")
    suspend fun getSetsForWorkoutSync(workoutId: Long): List<SetEntity>

    /** All sets of all workouts, so a list of workouts loads its sets with one query. */
    @Query("SELECT * FROM sets ORDER BY workoutId ASC, timestamp ASC, id ASC")
    suspend fun getAllSetsSync(): List<SetEntity>

    @Query("""
        SELECT * FROM sets
        WHERE exerciseType = :exerciseType AND isManual = 0
        ORDER BY timestamp DESC LIMIT :limit
    """)
    fun getRecentSetsForExercise(exerciseType: ExerciseType, limit: Int): Flow<List<SetEntity>>

    @Update
    suspend fun updateSet(set: SetEntity)

    // Analytics queries
    //
    // All of these are keyed by exerciseType, so they must exclude manual sets:
    // manually logged accessory work is stored with a placeholder exerciseType
    // (see LogManualSetUseCase) and zero velocities. Including it would credit
    // accessory lifts as PRs for the placeholder exercise and feed 0 m/s points
    // into the load-velocity regression.

    @Query("""
        SELECT * FROM sets
        WHERE exerciseType = :exerciseType AND isManual = 0 AND timestamp >= :fromTimestamp
        ORDER BY timestamp ASC
    """)
    suspend fun getSetsForExerciseInRange(exerciseType: ExerciseType, fromTimestamp: Long): List<SetEntity>

    /**
     * The rep with the highest mean velocity of each set, oldest set first. Reps without
     * a velocity are no measurement; a set with none of them measured is left out.
     */
    @Query("""
        SELECT s.timestamp AS timestamp, s.weight AS weight, MAX(r.avgVelocity) AS velocity
        FROM sets s INNER JOIN reps r ON r.setId = s.id
        WHERE s.exerciseType = :exerciseType AND s.isManual = 0 AND s.completedReps > 0
              AND s.timestamp >= :fromTimestamp AND r.avgVelocity > 0
        GROUP BY s.id
        ORDER BY s.timestamp ASC, s.id ASC
    """)
    suspend fun getFastestRepPerSet(exerciseType: ExerciseType, fromTimestamp: Long): List<SetFastestRep>

    @Query("""
        SELECT COUNT(DISTINCT workoutId) AS workouts, COUNT(*) AS sets,
               COALESCE(SUM(completedReps), 0) AS reps
        FROM sets WHERE isManual = 0 AND completedReps > 0 AND timestamp >= :fromTimestamp
    """)
    suspend fun getTotals(fromTimestamp: Long): SetTotals

    @Query("""
        SELECT COUNT(DISTINCT workoutId) AS workouts, COUNT(*) AS sets,
               COALESCE(SUM(completedReps), 0) AS reps
        FROM sets WHERE exerciseType = :exerciseType AND isManual = 0 AND completedReps > 0 AND timestamp >= :fromTimestamp
    """)
    suspend fun getTotalsForExercise(exerciseType: ExerciseType, fromTimestamp: Long): SetTotals

    @Query("SELECT * FROM sets WHERE isManual = 0 AND timestamp >= :fromTimestamp ORDER BY timestamp ASC")
    suspend fun getAllSetsInRange(fromTimestamp: Long): List<SetEntity>

    @Query("""
        SELECT * FROM sets
        WHERE exerciseType = :exerciseType AND isManual = 0
        ORDER BY weight DESC LIMIT 1
    """)
    suspend fun getHeaviestSet(exerciseType: ExerciseType): SetEntity?

    @Query("""
        SELECT * FROM sets
        WHERE exerciseType = :exerciseType AND isManual = 0 AND jumpHeight IS NOT NULL
        ORDER BY jumpHeight DESC LIMIT 1
    """)
    suspend fun getHighestJumpSet(exerciseType: ExerciseType): SetEntity?

    @Query("""
        SELECT * FROM sets
        WHERE exerciseType = :exerciseType AND isManual = 0
        ORDER BY (weight * completedReps) DESC LIMIT 1
    """)
    suspend fun getHighestVolumeSet(exerciseType: ExerciseType): SetEntity?

    @Query("""
        SELECT DISTINCT weight FROM sets
        WHERE exerciseType = :exerciseType AND isManual = 0
        ORDER BY weight ASC
    """)
    suspend fun getDistinctWeights(exerciseType: ExerciseType): List<Float>
}
