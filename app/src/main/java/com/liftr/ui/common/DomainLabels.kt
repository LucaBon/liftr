package com.liftr.ui.common

import androidx.annotation.StringRes
import com.liftr.R
import com.liftr.domain.model.AlignmentIssue
import com.liftr.domain.model.CalibrationQuality
import com.liftr.domain.model.MeasurementIssueKind
import com.liftr.domain.model.PersonalRecordType
import com.liftr.domain.model.ScoreGrade
import com.liftr.domain.model.SquatDepthType
import com.liftr.domain.model.TimeRange
import com.liftr.domain.model.VbtZone
import com.liftr.domain.model.VelocityZone

/*
 * Localized names of the domain's enums. The names inside :domain are English and stay in logs
 * and exports; what the athlete reads comes from here.
 */

@get:StringRes
val ScoreGrade.labelRes: Int
    get() = when (this) {
        ScoreGrade.EXCELLENT -> R.string.score_excellent
        ScoreGrade.GOOD -> R.string.score_good
        ScoreGrade.FAIR -> R.string.score_fair
        ScoreGrade.POOR -> R.string.score_poor
        ScoreGrade.BAD -> R.string.score_bad
    }

@get:StringRes
val VbtZone.labelRes: Int
    get() = when (this) {
        VbtZone.GRINDING -> R.string.vbt_zone_grinding
        VbtZone.MAX_STRENGTH -> R.string.vbt_zone_max_strength
        VbtZone.STRENGTH_SPEED -> R.string.vbt_zone_strength_speed
        VbtZone.SPEED_STRENGTH -> R.string.vbt_zone_speed_strength
        VbtZone.SPEED_POWER -> R.string.vbt_zone_speed_power
    }

@get:StringRes
val SquatDepthType.labelRes: Int
    get() = when (this) {
        SquatDepthType.QUARTER -> R.string.squat_depth_quarter
        SquatDepthType.HALF -> R.string.squat_depth_half
        SquatDepthType.POWERLIFTING -> R.string.squat_depth_parallel
        SquatDepthType.FULL -> R.string.squat_depth_full
    }

@get:StringRes
val SquatDepthType.descriptionRes: Int
    get() = when (this) {
        SquatDepthType.QUARTER -> R.string.squat_depth_quarter_desc
        SquatDepthType.HALF -> R.string.squat_depth_half_desc
        SquatDepthType.POWERLIFTING -> R.string.squat_depth_parallel_desc
        SquatDepthType.FULL -> R.string.squat_depth_full_desc
    }

@get:StringRes
val PersonalRecordType.labelRes: Int
    get() = when (this) {
        PersonalRecordType.HEAVIEST_SET -> R.string.pr_label_heaviest_set
        PersonalRecordType.FASTEST_REP -> R.string.pr_label_fastest_rep
        PersonalRecordType.BEST_QUALITY -> R.string.pr_label_best_quality
        PersonalRecordType.ESTIMATED_1RM -> R.string.pr_label_best_1rm
        PersonalRecordType.HIGHEST_VOLUME_SET -> R.string.pr_label_most_weight_set
        PersonalRecordType.MOST_TONNAGE_SESSION -> R.string.pr_label_most_weight_workout
        PersonalRecordType.BEST_JUMP_HEIGHT -> R.string.pr_label_best_jump
    }

/** What a less than perfect calibration means for the numbers; null when there is nothing to say. */
@get:StringRes
val CalibrationQuality.warningRes: Int?
    get() = when (this) {
        CalibrationQuality.OPTIMAL -> null
        CalibrationQuality.ESTIMATED -> R.string.calibration_warning_estimated
        CalibrationQuality.FALLBACK -> R.string.calibration_warning_fallback
        CalibrationQuality.NONE -> R.string.calibration_warning_none
    }

@get:StringRes
val TimeRange.labelRes: Int
    get() = when (this) {
        TimeRange.ONE_WEEK -> R.string.time_range_one_week
        TimeRange.ONE_MONTH -> R.string.time_range_one_month
        TimeRange.THREE_MONTHS -> R.string.time_range_three_months
        TimeRange.SIX_MONTHS -> R.string.time_range_six_months
        TimeRange.ONE_YEAR -> R.string.time_range_one_year
        TimeRange.ALL -> R.string.time_range_all
    }

@get:StringRes
val MeasurementIssueKind.labelRes: Int
    get() = when (this) {
        MeasurementIssueKind.ANKLES_HIDDEN -> R.string.measurement_issue_ankles
        MeasurementIssueKind.HIP_WIDTH_UNREALISTIC -> R.string.measurement_issue_hips
        MeasurementIssueKind.KNEE_WIDTH_UNREALISTIC -> R.string.measurement_issue_knees
        MeasurementIssueKind.UPPER_ARM_HIDDEN -> R.string.measurement_issue_elbow_hidden
        MeasurementIssueKind.UPPER_ARM_UNREALISTIC -> R.string.measurement_issue_upper_arm
        MeasurementIssueKind.FOREARM_HIDDEN -> R.string.measurement_issue_wrist_hidden
        MeasurementIssueKind.FOREARM_UNREALISTIC -> R.string.measurement_issue_forearm
    }

@get:StringRes
val VelocityZone.labelRes: Int
    get() = when (this) {
        VelocityZone.VERY_SLOW -> R.string.speed_zone_very_slow
        VelocityZone.SLOW -> R.string.speed_zone_slow
        VelocityZone.MODERATE -> R.string.speed_zone_moderate
        VelocityZone.FAST -> R.string.speed_zone_fast
        VelocityZone.VERY_FAST -> R.string.speed_zone_very_fast
    }

/** What was wrong with how the phone and the athlete stood for the body measurements. */
@get:StringRes
val AlignmentIssue.warningRes: Int?
    get() = when (this) {
        AlignmentIssue.NONE -> null
        AlignmentIssue.TILTED -> R.string.alignment_warning_tilted
        AlignmentIssue.SIDE_VIEW -> R.string.alignment_warning_side
        AlignmentIssue.TILTED_AND_SIDE -> R.string.alignment_warning_tilted_and_side
        AlignmentIssue.OFF_CENTER -> R.string.alignment_warning_off_center
        AlignmentIssue.INSUFFICIENT_LANDMARKS -> R.string.alignment_warning_unclear
    }
