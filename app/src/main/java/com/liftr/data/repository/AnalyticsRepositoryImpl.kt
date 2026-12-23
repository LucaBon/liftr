package com.liftr.data.repository

import com.liftr.data.local.database.dao.RepDao
import com.liftr.data.local.database.dao.SetDao
import com.liftr.data.local.database.dao.WorkoutDao
import com.liftr.data.local.database.entities.SetEntity
import com.liftr.data.mapper.RepMapper
import com.liftr.data.mapper.SetMapper
import com.liftr.data.mapper.WorkoutMapper
import com.liftr.domain.model.AnalyticsTotals
import com.liftr.domain.model.ExerciseType
import com.liftr.domain.model.JumpQuality
import com.liftr.domain.model.JumpRepRecord
import com.liftr.domain.model.RepJumpData
import com.liftr.domain.model.LoadVelocityPoint
import com.liftr.domain.model.LoadVelocityProfile
import com.liftr.domain.model.PersonalRecord
import com.liftr.domain.model.PersonalRecordType
import com.liftr.domain.model.ScoreBreakdown
import com.liftr.domain.model.jumpsThatCount
import com.liftr.domain.model.TimeRange
import com.liftr.domain.model.TrendDataPoint
import com.liftr.domain.model.WeeklyVolume
import com.liftr.domain.model.Workout
import com.liftr.domain.repository.AnalyticsRepository
import com.liftr.domain.value.Kilograms
import com.liftr.domain.value.MetersPerSecond
import com.liftr.ui.common.formatEstimatedKg
import com.liftr.ui.common.formatKg
import java.time.DayOfWeek
import java.time.Instant
import java.time.ZoneId
import java.time.temporal.TemporalAdjusters
import java.util.Calendar
import javax.inject.Inject
import javax.inject.Singleton

