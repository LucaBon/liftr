package com.liftr.data.mapper

import com.liftr.data.local.database.dao.RepSummary
import com.liftr.data.local.database.entities.RepEntity
import com.liftr.domain.model.Rep
import com.liftr.domain.model.RepScoreParts
import com.liftr.domain.value.Meters
import com.liftr.domain.value.MetersPerSecond
import javax.inject.Inject

/**
 * Mapper for converting between RepEntity (database) and Rep (domain).
 *
 * Handles transformation of rep data between the data and domain layers.
 */
class RepMapper @Inject constructor() {

    /**
     * Converts a RepEntity to a Rep domain model.
     *
     * @param entity The database entity to convert
     * @return The domain model representation
     */
    fun toDomain(entity: RepEntity): Rep {
        return Rep(
            id = entity.id,
            setId = entity.setId,
            repNumber = entity.repNumber,
            peakVelocity = MetersPerSecond(entity.peakVelocity),
            avgVelocity = MetersPerSecond(entity.avgVelocity),
            timeUnderTension = entity.timeUnderTension,
            rangeOfMotion = Meters(entity.rangeOfMotion),
            startPosition = Meters(entity.startPosition),
            endPosition = Meters(entity.endPosition),
            eccentricDuration = entity.eccentricDuration,
            concentricDuration = entity.concentricDuration,
            velocityProfile = entity.velocityProfile,
            positionProfile = entity.positionProfile,
            timestamp = entity.timestamp,
            qualityScore = entity.qualityScore,
            jump = entity.jumpData,
            scoreParts = scoreParts(entity),
            catchType = entity.catchType,
            meanEccentricVelocity = entity.meanEccentricVelocity,
            bottomPauseMs = entity.bottomPauseMs
        )
    }

    /**
     * Converts a [RepSummary] to a Rep with empty profiles and no jump data, as the list screens
     * read it; every other field is the one [toDomain] sets.
     */
    fun toSummaryDomain(summary: RepSummary): Rep {
        return Rep(
            id = summary.id,
            setId = summary.setId,
            repNumber = summary.repNumber,
            peakVelocity = MetersPerSecond(summary.peakVelocity),
            avgVelocity = MetersPerSecond(summary.avgVelocity),
            timeUnderTension = summary.timeUnderTension,
            rangeOfMotion = Meters(summary.rangeOfMotion),
            startPosition = Meters(summary.startPosition),
            endPosition = Meters(summary.endPosition),
            eccentricDuration = summary.eccentricDuration,
            concentricDuration = summary.concentricDuration,
            velocityProfile = emptyList(),
            positionProfile = emptyList(),
            timestamp = summary.timestamp,
            qualityScore = summary.qualityScore,
            jump = null,
            scoreParts = scoreParts(summary.depthScore, summary.barPathScore, summary.tempoScore, summary.formScore),
            catchType = summary.catchType,
            meanEccentricVelocity = summary.meanEccentricVelocity,
            bottomPauseMs = summary.bottomPauseMs
        )
    }

    /**
     * Converts a list of RepEntities to domain models.
     *
     * @param entities The list of database entities to convert
     * @return The list of domain model representations
     */
    fun toDomainList(entities: List<RepEntity>): List<Rep> {
        return entities.map { toDomain(it) }
    }

    /**
     * Converts a Rep domain model to a RepEntity.
     *
     * @param domain The domain model to convert
     * @return The database entity representation
     */
    fun toEntity(domain: Rep): RepEntity {
        return RepEntity(
            id = domain.id,
            setId = domain.setId,
            repNumber = domain.repNumber,
            peakVelocity = domain.peakVelocity.value,
            avgVelocity = domain.avgVelocity.value,
            timeUnderTension = domain.timeUnderTension,
            rangeOfMotion = domain.rangeOfMotion.value,
            startPosition = domain.startPosition.value,
            endPosition = domain.endPosition.value,
            eccentricDuration = domain.eccentricDuration,
            concentricDuration = domain.concentricDuration,
            velocityProfile = domain.velocityProfile,
            positionProfile = domain.positionProfile,
            timestamp = domain.timestamp,
            qualityScore = domain.qualityScore,
            jumpData = domain.jump,
            depthScore = domain.scoreParts?.depth,
            barPathScore = domain.scoreParts?.barPath,
            tempoScore = domain.scoreParts?.tempo,
            formScore = domain.scoreParts?.form,
            catchType = domain.catchType,
            meanEccentricVelocity = domain.meanEccentricVelocity,
            bottomPauseMs = domain.bottomPauseMs
        )
    }

    /** The stored component points, or null unless all four were stored. */
    fun scoreParts(entity: RepEntity): RepScoreParts? =
        scoreParts(entity.depthScore, entity.barPathScore, entity.tempoScore, entity.formScore)

    // Four plain null checks read better here than a helper; ComplexCondition counts each one.
    @Suppress("ComplexCondition")
    private fun scoreParts(depth: Int?, barPath: Int?, tempo: Int?, form: Int?): RepScoreParts? {
        return if (depth != null && barPath != null && tempo != null && form != null) {
            RepScoreParts(depth, barPath, tempo, form)
        } else {
            null
        }
    }
}
