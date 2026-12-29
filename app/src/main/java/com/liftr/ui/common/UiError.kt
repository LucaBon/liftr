package com.liftr.ui.common

import androidx.annotation.StringRes
import com.liftr.R
import com.liftr.domain.error.CalibrationErrorCode
import com.liftr.domain.error.CameraErrorCode
import com.liftr.domain.error.LiftrError
import com.liftr.domain.error.PoseErrorCode

/**
 * UI-level error representation.
 *
 * Translates domain errors into user-friendly messages and actions. Texts are string
 * resources, so they are shown in the language of the interface.
 */
sealed class UiError {
    /** The text to display to the user. */
    @get:StringRes
    abstract val textRes: Int

    /** Simple error message to display to the user. */
    data class Message(@StringRes override val textRes: Int) : UiError()

    /**
     * Recoverable error with an action the user can take.
     *
     * @property action The action the user can take to recover
     */
    data class Recoverable(
        @StringRes override val textRes: Int,
        val action: ErrorAction
    ) : UiError()
}

/**
 * An action the user can take to recover from an error.
 *
 * @property labelRes The label for the action button
 * @property onClick The callback to execute when the action is clicked
 */
data class ErrorAction(
    @StringRes val labelRes: Int,
    val onClick: () -> Unit
)

/**
 * Converts a domain error to a user-friendly UI error. The technical message of the
 * exception is for the log only: the user reads what happened and what to do.
 */
fun Throwable.toUiError(
    onRetry: (() -> Unit)? = null,
    onNavigateToSettings: (() -> Unit)? = null
): UiError {
    val retry = ErrorAction(R.string.error_action_retry) { onRetry?.invoke() }
    val grant = ErrorAction(R.string.error_action_grant_permission) { onNavigateToSettings?.invoke() }
    return when (this) {
        is LiftrError.DatabaseError -> UiError.Message(R.string.error_save_failed)
        is LiftrError.ValidationError -> UiError.Message(R.string.error_invalid_data)

        is LiftrError.CameraError -> when (errorCode) {
            CameraErrorCode.PERMISSION_DENIED -> UiError.Recoverable(R.string.error_camera_permission, grant)
            CameraErrorCode.CAMERA_NOT_AVAILABLE -> UiError.Message(R.string.error_camera_missing)
            CameraErrorCode.INITIALIZATION_FAILED -> UiError.Recoverable(R.string.error_camera_start, retry)
            CameraErrorCode.FOCUS_FAILED -> UiError.Message(R.string.error_camera_focus)
        }

        is LiftrError.PoseDetectionError -> when (errorCode) {
            PoseErrorCode.MODEL_NOT_LOADED -> UiError.Recoverable(R.string.error_pose_not_ready, retry)
            PoseErrorCode.PROCESSING_FAILED,
            PoseErrorCode.NO_POSE_DETECTED -> UiError.Message(R.string.error_pose_not_found)
            PoseErrorCode.LOW_CONFIDENCE -> UiError.Message(R.string.error_pose_unclear)
        }

        is LiftrError.CalibrationError -> when (errorCode) {
            CalibrationErrorCode.INVALID_POSE -> UiError.Message(R.string.error_measure_pose)
            CalibrationErrorCode.BODY_NOT_VISIBLE -> UiError.Message(R.string.error_measure_body_hidden)
            CalibrationErrorCode.POOR_ALIGNMENT -> UiError.Message(R.string.error_measure_alignment)
            CalibrationErrorCode.VALIDATION_FAILED -> UiError.Message(R.string.error_measure_failed)
        }

        is LiftrError.PermissionError -> UiError.Recoverable(R.string.error_permission, grant)
        else -> UiError.Message(R.string.error_unexpected)
    }
}
