package com.liftr.vision.camera

import androidx.camera.video.Recorder
import androidx.camera.video.VideoCapture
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
    /** The video capture bound right now, or null when the camera is not in recording mode. */
    fun acquire(): Capture? = cameraManager.getVideoCapture()?.let { Capture(it, videoRecordingManager) }

    /** A bound video capture: the instance that was acquired is the one that gets started. */
    class Capture internal constructor(
        private val videoCapture: VideoCapture<Recorder>,
        private val videoRecordingManager: VideoRecordingManager
    ) {
        /** Starts recording; false when the recording manager refuses. */
        fun start(exerciseType: ExerciseType, onEvent: (VideoRecordEvent) -> Unit): Boolean =
            videoRecordingManager.startRecording(videoCapture, exerciseType, onEvent)
    }
}
