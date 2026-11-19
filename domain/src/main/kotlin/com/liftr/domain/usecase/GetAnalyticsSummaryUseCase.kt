package com.liftr.domain.usecase

import com.liftr.domain.model.ForceVelocityProfile
import com.liftr.domain.model.AnalyticsSummary
import com.liftr.domain.model.ExerciseType
import com.liftr.domain.model.TimeRange
import com.liftr.domain.model.jumpsThatCount
import com.liftr.domain.repository.AnalyticsRepository
import javax.inject.Inject

class GetAnalyticsSummaryUseCase @Inject constructor(
    private val analyticsRepository: AnalyticsRepository
) : UseCase<GetAnalyticsSummaryUseCase.Params, AnalyticsSummary>() {

    data class Params(
        val exerciseType: ExerciseType?,
        val timeRange: TimeRange
    )

    override suspend fun invoke(params: Params): AnalyticsSummary {
        val prs = analyticsRepository.getPersonalRecords(params.exerciseType)

        val velocityTrend = if (params.exerciseType != null) {
            analyticsRepository.getVelocityTrend(params.exerciseType, params.timeRange)
        } else emptyList()

        val volumes = analyticsRepository.getWeeklyVolumes(
            params.exerciseType, params.timeRange
        )

        val e1rmTrend = if (params.exerciseType != null) {
            analyticsRepository.getEstimated1RMTrend(params.exerciseType, params.timeRange)
        } else emptyList()

        val qualityTrend = if (params.exerciseType != null) {
            analyticsRepository.getQualityScoreTrend(params.exerciseType, params.timeRange)
        } else emptyList()

        // Quality scores, and so their components, don't apply to jumps.
        val scoreBreakdown = if (params.exerciseType != null && !params.exerciseType.isJumpExercise()) {
            analyticsRepository.getScoreBreakdown(params.exerciseType, params.timeRange)
        } else null

        val jumpReps = if (params.exerciseType?.isJumpExercise() == true) {
            analyticsRepository.getJumpReps(params.exerciseType, params.timeRange)
        } else emptyList()

        // A profile needs loads; other jumps are all at bodyweight. Suspect
        // jumps stay out of it, as they do of the averages and trends.
        val forceVelocityProfile = if (params.exerciseType == ExerciseType.LOADED_JUMP) {
            ForceVelocityProfile.fit(jumpReps.jumpsThatCount { it.quality })
        } else null

        val recentWorkouts = analyticsRepository.getRecentWorkouts()
        val totals = analyticsRepository.getTotals(params.exerciseType, params.timeRange)

        return AnalyticsSummary(
            personalRecords = prs,
            velocityTrend = velocityTrend,
            weeklyVolumes = volumes,
            estimated1RMTrend = e1rmTrend,
            qualityScoreTrend = qualityTrend,
            recentWorkouts = recentWorkouts,
            totalWorkouts = totals.workouts,
            totalSets = totals.sets,
            totalReps = totals.reps,
            jumpReps = jumpReps,
            scoreBreakdown = scoreBreakdown,
            forceVelocityProfile = forceVelocityProfile
        )
    }
}