@Singleton
class AnalyticsRepositoryImpl @Inject constructor(
    private val setDao: SetDao,
    private val repDao: RepDao,
    private val workoutDao: WorkoutDao,
    private val setMapper: SetMapper,
    private val repMapper: RepMapper,
    private val workoutMapper: WorkoutMapper
) : AnalyticsRepository {

    override suspend fun getPersonalRecords(exerciseType: ExerciseType?): List<PersonalRecord> {
        val exerciseTypes = if (exerciseType != null) listOf(exerciseType)
        else ExerciseType.entries.toList()

        val records = mutableListOf<PersonalRecord>()

        for (et in exerciseTypes) {
            // Load-based records mean nothing for bodyweight jumps, and volume,
            // 1RM and quality scores don't apply to jumps at all.
            val isJump = et.isJumpExercise()
            val hasLoad = et.hasExternalLoad()

            // Best jump
            val bestJump = if (isJump) setDao.getHighestJumpSet(et) else null
            bestJump?.jumpHeight?.let { height ->
                records.add(PersonalRecord(
                    type = PersonalRecordType.BEST_JUMP_HEIGHT,
                    exerciseType = et,
                    value = "%.0f cm".format(height * 100),
                    numericValue = height,
                    date = bestJump.timestamp,
                    workoutId = bestJump.workoutId,
                    detail = if (et.showsTakeoffWithBestJump()) {
                        takeoffDetail(
                            repDao.getRepsForSetSync(bestJump.id)
                                .mapNotNull { r -> r.jumpData?.let { r.peakVelocity to it } },
                            height
                        )
                    } else null
                ))
            }

            // Heaviest set
            if (hasLoad) setDao.getHeaviestSet(et)?.let { entity ->
                records.add(PersonalRecord(
                    type = PersonalRecordType.HEAVIEST_SET,
                    exerciseType = et,
                    value = "${formatKg(entity.weight)} x ${entity.completedReps}",
                    numericValue = entity.weight,
                    date = entity.timestamp,
                    workoutId = entity.workoutId
                ))
            }

            // Fastest rep (plain jumps keep their takeoff speed with the best height instead)
            if (!et.showsTakeoffWithBestJump()) repDao.getFastestRep(et)?.let { entity ->
                records.add(PersonalRecord(
                    type = PersonalRecordType.FASTEST_REP,
                    exerciseType = et,
                    value = "%.2f m/s".format(entity.peakVelocity),
                    numericValue = entity.peakVelocity,
                    date = entity.timestamp,
                    workoutId = 0
                ))
            }

            // Best quality
            if (!isJump) repDao.getBestQualityRep(et)?.let { entity ->
                if (entity.qualityScore > 0) {
                    records.add(PersonalRecord(
                        type = PersonalRecordType.BEST_QUALITY,
                        exerciseType = et,
                        value = "${entity.qualityScore}/100",
                        numericValue = entity.qualityScore.toFloat(),
                        date = entity.timestamp,
                        workoutId = 0
                    ))
                }
            }

            // Highest volume set
            if (!isJump) setDao.getHighestVolumeSet(et)?.let { entity ->
                val volume = entity.weight * entity.completedReps
                records.add(PersonalRecord(
                    type = PersonalRecordType.HIGHEST_VOLUME_SET,
                    exerciseType = et,
                    value = formatKg(volume),
                    numericValue = volume,
                    date = entity.timestamp,
                    workoutId = entity.workoutId
                ))
            }

            // Estimated 1RM
            val allSets = setDao.getSetsForExerciseInRange(et, 0L)
            val lvPoints = allSets
                .filter { it.completedReps > 0 }
                // A zero mean velocity is not a measurement — it means the set
                // carries no usable velocity data. Regressing load against it
                // drags the fitted line toward a nonsense 1RM.
                .filter { it.avgVelocity > 0f }
                .map { LoadVelocityPoint(
                    load = Kilograms(it.weight),
                    meanVelocity = MetersPerSecond(it.avgVelocity),
                    timestamp = it.timestamp
                ) }
            if (LoadVelocityProfile.estimatesOneRepMax(et) && lvPoints.size >= LoadVelocityProfile.MIN_DATA_POINTS) {
                val profile = LoadVelocityProfile(
                    exerciseType = et,
                    dataPoints = lvPoints,
                    minVelocityAt1RM = LoadVelocityProfile.getMinVelocityAt1RM(et)
                )
                profile.estimatedOneRepMax()?.let { oneRM ->
                    records.add(PersonalRecord(
                        type = PersonalRecordType.ESTIMATED_1RM,
                        exerciseType = et,
                        value = formatEstimatedKg(oneRM.value),
                        numericValue = oneRM.value,
                        date = lvPoints.maxOf { it.timestamp },
                        workoutId = 0
                    ))
                }
            }
        }

        return records
    }

    override suspend fun getVelocityTrend(
        exerciseType: ExerciseType,
        timeRange: TimeRange,
        weightFilter: Kilograms?
    ): List<TrendDataPoint> {
        val fromTimestamp = getFromTimestamp(timeRange)
        val sets = setDao.getSetsForExerciseInRange(exerciseType, fromTimestamp)
        return sets
            .filter { it.completedReps > 0 }
            .filter { weightFilter == null || it.weight == weightFilter.value }
            .map { TrendDataPoint(
                timestamp = it.timestamp,
                value = it.avgVelocity,
                label = formatKg(it.weight)
            ) }
    }

    override suspend fun getWeeklyVolumes(
        exerciseType: ExerciseType?,
        timeRange: TimeRange
    ): List<WeeklyVolume> {
        val fromTimestamp = getFromTimestamp(timeRange)
        val sets = setDao.getAllSetsInRange(fromTimestamp)
            .filter { it.completedReps > 0 }
            .filter { exerciseType == null || it.exerciseType == exerciseType }
            // Tonnage means nothing for jumps, and an unloaded set adds an empty bar.
            .filter { !it.exerciseType.isJumpExercise() && it.weight > 0f }

        return sets
            .groupBy { getWeekStart(it.timestamp) }
            .flatMap { (weekStart, weekSets) ->
                if (exerciseType != null) {
                    val tonnage = weekSets.sumOf { (it.weight * it.completedReps).toDouble() }.toFloat()
                    listOf(WeeklyVolume(weekStart, exerciseType, Kilograms(tonnage)))
                } else {
                    weekSets.groupBy { it.exerciseType }.map { (et, etSets) ->
                        val tonnage = etSets.sumOf { (it.weight * it.completedReps).toDouble() }.toFloat()
                        WeeklyVolume(weekStart, et, Kilograms(tonnage))
                    }
                }
            }
            .sortedBy { it.weekStartTimestamp }
    }

    override suspend fun getEstimated1RMTrend(
        exerciseType: ExerciseType,
        timeRange: TimeRange
    ): List<TrendDataPoint> {
        if (!LoadVelocityProfile.estimatesOneRepMax(exerciseType)) return emptyList()
        val fromTimestamp = getFromTimestamp(timeRange)
        val sets = setDao.getSetsForExerciseInRange(exerciseType, fromTimestamp)
            .filter { it.completedReps > 0 }
            // A zero mean velocity is no measurement; the PR path drops those sets too.
            .filter { it.avgVelocity > 0f }

        if (sets.size < LoadVelocityProfile.MIN_DATA_POINTS) return emptyList()

        val trend = mutableListOf<TrendDataPoint>()
        val cumulativePoints = mutableListOf<LoadVelocityPoint>()

        for (set in sets) {
            cumulativePoints.add(LoadVelocityPoint(
                load = Kilograms(set.weight),
                meanVelocity = MetersPerSecond(set.avgVelocity),
                timestamp = set.timestamp
            ))

            if (cumulativePoints.size >= LoadVelocityProfile.MIN_DATA_POINTS) {
                val profile = LoadVelocityProfile(
                    exerciseType = exerciseType,
                    dataPoints = cumulativePoints.toList(),
                    minVelocityAt1RM = LoadVelocityProfile.getMinVelocityAt1RM(exerciseType)
                )
                profile.estimatedOneRepMax()?.let { oneRM ->
                    trend.add(TrendDataPoint(
                        timestamp = set.timestamp,
                        value = oneRM.value,
                        label = formatEstimatedKg(oneRM.value)
                    ))
                }
            }
        }

        return trend
    }

    override suspend fun getQualityScoreTrend(
        exerciseType: ExerciseType,
        timeRange: TimeRange
    ): List<TrendDataPoint> {
        val fromTimestamp = getFromTimestamp(timeRange)
        val sets = setDao.getSetsForExerciseInRange(exerciseType, fromTimestamp)

        val trend = mutableListOf<TrendDataPoint>()
        for (set in sets) {
            val reps = repDao.getRepsForSetSync(set.id)
            if (reps.isNotEmpty()) {
                val avgQuality = reps.map { it.qualityScore }.average().toFloat()
                if (avgQuality > 0f) {
                    trend.add(TrendDataPoint(
                        timestamp = set.timestamp,
                        value = avgQuality
                    ))
                }
            }
        }
        return trend
    }

    override suspend fun getScoreBreakdown(
        exerciseType: ExerciseType,
        timeRange: TimeRange
    ): ScoreBreakdown? {
        val sets = setDao.getSetsForExerciseInRange(exerciseType, getFromTimestamp(timeRange))
        val parts = sets.flatMap { set -> repDao.getRepsForSetSync(set.id).mapNotNull(repMapper::scoreParts) }
        return ScoreBreakdown.of(parts)
    }

    override suspend fun getTotals(exerciseType: ExerciseType?, timeRange: TimeRange): AnalyticsTotals {
        val from = getFromTimestamp(timeRange)
        val row = if (exerciseType == null) setDao.getTotals(from) else setDao.getTotalsForExercise(exerciseType, from)
        return AnalyticsTotals(row.workouts, row.sets, row.reps)
    }

    override suspend fun getRecentWorkouts(limit: Int): List<Workout> {
        val workoutEntities = workoutDao.getRecentWorkouts(limit)
        return workoutEntities.map { workoutEntity ->
            val setEntities = setDao.getSetsForWorkoutSync(workoutEntity.id)
            val sets = setEntities.map { setEntity ->
                val repEntities = repDao.getRepsForSetSync(setEntity.id)
                val reps = repEntities.map { repMapper.toDomain(it) }
                setMapper.toDomain(setEntity, reps)
            }
            workoutMapper.toDomain(workoutEntity, sets)
        }
    }

    override suspend fun getJumpReps(exerciseType: ExerciseType, timeRange: TimeRange): List<JumpRepRecord> {
        val sets = setDao.getSetsForExerciseInRange(exerciseType, getFromTimestamp(timeRange))
            .filter { it.completedReps > 0 }
            .sortedBy { it.timestamp }
        return sets.flatMap { set ->
            val jumps = repDao.getRepsForSetSync(set.id)
                .filter { it.jumpData != null }
                .sortedBy { it.repNumber }
                .map { JumpRepRecord(set.timestamp, set.id, it.repNumber, it.jumpData!!, set.weight) }
            // Sets saved before per-jump data was kept still have their best height.
            jumps.ifEmpty {
                listOfNotNull(set.jumpHeight?.let { JumpRepRecord(set.timestamp, set.id, 1, RepJumpData(it * 100f), set.weight) })
            }
        }
    }

    override suspend fun getAvailableWeights(exerciseType: ExerciseType): List<Kilograms> {
        return setDao.getDistinctWeights(exerciseType).map { Kilograms(it) }
    }

    override suspend fun checkForNewPRs(
        exerciseType: ExerciseType,
        set: com.liftr.domain.model.Set,
        sessionTonnage: Float,
        otherSessionSets: List<com.liftr.domain.model.Set>
    ): List<PersonalRecord> {
        val now = System.currentTimeMillis()
        val newPRs = mutableListOf<PersonalRecord>()
        val isJump = exerciseType.isJumpExercise()
        val hasLoad = exerciseType.hasExternalLoad()
        // Like the queries below: tracked sets of this exercise only.
        val rivals = otherSessionSets.filter { it.exerciseType == exerciseType && !it.isManual }

        if (isJump) newBestJump(exerciseType, set, rivals, now)?.let { newPRs.add(it) }

        // Check heaviest set
        val currentHeaviest = bestOf(setDao.getHeaviestSet(exerciseType)?.weight, rivals.map { it.weight.value })
        if (hasLoad && beats(set.weight.value, currentHeaviest)) {
            newPRs.add(PersonalRecord(
                type = PersonalRecordType.HEAVIEST_SET,
                exerciseType = exerciseType,
                value = "${formatKg(set.weight.value)} x ${set.completedReps.value}",
                numericValue = set.weight.value,
                date = now,
                workoutId = 0
            ))
        }

        // Check fastest rep
        val peakVelocity = set.peakVelocity.value
        if (isNewFastestRep(exerciseType, peakVelocity, rivals)) {
            newPRs.add(PersonalRecord(
                type = PersonalRecordType.FASTEST_REP,
                exerciseType = exerciseType,
                value = "%.2f m/s".format(peakVelocity),
                numericValue = peakVelocity,
                date = now,
                workoutId = 0
            ))
        }

        // Check highest volume set
        val setVolume = set.weight.value * set.completedReps.value
        val currentHighestVolume = bestOf(
            setDao.getHighestVolumeSet(exerciseType)?.let { it.weight * it.completedReps },
            rivals.map { it.weight.value * it.completedReps.value }
        )
        if (!isJump && setVolume > (currentHighestVolume ?: 0f)) {
            newPRs.add(PersonalRecord(
                type = PersonalRecordType.HIGHEST_VOLUME_SET,
                exerciseType = exerciseType,
                value = formatKg(setVolume),
                numericValue = setVolume,
                date = now,
                workoutId = 0
            ))
        }

        return newPRs
    }

    private suspend fun newBestJump(
        exerciseType: ExerciseType,
        set: com.liftr.domain.model.Set,
        rivals: List<com.liftr.domain.model.Set>,
        now: Long
    ): PersonalRecord? {
        val jumpHeight = set.jumpHeight?.value
        val currentBest = bestOf(
            setDao.getHighestJumpSet(exerciseType)?.jumpHeight, rivals.mapNotNull { it.jumpHeight?.value }
        )
        if (jumpHeight == null || !beats(jumpHeight, currentBest)) return null
        return PersonalRecord(
            type = PersonalRecordType.BEST_JUMP_HEIGHT,
            exerciseType = exerciseType,
            value = "%.0f cm".format(jumpHeight * 100),
            numericValue = jumpHeight,
            date = now,
            workoutId = 0,
            detail = if (exerciseType.showsTakeoffWithBestJump()) {
                takeoffDetail(
                    set.reps.mapNotNull { r -> r.jump?.let { r.peakVelocity.value to it } },
                    jumpHeight
                )
            } else null
        )
    }

    private suspend fun isNewFastestRep(
        exerciseType: ExerciseType,
        peakVelocity: Float,
        rivals: List<com.liftr.domain.model.Set>
    ): Boolean {
        if (exerciseType.showsTakeoffWithBestJump() || peakVelocity <= 0f) return false
        val fastest = bestOf(repDao.getFastestRep(exerciseType)?.peakVelocity, rivals.map { it.peakVelocity.value })
        return beats(peakVelocity, fastest)
    }

    /** The mark to beat: the best of the [stored] one and the unsaved [session] ones; null without any. */
    private fun bestOf(stored: Float?, session: List<Float>): Float? = (session + listOfNotNull(stored)).maxOrNull()

    private fun beats(value: Float, mark: Float?): Boolean = mark == null || value > mark

    /** Plain jumps have no fastest-rep record: their best height carries the takeoff speed instead. */
    private fun ExerciseType.showsTakeoffWithBestJump() =
        this == ExerciseType.VERTICAL_JUMP || this == ExerciseType.APPROACH_JUMP

    /**
     * Takeoff speed of the jump that gave [heightM]: a set's jump height is its best
     * counted jump's flight height, so the jump is the counted one whose height matches it
     * (within [HEIGHT_MATCH_TOLERANCE_CM]; none matching means no detail, never another jump's
     * speed), preferring one with a measured speed. Null when none was measured.
     */
    private fun takeoffDetail(jumps: List<Pair<Float, RepJumpData>>, heightM: Float): String? {
        val matching = jumps.jumpsThatCount { JumpQuality.of(it.second.fitCheck) }
            .filter { kotlin.math.abs(it.second.flightHeightCm - heightM * 100f) <= HEIGHT_MATCH_TOLERANCE_CM }
        // The rep's peak velocity is the flight-time takeoff speed for every jump type
        // (the path-based RepJumpData.takeoffVelocity is never set for an approach jump).
        val speed = matching.map { it.first }.firstOrNull { it > 0f } ?: return null
        return "%.2f m/s".format(speed)
    }

    private fun getFromTimestamp(timeRange: TimeRange): Long {
        if (timeRange == TimeRange.ALL) return 0L
        val calendar = Calendar.getInstance()
        calendar.add(Calendar.DAY_OF_YEAR, -timeRange.days)
        return calendar.timeInMillis
    }

    /** Monday 00:00 of the week [timestamp] falls in, whatever the locale's first day of the week. */
    private fun getWeekStart(timestamp: Long): Long {
        val zone = ZoneId.systemDefault()
        return Instant.ofEpochMilli(timestamp).atZone(zone).toLocalDate()
            .with(TemporalAdjusters.previousOrSame(DayOfWeek.MONDAY))
            .atStartOfDay(zone).toInstant().toEpochMilli()
    }

    private companion object {
        /** How far a rep's flight height may differ from the set's stored best height, in cm. */
        const val HEIGHT_MATCH_TOLERANCE_CM = 0.05f
    }
}
