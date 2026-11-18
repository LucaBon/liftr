package com.liftr.vision.camera

import androidx.camera.video.VideoRecordEvent
import com.liftr.domain.model.ExerciseType
import javax.inject.Inject

/**
 * Starts the recording of a post-exercise set on whatever [CameraManager] has bound.
 *
 * It keeps CameraX's `VideoCapture` out of the ViewModel, whose class cannot be
 * loaded on the JVM, so the record-then-analyze path can be exercised in unit tests.
 */
class PostExerciseRecorder @Inject constructor(
    private val cameraManager: CameraManager,
    private val videoRecordingManager: VideoRecordingManager
) {
    /** True when the camera is bound in recording mode. */
    fun isReady(): Boolean = cameraManager.getVideoCapture() != null

    /** Starts recording; false when nothing is bound or the recording manager refuses. */
    fun start(exerciseType: ExerciseType, onEvent: (VideoRecordEvent) -> Unit): Boolean {
        val videoCapture = cameraManager.getVideoCapture() ?: return false
        return videoRecordingManager.startRecording(videoCapture, exerciseType, onEvent)
    }
}
