package com.liftr.data.repository

import com.liftr.data.local.database.dao.RepDao
import com.liftr.data.local.database.dao.SetDao
import com.liftr.data.local.database.dao.SetFastestRep
import com.liftr.data.local.database.dao.WorkoutDao
import com.liftr.data.local.database.entities.RepEntity
import com.liftr.data.local.database.entities.SetEntity
import com.liftr.data.mapper.RepMapper
import com.liftr.data.mapper.SetMapper
import com.liftr.data.mapper.WorkoutMapper
import com.liftr.domain.model.ExerciseType
import com.liftr.domain.model.PersonalRecordType
import com.liftr.domain.model.JumpFitCheck
import com.liftr.domain.model.Rep
import com.liftr.domain.model.RepJumpData
import com.liftr.domain.model.TimeRange
import com.liftr.domain.model.Set
import com.liftr.domain.value.Kilograms
import com.liftr.domain.value.Meters
import com.liftr.domain.value.MetersPerSecond
import com.liftr.domain.value.RepCount
import io.mockk.coEvery
import io.mockk.mockk
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.DayOfWeek
import java.time.LocalDate
import java.time.ZoneId
import java.util.Locale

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

    /** [takeoff] is the flight-time takeoff speed (the rep's peak velocity); the path-based one stays null. */
    private fun jumpRep(number: Int, heightCm: Float, takeoff: Float, fit: JumpFitCheck? = null) = Rep(
        setId = 0, repNumber = number, peakVelocity = MetersPerSecond(takeoff),
        avgVelocity = MetersPerSecond(takeoff), timeUnderTension = 0f,
        rangeOfMotion = Meters(0f), startPosition = Meters(0f), endPosition = Meters(0f),
        eccentricDuration = 0f, concentricDuration = 0f, velocityProfile = emptyList(),
        positionProfile = emptyList(), timestamp = 0L,
        jump = RepJumpData(heightCm, fitCheck = fit)
    )

    private fun storedJumpRep(number: Int, heightCm: Float, takeoff: Float) = RepEntity(
        setId = 1, repNumber = number, peakVelocity = takeoff, avgVelocity = takeoff,
        timeUnderTension = 0f, rangeOfMotion = 0f, startPosition = 0f, endPosition = 0f,
        eccentricDuration = 0f, concentricDuration = 0f, velocityProfile = emptyList(),
        positionProfile = emptyList(), timestamp = 0L,
        jumpData = RepJumpData(heightCm)
    )

    private fun jumpSet(type: ExerciseType, weight: Float, reps: List<Rep>) =
        set(type, weight = weight, reps = reps.size, peakVelocity = 2.5f, jumpHeight = 0.32f)
            .copy(reps = reps)

    private suspend fun assertBestJumpOnly(type: ExerciseType) {
        nothingStored(type)
        coEvery { setDao.getHighestJumpSet(type) } returns stored(type, 0f, 3, jumpHeight = 0.30f)
        coEvery { repDao.getFastestRep(type) } returns storedFastestJump(2.4f)

        // The best height (32 cm) is the second jump, not the fastest one.
        val reps = listOf(jumpRep(1, 28f, 2.9f), jumpRep(2, 32f, 2.87f), jumpRep(3, 30f, 2.6f))
        val records = repository.checkForNewPRs(type, jumpSet(type, 0f, reps), 0f)

        assertEquals(listOf(PersonalRecordType.BEST_JUMP_HEIGHT), records.map { it.type })
        assertEquals(0.32f, records.single().numericValue, 1e-4f)
        assertEquals("2.87 m/s", records.single().detail)
    }

    @Test
    fun `a vertical jump set earns best jump only, with the takeoff speed of that jump`() =
        runTest { assertBestJumpOnly(ExerciseType.VERTICAL_JUMP) }

    @Test
    fun `an approach jump set earns best jump only, with the takeoff speed of that jump`() =
        runTest { assertBestJumpOnly(ExerciseType.APPROACH_JUMP) }

    @Test
    fun `a best jump without a measured takeoff speed has no detail`() = runTest {
        nothingStored(ExerciseType.VERTICAL_JUMP)
        val reps = listOf(jumpRep(1, 32f, 0f), jumpRep(2, 25f, 3.1f))

        val records = repository.checkForNewPRs(
            ExerciseType.VERTICAL_JUMP, jumpSet(ExerciseType.VERTICAL_JUMP, 0f, reps), 0f
        )

        assertEquals(listOf(PersonalRecordType.BEST_JUMP_HEIGHT), records.map { it.type })
        assertNull(records.single().detail)
    }

    private val badFit = JumpFitCheck(
        gravityEstimate = 4f, gravityTStat = 9f, gravityOk = false, durbinWatson = 2f,
        lag1Autocorrelation = 0f, residualStep = false, residualsOk = true, rmsCm = 1f, samples = 20
    )

    @Test
    fun `a suspect jump of the same height is not the one whose speed is shown`() = runTest {
        nothingStored(ExerciseType.VERTICAL_JUMP)
        val reps = listOf(jumpRep(1, 32f, 3.5f, fit = badFit), jumpRep(2, 32f, 2.87f), jumpRep(3, 20f, 2.0f))

        val records = repository.checkForNewPRs(
            ExerciseType.VERTICAL_JUMP, jumpSet(ExerciseType.VERTICAL_JUMP, 0f, reps), 0f
        )

        assertEquals("2.87 m/s", records.single().detail)
    }

    @Test
    fun `a set height that matches no rep has no detail`() = runTest {
        nothingStored(ExerciseType.VERTICAL_JUMP)
        // The stored height is 32 cm; the reps say 31 and 33.
        val reps = listOf(jumpRep(1, 31f, 2.5f), jumpRep(2, 33f, 3.0f))

        val records = repository.checkForNewPRs(
            ExerciseType.VERTICAL_JUMP, jumpSet(ExerciseType.VERTICAL_JUMP, 0f, reps), 0f
        )

        assertEquals(listOf(PersonalRecordType.BEST_JUMP_HEIGHT), records.map { it.type })
        assertNull(records.single().detail)
    }

    @Test
    fun `of two jumps at the best height the one with a measured speed is used`() = runTest {
        nothingStored(ExerciseType.APPROACH_JUMP)
        val reps = listOf(jumpRep(1, 32f, 0f), jumpRep(2, 32f, 2.9f))

        val records = repository.checkForNewPRs(
            ExerciseType.APPROACH_JUMP, jumpSet(ExerciseType.APPROACH_JUMP, 0f, reps), 0f
        )

        assertEquals("2.90 m/s", records.single().detail)
    }

    @Test
    fun `the jump record listing has no fastest rep and carries the takeoff of the best jump`() = runTest {
        for (type in listOf(ExerciseType.VERTICAL_JUMP, ExerciseType.APPROACH_JUMP)) {
            nothingStored(type)
            coEvery { setDao.getHighestJumpSet(type) } returns
                stored(type, 0f, 3, jumpHeight = 0.32f).copy(id = 7)
            coEvery { repDao.getFastestRep(type) } returns storedFastestJump(3.0f)
            coEvery { setDao.getFastestRepPerSet(type, any()) } returns emptyList()
            coEvery { repDao.getRepsForSetSync(7) } returns listOf(
                storedJumpRep(1, 28f, 2.9f), storedJumpRep(2, 32f, 2.87f)
            )
        }

        val records = repository.getPersonalRecords(ExerciseType.VERTICAL_JUMP) +
            repository.getPersonalRecords(ExerciseType.APPROACH_JUMP)

        assertTrue(records.none { it.type == PersonalRecordType.FASTEST_REP })
        assertEquals(listOf("2.87 m/s", "2.87 m/s"), records.map { it.detail })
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
    fun `a loaded jump set earns best jump, heaviest set and the speed record under its stored type`() = runTest {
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

    private fun velocitySet(weight: Float, velocity: Float, timestamp: Long) = SetEntity(
        workoutId = 1, exerciseType = ExerciseType.BACK_SQUAT, weight = weight, targetReps = 5,
        completedReps = 5, avgVelocity = velocity, peakVelocity = velocity, timestamp = timestamp
    )

    private val now = System.currentTimeMillis()

    private fun daysAgo(days: Int) = now - days * 24L * 60 * 60 * 1_000

    /** Sets of [type] as (days ago, load, fastest rep), oldest first; the DAO's lower bound is applied. */
    private fun fastestReps(type: ExerciseType, vararg sets: Triple<Int, Float, Float>) {
        val rows = sets.map { (days, load, velocity) -> SetFastestRep(daysAgo(days), load, velocity) }
        coEvery { setDao.getFastestRepPerSet(type, any()) } answers {
            rows.filter { it.timestamp >= secondArg<Long>() }
        }
    }

    /** Three points on v = 1.4 - 0.01 * load, which puts the 0.30 m/s threshold at 110 kg. */
    private val cleanLine = arrayOf(Triple(30, 60f, 0.8f), Triple(20, 80f, 0.6f), Triple(10, 100f, 0.4f))

    private suspend fun e1rmRecord(type: ExerciseType) =
        repository.getPersonalRecords(type).singleOrNull { it.type == PersonalRecordType.ESTIMATED_1RM }

    @Test
    fun `no e1RM for clean, snatch or loaded jump`() = runTest {
        for (type in listOf(ExerciseType.CLEAN, ExerciseType.SNATCH, ExerciseType.LOADED_JUMP)) {
            nothingStored(type)
            coEvery { repDao.getBestQualityRep(type) } returns null
            fastestReps(type, *cleanLine)

            assertNull("$type", e1rmRecord(type))
            assertTrue("$type", repository.getEstimated1RMTrend(type, TimeRange.ALL).isEmpty())
        }
    }

    @Test
    fun `the squat keeps its e1RM, dated to the last set`() = runTest {
        val type = ExerciseType.BACK_SQUAT
        nothingStored(type)
        coEvery { repDao.getBestQualityRep(type) } returns null
        fastestReps(type, *cleanLine)

        val record = e1rmRecord(type)!!

        assertEquals(110f, record.numericValue, 0.5f)
        assertEquals(daysAgo(10), record.date)
        assertEquals(1, repository.getEstimated1RMTrend(type, TimeRange.ALL).size)
    }

    @Test
    fun `sets older than 90 days leave the e1RM record`() = runTest {
        val type = ExerciseType.BACK_SQUAT
        nothingStored(type)
        coEvery { repDao.getBestQualityRep(type) } returns null
        // A stronger past: on its own it would say 160 kg.
        fastestReps(type, Triple(200, 60f, 1.3f), Triple(200, 80f, 1.1f), Triple(200, 100f, 0.9f), *cleanLine)

        assertEquals(110f, e1rmRecord(type)!!.numericValue, 0.5f)

        fastestReps(type, Triple(200, 60f, 1.3f), Triple(200, 80f, 1.1f), Triple(200, 100f, 0.9f))
        assertNull("nothing lifted lately, nothing to estimate from", e1rmRecord(type))
    }

    @Test
    fun `the chart shows the points of its range, each from the 90 days before it`() = runTest {
        val type = ExerciseType.BACK_SQUAT
        fastestReps(
            type,
            Triple(200, 60f, 1.3f), Triple(200, 80f, 1.1f), Triple(200, 100f, 0.9f),
            *cleanLine, Triple(3, 80f, 0.5f)
        )

        // The week holds one set; the estimate still uses the lifts of the weeks before.
        val week = repository.getEstimated1RMTrend(type, TimeRange.ONE_WEEK)
        assertEquals(listOf(daysAgo(3)), week.map { it.timestamp })
        assertEquals("a slower set at 80 kg changes nothing", 110f, week.single().value, 0.5f)

        val all = repository.getEstimated1RMTrend(type, TimeRange.ALL)
        assertEquals("the old sets stop counting", 110f, all.last().value, 0.5f)
        assertEquals("they made their own estimate", 160f, all.first().value, 0.5f)
    }

    private fun weekStartOf(sunday: LocalDate): Long {
        val zone = ZoneId.systemDefault()
        val timestamp = sunday.atTime(12, 0).atZone(zone).toInstant().toEpochMilli()
        coEvery { setDao.getAllSetsInRange(any()) } returns
            listOf(velocitySet(100f, 0.5f, timestamp))
        val volumes = runBlocking { repository.getWeeklyVolumes(ExerciseType.BACK_SQUAT, TimeRange.ALL) }
        return volumes.single().weekStartTimestamp
    }

    @Test
    fun `sunday belongs to the week that started the previous monday`() {
        val sunday = LocalDate.of(2026, 11, 15)
        assertEquals(DayOfWeek.SUNDAY, sunday.dayOfWeek)
        val expected = sunday.minusDays(6).atStartOfDay(ZoneId.systemDefault()).toInstant().toEpochMilli()
        val saved = Locale.getDefault()
        try {
            for (locale in listOf(Locale.US, Locale.ITALY)) {
                Locale.setDefault(locale)
                assertEquals(locale.toString(), expected, weekStartOf(sunday))
            }
        } finally {
            Locale.setDefault(saved)
        }
    }

    @Test
    fun `weekly volume leaves out jumps and unloaded sets`() = runTest {
        val squat = velocitySet(100f, 0.5f, 1_000L)
        coEvery { setDao.getAllSetsInRange(any()) } returns listOf(
            squat,
            squat.copy(exerciseType = ExerciseType.LOADED_JUMP),
            squat.copy(exerciseType = ExerciseType.AIR_SQUAT, weight = 0f)
        )

        val volumes = repository.getWeeklyVolumes(null, TimeRange.ALL)

        assertEquals(listOf(ExerciseType.BACK_SQUAT), volumes.map { it.exerciseType })
    }

    /** The records of [set] after [others], none of them saved yet. */
    private suspend fun recordTypes(set: Set, vararg others: Set) =
        repository.checkForNewPRs(set.exerciseType, set, 0f, others.toList()).map { it.type }

    @Test
    fun `a lighter, slower set after an unsaved one is no record`() = runTest {
        val type = ExerciseType.BACK_SQUAT
        nothingStored(type)
        val first = set(type, weight = 110f, reps = 5, peakVelocity = 0.8f)
        val second = set(type, weight = 105f, reps = 5, peakVelocity = 0.7f)

        assertEquals(3, recordTypes(first).size)
        assertEquals(emptyList<PersonalRecordType>(), recordTypes(second, first))
        assertEquals("an equal set is no record", emptyList<PersonalRecordType>(), recordTypes(first.copy(), first))
    }

    @Test
    fun `each mark is compared on its own with the unsaved sets`() = runTest {
        val type = ExerciseType.BACK_SQUAT
        nothingStored(type)
        val first = set(type, weight = 110f, reps = 5, peakVelocity = 0.8f)

        val faster = set(type, weight = 60f, reps = 3, peakVelocity = 1.2f)
        assertEquals(listOf(PersonalRecordType.FASTEST_REP), recordTypes(faster, first))
        val longer = set(type, weight = 100f, reps = 8, peakVelocity = 0.5f)
        assertEquals(listOf(PersonalRecordType.HIGHEST_VOLUME_SET), recordTypes(longer, first))
    }

    @Test
    fun `a jump must beat the unsaved jumps, and other exercises or manual sets do not count`() = runTest {
        val type = ExerciseType.VERTICAL_JUMP
        nothingStored(type)
        val best = set(type, weight = 0f, reps = 3, peakVelocity = 2.5f, jumpHeight = 0.35f)
        val lower = set(type, weight = 0f, reps = 3, peakVelocity = 2.5f, jumpHeight = 0.32f)

        assertEquals(emptyList<PersonalRecordType>(), recordTypes(lower, best))
        val record = listOf(PersonalRecordType.BEST_JUMP_HEIGHT)
        assertEquals(record, recordTypes(lower, best.copy(exerciseType = ExerciseType.APPROACH_JUMP)))
        assertEquals(record, recordTypes(lower, best.copy(isManual = true)))
    }
}
