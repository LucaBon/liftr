package com.liftr.ui.screens.workout

/** Everything the workout camera is bound for: when one of these changes, it has to be bound again. */
internal data class CameraBinding(
    /** The preview view and the lifecycle owner the camera is bound to. */
    val target: Pair<Any, Any>,
    val recordingMode: Boolean,
    val repCounterEnabled: Boolean,
    val preferHighSpeed: Boolean,
    /** [WorkoutState.failedRecordings]: a camera that lost a recording is opened afresh. */
    val failedRecordings: Int
)

/** Decides when the workout screen (re)binds the camera, and remembers what it last bound. */
internal class CameraBindingGate {
    private var bound: CameraBinding? = null

    /** Something was already bound by this screen. */
    val hasBound: Boolean get() = bound != null

    /**
     * True when the camera must be bound to [wanted] now; the caller then binds it.
     *
     * Never while [isVideoRecording]: that would tear down the VideoCapture and corrupt the
     * MP4 in progress. A change that arrives meanwhile is applied when the recording ends.
     * A set that ends with nothing changed leaves the camera open.
     */
    fun shouldBind(wanted: CameraBinding, isVideoRecording: Boolean): Boolean {
        if (isVideoRecording || wanted == bound) return false
        bound = wanted
        return true
    }
}
