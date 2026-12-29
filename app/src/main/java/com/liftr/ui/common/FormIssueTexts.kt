package com.liftr.ui.common

import androidx.annotation.StringRes
import androidx.compose.runtime.Composable
import androidx.compose.ui.res.stringResource
import com.liftr.R
import com.liftr.domain.model.FormIssue
import com.liftr.domain.model.Severity

private const val SECONDS_PER_MS = 0.001f

/**
 * The localized texts of a form issue.
 *
 * @property tipRes what to do about it; null for a plain reading
 * @property showsValue the message has a place for [FormIssue.value]
 * @property valueScale turns the value into the unit of the message
 */
internal data class FormIssueTexts(
    @StringRes val messageRes: Int,
    @StringRes val tipRes: Int?,
    val showsValue: Boolean = true,
    val valueScale: Float = 1f
)

/** The kinds whose texts do not depend on how bad the issue is. */
private val TEXTS_BY_KIND: Map<String, FormIssueTexts> = mapOf(
    FormIssue.BAR_DRIFT to FormIssueTexts(R.string.form_bar_drift, R.string.form_bar_drift_tip),
    FormIssue.TOUCH_AND_GO to FormIssueTexts(R.string.form_touch_and_go, R.string.form_touch_and_go_tip, false),
    FormIssue.CHEST_PAUSE to FormIssueTexts(R.string.form_chest_pause, null, valueScale = SECONDS_PER_MS),
    FormIssue.BAR_FROM_MID_FOOT to FormIssueTexts(R.string.form_bar_from_mid_foot, R.string.form_bar_from_mid_foot_tip),
    FormIssue.TORSO_LEAN to FormIssueTexts(R.string.form_torso_lean, R.string.form_torso_lean_tip),
    FormIssue.HITCH to FormIssueTexts(R.string.form_hitch, R.string.form_hitch_tip, false),
    FormIssue.EARLY_ARM_BEND to FormIssueTexts(R.string.form_early_arm_bend, R.string.form_early_arm_bend_tip, false),
    FormIssue.BAR_CRASH to FormIssueTexts(R.string.form_bar_crash, R.string.form_bar_crash_tip),
    FormIssue.FORWARD_JUMP to FormIssueTexts(R.string.form_forward_jump, R.string.form_forward_jump_tip),
    FormIssue.ELBOW_DROP to FormIssueTexts(R.string.form_elbow_drop, R.string.form_elbow_drop_tip, false),
    FormIssue.CATCH_DEPTH to FormIssueTexts(R.string.form_catch_depth, R.string.form_catch_depth_tip, false),
    FormIssue.BAR_BEHIND_HEAD to FormIssueTexts(R.string.form_bar_behind_head, R.string.form_bar_behind_head_tip),
    FormIssue.PRESS_OUT to FormIssueTexts(R.string.form_press_out, R.string.form_press_out_tip, false),
    FormIssue.STIFF_LANDING to FormIssueTexts(R.string.form_stiff_landing, R.string.form_stiff_landing_tip),
    FormIssue.FOOT_STABILITY to FormIssueTexts(R.string.form_heels_lift, R.string.form_heels_lift_tip, false)
)

/** Null for a kind this version has no text for: the domain's English one is shown then. */
internal fun FormIssue.texts(): FormIssueTexts? = when (kind) {
    FormIssue.TORSO_ANGLE -> FormIssueTexts(leanMessageRes, R.string.form_back_squat_lean_tip)
    FormIssue.TORSO_UPRIGHTNESS -> FormIssueTexts(leanMessageRes, R.string.form_front_squat_lean_tip)
    FormIssue.ELBOW_POSITION -> FormIssueTexts(
        if (severity == Severity.CRITICAL) R.string.form_elbows_low_critical else R.string.form_elbows_low,
        R.string.form_elbows_low_tip,
        showsValue = false
    )
    else -> TEXTS_BY_KIND[kind]
}

private val FormIssue.leanMessageRes: Int
    get() = if (severity == Severity.CRITICAL) R.string.form_forward_lean_critical else R.string.form_forward_lean

/** What the set summary says about the issue. */
@Composable
fun FormIssue.displayMessage(): String {
    val texts = texts() ?: return message
    return if (texts.showsValue) {
        value?.let { stringResource(texts.messageRes, it * texts.valueScale) } ?: message
    } else {
        stringResource(texts.messageRes)
    }
}

/** What to do about the issue; blank for a plain reading, such as a chest pause. */
@Composable
fun FormIssue.displaySuggestion(): String {
    val texts = texts() ?: return suggestion
    return texts.tipRes?.let { stringResource(it) }.orEmpty()
}
