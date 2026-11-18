package com.liftr.data.local.database

import androidx.room.testing.MigrationTestHelper
import androidx.test.platform.app.InstrumentationRegistry
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

/**
 * Runs the shipped migrations as real SQL on SQLite and lets Room validate the result against the
 * exported schema JSON. [MigrationChainTest] and [MigrationSchemaParityTest] only compare SQL text.
 */
@RunWith(RobolectricTestRunner::class)
class MigrationSqlTest {

    @get:Rule
    val helper = MigrationTestHelper(
        InstrumentationRegistry.getInstrumentation(),
        LiftDatabase::class.java
    )

    @Test
    fun `migrate 3 to 7 preserves a rep row and validates against schema 7`() {
        helper.createDatabase(DB_NAME, 3).use { db ->
            db.execSQL(
                "INSERT INTO workouts (id, date, duration, notes, createdAt) VALUES (1, 1000, 60, '', 1000)"
            )
            db.execSQL(
                "INSERT INTO sets (id, workoutId, exerciseType, weight, targetReps, completedReps, " +
                    "avgVelocity, peakVelocity, timestamp, notes, isManual) " +
                    "VALUES (1, 1, 'BACK_SQUAT', 100.0, 5, 5, 0.5, 0.8, 2000, '', 0)"
            )
            db.execSQL(
                "INSERT INTO reps (id, setId, repNumber, peakVelocity, avgVelocity, timeUnderTension, " +
                    "rangeOfMotion, startPosition, endPosition, eccentricDuration, concentricDuration, " +
                    "velocityProfile, positionProfile, timestamp, qualityScore) " +
                    "VALUES (7, 1, 2, 0.9, 0.55, 1.5, 0.45, 0.1, 0.55, 0.8, 0.7, '[]', '[]', 3000, 88)"
            )
        }

        val migrated = helper.runMigrationsAndValidate(DB_NAME, 7, true, *LiftDatabase.ALL_MIGRATIONS)

        migrated.query("SELECT * FROM reps WHERE id = 7").use { c ->
            assertEquals(1, c.count)
            c.moveToFirst()
            assertEquals(1L, c.getLong(c.getColumnIndexOrThrow("setId")))
            assertEquals(2, c.getInt(c.getColumnIndexOrThrow("repNumber")))
            assertEquals(0.9, c.getDouble(c.getColumnIndexOrThrow("peakVelocity")), 1e-6)
            assertEquals(88, c.getInt(c.getColumnIndexOrThrow("qualityScore")))
            assertNull(c.getString(c.getColumnIndexOrThrow("jumpData")))
            listOf("depthScore", "barPathScore", "tempoScore", "formScore").forEach {
                assertNull(it, c.getString(c.getColumnIndexOrThrow(it)))
            }
            assertNull(c.getString(c.getColumnIndexOrThrow("catchType")))
            assertNull(c.getString(c.getColumnIndexOrThrow("meanEccentricVelocity")))
            assertNull(c.getString(c.getColumnIndexOrThrow("bottomPauseMs")))
        }
        migrated.query("SELECT isManual, exerciseName FROM sets WHERE id = 1").use { c ->
            c.moveToFirst()
            assertEquals(0, c.getInt(0))
            assertNull(c.getString(1))
        }
    }

    private companion object {
        const val DB_NAME = "migration-sql-test"
    }
}
