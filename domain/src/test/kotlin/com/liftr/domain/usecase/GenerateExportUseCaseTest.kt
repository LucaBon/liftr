package com.liftr.domain.usecase

import com.liftr.domain.model.CatchType
import com.liftr.domain.model.ExerciseType
import com.liftr.domain.model.ExportConfig
import com.liftr.domain.model.ExportFormat
import com.liftr.domain.model.Rep
import com.liftr.domain.model.RepJumpData
import com.liftr.domain.model.RepScoreParts
import com.liftr.domain.model.Set
import com.liftr.domain.model.Workout
import com.liftr.domain.repository.WorkoutRepository
import com.liftr.domain.value.Kilograms
import com.liftr.domain.value.Meters
import com.liftr.domain.value.MetersPerSecond
import com.liftr.domain.value.RepCount
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.float
import kotlinx.serialization.json.int
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import java.time.Instant
import java.util.Date
import java.util.TimeZone

class GenerateExportUseCaseTest {

    private lateinit var repository: FakeWorkoutRepository
    private lateinit var useCase: GenerateExportUseCase

    @Before
    fun setUp() {
        repository = FakeWorkoutRepository()
        useCase = GenerateExportUseCase(repository)
    }

    @Test
    fun `csv sets export includes header and one row per set`() = runTest {
        repository.workouts = listOf(
            workout(
                date = Date(1_700_000_000_000L),
                sets = listOf(
                    squatSet(weight = 100f, reps = 5),
                    squatSet(weight = 105f, reps = 3)
                )
            )
        )

        val result = useCase(ExportConfig(format = ExportFormat.CSV_SETS))

        val lines = result.content.trim().lines()
        assertEquals(3, lines.size) // header + 2 sets
        assertTrue(lines[0].startsWith("date,exercise,weight_kg"))
        assertTrue(lines[1].contains("BACK_SQUAT") || lines[1].contains("Back Squat"))
        assertEquals(1, result.workoutCount)
        assertEquals(2, result.setCount)
        assertTrue(result.fileName.endsWith(".csv"))
        assertEquals("text/csv", result.mimeType)
    }

    @Test
    fun `csv reps export emits one row per rep with running set number`() = runTest {
        repository.workouts = listOf(
            workout(
                date = Date(1_700_000_000_000L),
                sets = listOf(
                    squatSet(weight = 100f, reps = 3),
                    squatSet(weight = 100f, reps = 2)
                )
            )
        )

        val result = useCase(ExportConfig(format = ExportFormat.CSV_REPS))

        val lines = result.content.trim().lines()
        assertEquals(6, lines.size) // header + 5 reps total
        assertTrue(lines[0].startsWith("date,exercise,weight_kg,set_number,rep_number"))
    }

    @Test
    fun `set numbers restart per workout`() = runTest {
        repository.workouts = listOf(
            workout(Date(1_700_000_000_000L), listOf(squatSet(100f, 1), squatSet(100f, 1), squatSet(100f, 1))),
            workout(Date(1_700_100_000_000L), listOf(squatSet(100f, 1), squatSet(100f, 1)))
        )

        val result = useCase(ExportConfig(format = ExportFormat.CSV_REPS))

        val setNumbers = result.content.trim().lines().drop(1).map { it.split(',')[3].toInt() }
        assertEquals(listOf(1, 2, 3, 1, 2), setNumbers)
    }

    @Test
    fun `average quality keeps decimals`() = runTest {
        val set = squatSet(100f, 2)
        repository.workouts = listOf(
            workout(
                Date(1_700_000_000_000L),
                listOf(set.copy(reps = listOf(repOf(1, quality = 80), repOf(2, quality = 81))))
            )
        )

        val result = useCase(ExportConfig(format = ExportFormat.CSV_SETS))

        val quality = result.content.trim().lines()[1].split(',')[7]
        assertEquals("80.5", quality)
    }

    @Test
    fun `the export is generated off the caller's thread`() = runTest {
        val caller = Thread.currentThread()

        useCase(ExportConfig(format = ExportFormat.CSV_SETS))

        assertTrue(repository.readOn != null && repository.readOn !== caller)
    }

