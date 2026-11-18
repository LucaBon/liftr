package com.liftr.data.local.database.dao

import com.liftr.domain.model.CatchType

/**
 * The columns of `reps` that History and Home read. It leaves out `velocityProfile`,
 * `positionProfile` and `jumpData`, the JSON columns that make a rep row large; see
 * [RepDao.getRepSummaries]. A column the list cards start to show must be added here and in
 * [com.liftr.data.mapper.RepMapper.toSummaryDomain].
 */
data class RepSummary(
    val id: Long,
    val setId: Long,
    val repNumber: Int,
    val peakVelocity: Float,
    val avgVelocity: Float,
    val timeUnderTension: Float,
    val rangeOfMotion: Float,
    val startPosition: Float,
    val endPosition: Float,
    val eccentricDuration: Float,
    val concentricDuration: Float,
    val timestamp: Long,
    val qualityScore: Int,
    val depthScore: Int?,
    val barPathScore: Int?,
    val tempoScore: Int?,
    val formScore: Int?,
    val catchType: CatchType?,
    val meanEccentricVelocity: Float?,
    val bottomPauseMs: Long?
)