    @Test
    fun `rep csv header is pinned`() = runTest {
        repository.workouts = emptyList()

        val result = useCase(ExportConfig(format = ExportFormat.CSV_REPS))

        // Exported files are read by spreadsheets and scripts: a renamed or reordered column breaks them.
        assertEquals(
            "date,exercise,weight_kg,set_number,rep_number,avg_velocity_ms," +
                "peak_velocity_ms,eccentric_s,concentric_s,rom_m,quality_score," +
                "jump_height_cm,contact_time_ms,rsi,peak_power_w,jump_quality,catch_type\n",
            result.content
        )
    }

    @Test
    fun `json export produces valid parseable structure`() = runTest {
        repository.workouts = listOf(
            workout(
                date = Date(1_700_000_000_000L),
                sets = listOf(squatSet(weight = 100f, reps = 5))
            )
        )

        val result = useCase(ExportConfig(format = ExportFormat.JSON))

        val root: JsonObject = Json.parseToJsonElement(result.content).jsonObject
        val workouts: JsonArray = root["workouts"]!!.jsonArray
        assertEquals(1, workouts.size)
        val sets = workouts[0].jsonObject["sets"]!!.jsonArray
        assertEquals(1, sets.size)
        assertEquals("BACK_SQUAT", sets[0].jsonObject["exercise"]!!.jsonPrimitive.content)
        assertEquals("application/json", result.mimeType)
    }

    @Test
    fun `date range filter excludes out-of-range workouts`() = runTest {
        val now = System.currentTimeMillis()
        val oldDate = Date(now - 200L * 24 * 3600 * 1000)
        val recent = Date(now - 5L * 24 * 3600 * 1000)
        repository.workouts = listOf(
            workout(date = oldDate, sets = listOf(squatSet(100f, 5))),
            workout(date = recent, sets = listOf(squatSet(100f, 5)))
        )

        val result = useCase(
            ExportConfig(
                format = ExportFormat.CSV_SETS,
                startDate = now - 30L * 24 * 3600 * 1000
            )
        )

        assertEquals(1, result.workoutCount)
        assertEquals(1, result.setCount)
    }

    @Test
    fun `exercise filter excludes non-matching sets and empty workouts`() = runTest {
        repository.workouts = listOf(
            workout(
                date = Date(),
                sets = listOf(
                    squatSet(100f, 5),
                    benchSet(80f, 5)
                )
            ),
            workout(
                date = Date(),
                sets = listOf(benchSet(85f, 5))
            )
        )

        val result = useCase(
            ExportConfig(
                format = ExportFormat.CSV_SETS,
                exerciseType = ExerciseType.BACK_SQUAT
            )
        )

        assertEquals(1, result.workoutCount)
        assertEquals(1, result.setCount)
        assertFalse(result.content.contains("BENCH"))
    }

    @Test
    fun `empty input yields header-only csv and zero counts`() = runTest {
        repository.workouts = emptyList()

        val result = useCase(ExportConfig(format = ExportFormat.CSV_SETS))

        assertEquals(0, result.workoutCount)
        assertEquals(0, result.setCount)
        val lines = result.content.trim().lines()
        assertEquals(1, lines.size) // header only
    }

    @Test
    fun `csv notes with commas and quotes are escaped`() = runTest {
        repository.workouts = listOf(
            workout(
                date = Date(1_700_000_000_000L),
                sets = listOf(
                    squatSet(100f, 5, notes = "hard, grinding \"rep 5\"")
                )
            )
        )

        val result = useCase(ExportConfig(format = ExportFormat.CSV_SETS))

        assertTrue(result.content.contains("\"hard, grinding \"\"rep 5\"\"\""))
    }

    @Test
    fun `csv fields starting with formula characters are neutralized`() = runTest {
        // Exercise names and notes are free text. Exported CSVs are meant to be
        // shared, and a spreadsheet evaluates a cell beginning with = + - @ as a
        // formula, so such values must be forced to literal text.
        for (payload in listOf(
            "=HYPERLINK(\"http://evil\",\"PR\")",
            "+1234",
            "-cmd",
            "@SUM(A1:A9)"
        )) {
            repository.workouts = listOf(
                workout(
                    date = Date(1_700_000_000_000L),
                    sets = listOf(squatSet(100f, 5, notes = payload))
                )
            )

            val result = useCase(ExportConfig(format = ExportFormat.CSV_SETS))

            // Inner quotes are doubled by normal CSV escaping, so build the
            // expected cell the same way.
            val expectedCell = "\"'" + payload.replace("\"", "\"\"") + "\""
            assertTrue(
                "Formula payload must be quoted and prefixed: $payload",
                result.content.contains(expectedCell)
            )
            assertFalse(
                "Raw formula must not appear unescaped: $payload",
                result.content.contains(",$payload")
            )
        }
    }

    @Test
    fun `ordinary csv fields are not altered`() = runTest {
        repository.workouts = listOf(
            workout(
                date = Date(1_700_000_000_000L),
                sets = listOf(squatSet(100f, 5, notes = "felt strong"))
            )
        )

        val result = useCase(ExportConfig(format = ExportFormat.CSV_SETS))

        assertTrue(result.content.contains("felt strong"))
        assertFalse(result.content.contains("'felt strong"))
    }

    @Test
    fun `dates follow the athlete's time zone`() = runTest {
        val saved = TimeZone.getDefault()
        TimeZone.setDefault(TimeZone.getTimeZone("Europe/Rome"))
        try {
            // 00:30 on 10 July in Rome is still 9 July in UTC.
            val justAfterMidnight = Date.from(Instant.parse("2026-07-09T22:30:00Z"))
            repository.workouts = listOf(workout(justAfterMidnight, listOf(squatSet(100f, 1))))

            for (format in listOf(ExportFormat.CSV_SETS, ExportFormat.CSV_REPS)) {
                val row = useCase(ExportConfig(format = format)).content.lines()[1]
                assertTrue(row, row.startsWith("2026-07-10,"))
            }
            val json = Json.parseToJsonElement(useCase(ExportConfig(format = ExportFormat.JSON)).content).jsonObject
            assertEquals("2026-07-10", json["workouts"]!!.jsonArray[0].jsonObject["date"]!!.jsonPrimitive.content)
        } finally {
            TimeZone.setDefault(saved)
        }
    }

    @Test
    fun `a manual set exports its own name and no velocity`() = runTest {
        repository.workouts = listOf(workout(Date(), listOf(curlSet())))

        val row = useCase(ExportConfig(format = ExportFormat.CSV_SETS)).content.lines()[1]
        assertTrue(row, row.endsWith(",Curl,20.0000,10,10,,,,true,,"))

        val set = exportedSet()
        assertEquals("Curl", set["exercise"]!!.jsonPrimitive.content)
        assertEquals(JsonNull, set["avgVelocityMs"])
        assertEquals(JsonNull, set["peakVelocityMs"])
    }

    @Test
    fun `an exercise filter leaves manual sets out`() = runTest {
        repository.workouts = listOf(workout(Date(), listOf(squatSet(100f, 5), curlSet())))

        val result = useCase(ExportConfig(format = ExportFormat.CSV_SETS, exerciseType = ExerciseType.BACK_SQUAT))

        assertEquals(1, result.setCount)
        assertFalse(result.content.contains("Curl"))
    }

    @Test
    fun `jump measurements are exported without the path`() = runTest {
        val jump = RepJumpData(
            flightHeightCm = 40f, contactTimeMs = 200f, reactiveStrengthIndex = 2.5f, peakPowerW = 4000f
        )
        val set = squatSet(0f, 1).copy(
            exerciseType = ExerciseType.VERTICAL_JUMP, jumpHeight = Meters(0.4f),
            reps = listOf(repOf(1).copy(jump = jump))
        )
        repository.workouts = listOf(workout(Date(), listOf(set)))

        val setRow = useCase(ExportConfig(format = ExportFormat.CSV_SETS)).content.lines()[1]
        assertTrue(setRow, setRow.endsWith(",40.0000"))
        val repRow = useCase(ExportConfig(format = ExportFormat.CSV_REPS)).content.lines()[1]
        assertTrue(repRow, repRow.endsWith(",40.0000,200.0000,2.5000,4000.0000,UNCHECKED,"))
        val json = exportedSet()["reps"]!!.jsonArray[0].jsonObject["jump"]!!.jsonObject
        assertEquals(40f, json["heightCm"]!!.jsonPrimitive.float, 0.001f)
        assertEquals(JsonNull, json["apexHeightCm"])
        assertFalse("path" in json)
    }

    @Test
    fun `catch type and score parts are exported`() = runTest {
        val rep = repOf(1).copy(catchType = CatchType.POWER, scoreParts = RepScoreParts(30, 20, 15, 25))
        val set = squatSet(60f, 1).copy(exerciseType = ExerciseType.SNATCH, reps = listOf(rep))
        repository.workouts = listOf(workout(Date(), listOf(set)))

        val row = useCase(ExportConfig(format = ExportFormat.CSV_REPS)).content.lines()[1]
        assertTrue(row, row.endsWith(",80,,,,,,POWER"))
        val json = exportedSet()["reps"]!!.jsonArray[0].jsonObject
        assertEquals("POWER", json["catchType"]!!.jsonPrimitive.content)
        assertEquals(15, json["scoreParts"]!!.jsonObject["tempo"]!!.jsonPrimitive.int)
    }

    @Test
    fun `a score part the lift does not have is exported as null, not as zero points`() = runTest {
        val rep = repOf(1).copy(scoreParts = RepScoreParts(null, 20, 15, 25))
        val set = squatSet(60f, 1).copy(exerciseType = ExerciseType.BENCH_PRESS, reps = listOf(rep))
        repository.workouts = listOf(workout(Date(), listOf(set)))

        val parts = exportedSet()["reps"]!!.jsonArray[0].jsonObject["scoreParts"]!!.jsonObject
        assertEquals(JsonNull, parts["depth"])
        assertEquals(20, parts["barPath"]!!.jsonPrimitive.int)
    }

    private suspend fun exportedSet(): JsonObject =
        Json.parseToJsonElement(useCase(ExportConfig(format = ExportFormat.JSON)).content)
            .jsonObject["workouts"]!!.jsonArray[0].jsonObject["sets"]!!.jsonArray[0].jsonObject

    private fun curlSet(): Set = squatSet(20f, 10).copy(
        isManual = true, exerciseName = "Curl", reps = emptyList(),
        avgVelocity = MetersPerSecond(0f), peakVelocity = MetersPerSecond(0f)
    )

    private fun workout(date: Date, sets: List<Set>): Workout =
        Workout(id = 0, date = date, duration = 60_000L, sets = sets)

    private fun squatSet(weight: Float, reps: Int, notes: String = ""): Set =
        Set(
            workoutId = 0,
            exerciseType = ExerciseType.BACK_SQUAT,
            weight = Kilograms(weight),
            targetReps = RepCount(reps),
            completedReps = RepCount(reps),
            avgVelocity = MetersPerSecond(0.7f),
            peakVelocity = MetersPerSecond(1.0f),
            timestamp = System.currentTimeMillis(),
            notes = notes,
            reps = (1..reps).map { repOf(it) }
        )

    private fun benchSet(weight: Float, reps: Int): Set =
        Set(
            workoutId = 0,
            exerciseType = ExerciseType.BENCH_PRESS,
            weight = Kilograms(weight),
            targetReps = RepCount(reps),
            completedReps = RepCount(reps),
            avgVelocity = MetersPerSecond(0.5f),
            peakVelocity = MetersPerSecond(0.8f),
            timestamp = System.currentTimeMillis(),
            reps = (1..reps).map { repOf(it) }
        )

    private fun repOf(n: Int, quality: Int = 80): Rep = Rep(
        setId = 0,
        repNumber = n,
        peakVelocity = MetersPerSecond(1.0f),
        avgVelocity = MetersPerSecond(0.7f),
        timeUnderTension = 2f,
        rangeOfMotion = Meters(0.5f),
        startPosition = Meters(0f),
        endPosition = Meters(0.5f),
        eccentricDuration = 1.2f,
        concentricDuration = 0.8f,
        velocityProfile = emptyList(),
        positionProfile = emptyList(),
        timestamp = System.currentTimeMillis(),
        qualityScore = quality
    )

    private class FakeWorkoutRepository : WorkoutRepository {
        var workouts: List<Workout> = emptyList()

        override suspend fun saveWorkout(workout: Workout): Result<Long> =
            Result.success(workout.id)

        var readOn: Thread? = null

        override fun getWorkouts(): Flow<List<Workout>> = flow {
            readOn = Thread.currentThread()
            emit(workouts)
        }

        override fun getWorkoutSummaries(): Flow<List<Workout>> = flowOf(workouts)

        override fun getWorkoutCount(): Flow<Int> = flowOf(workouts.size)

        override fun getLatestWorkout(): Flow<Workout?> = flowOf(workouts.maxByOrNull { it.date })

        override suspend fun getWorkoutById(id: Long): Result<Workout> =
            Result.failure(NotImplementedError())

        override suspend fun deleteWorkout(id: Long): Result<Unit> =
            Result.success(Unit)
    }
}
