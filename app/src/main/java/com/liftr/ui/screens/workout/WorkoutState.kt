package com.liftr.ui.screens.workout

import com.liftr.domain.exercise.VelocityLossState
import com.liftr.domain.model.CalibrationQuality
import com.liftr.domain.model.ExerciseType
import com.liftr.domain.model.PoseResult
import com.liftr.domain.model.RepQualityScore
import com.liftr.domain.model.PersonalRecord
import com.liftr.domain.model.RestTimerState
import com.liftr.domain.model.SetSummary
import com.liftr.domain.model.TempoPrescription
import com.liftr.domain.exercise.TempoCue
import com.liftr.domain.exercise.TempoState
import com.liftr.domain.model.VbtZone
import com.liftr.domain.model.VelocityData
import com.liftr.domain.value.Kilograms
import com.liftr.domain.value.Meters
import com.liftr.domain.value.RepCount
import com.liftr.ui.common.UiError

/** [sets] sets of an interrupted workout, back in this session or, when too old, saved as their own workout. */
data class RecoveredSession(val sets: Int, val savedToHistory: Boolean)

/** A set that just joined the workout, by its place in it (1 for the first). */
data class LoggedSet(val number: Int)

data class WorkoutState(
    val isActive: Boolean = false,
    val selectedExercise: ExerciseType = ExerciseType.FRONT_SQUAT,
    val weight: Kilograms = Kilograms(0f),
    val targetReps: RepCount = RepCount(5),
    val poseResult: PoseResult? = null,
    val velocityData: VelocityData? = null,
    val repCount: RepCount = RepCount(0),
    val isRecording: Boolean = false,
    /** Seconds left of the get-ready countdown; null when none is running. */
    val countdownSecondsLeft: Int? = null,
    val error: UiError? = null,
    val isLoading: Boolean = false,
    // False when on-device pose detection couldn't initialize (e.g. unsupported
    // ABI). Camera tracking is disabled and the UI explains; manual entry still works.
    val poseDetectionAvailable: Boolean = true,
    val targetVelocityRange: ClosedFloatingPointRange<Float>? = null,
    val calibrationQuality: CalibrationQuality = CalibrationQuality.NONE,
    val vbtZone: VbtZone? = null,
    val velocityLossState: VelocityLossState = VelocityLossState(),
    val velocityLossAlertDismissed: Boolean = false,
    val estimatedOneRM: Kilograms? = null,
    val vbtZonesEnabled: Boolean = true,
    val currentRepScore: RepQualityScore? = null,
    // Real-time cue: `false` when the most recent completed rep failed depth
    // validation (squats only). Drives the red flash on the rep counter badge
    // and is cleared to `null` when the next rep starts or after a short delay.
    val lastRepDepthOk: Boolean? = null,
    // Height of the most recent jump this set (jumps only), shown on the HUD.
    val lastJumpHeight: Meters? = null,
    val lastSetSummary: SetSummary? = null,
    val isSetSummaryVisible: Boolean = false,
    val completedSetCount: Int = 0,
    /** One-shot message: a set, analyzed or typed in, was just added to the workout. */
    val loggedSet: LoggedSet? = null,
    val newPersonalRecords: List<PersonalRecord> = emptyList(),
    val workoutSaved: Boolean = false,
    /** One-shot message: sets of an interrupted workout were found on disk. */
    val recoveredSession: RecoveredSession? = null,
    // Manual entry
    val isManualEntryMode: Boolean = false,
    val customExerciseNames: List<String> = emptyList(),
    // Rest timer
    val restTimerState: RestTimerState? = null,
    val restTimerEnabled: Boolean = true,
    // Tempo training
    val tempoModeEnabled: Boolean = false,
    /** Never null: the tempo picker shows this one as selected, so it must be the one applied. */
    val tempoPrescription: TempoPrescription = TempoPrescription.HYPERTROPHY,
    val tempoState: TempoState? = null,
    val tempoCue: TempoCue? = null,
    // Post-exercise analysis (Feature 17)
    val analysisMode: AnalysisMode = AnalysisMode.POST_EXERCISE,
    val repCounterEnabled: Boolean = false,
    val isVideoRecording: Boolean = false,
    /** Recordings the camera lost (died on their own or left no file); each one reopens the camera. */
    val failedRecordings: Int = 0,
    val recordingElapsedSeconds: Int = 0,
    val analysisProgress: AnalysisProgress? = null,
    // When true the compact banner is hidden but analysis keeps running.
    val analysisProgressDismissed: Boolean = false,
    /** Which service analysis [analysisProgress] describes (see `Analyzing.runIndex`). */
    val analysisRunIndex: Long = 0,
    /** The [analysisRunIndex] that was on screen when the banner was dismissed. */
    val dismissedRunIndex: Long = 0,
    val analysisError: String? = null,
    /**
     * Analyses this screen handed over (a recording stopped, a video imported or a plate
     * re-analysis) whose result or failure has not come back yet. Unlike [analysisProgress]
     * it is not the global queue, and unlike [pendingResults] it covers sets not yet saved.
     */
    val analysesInFlight: Int = 0,
    // Playable set video (raw recording or annotated export when enabled).
    val annotatedVideo: AnnotatedVideoInfo? = null,
    val playbackIsAnnotated: Boolean = false,
    // Plate not found on a plate-tracked lift: the raw recording is kept for a tap re-analysis.
    val plateReanalysis: PlateReanalysis? = null,
    val videoMessage: String? = null,
    // One-shot snackbar when analysis finishes while the banner was dismissed.
    val analysisCompleteMessage: String? = null,
    /**
     * Analyses that finished while their summary could not be shown (the
     * progress banner dismissed, a set being recorded, or another summary
     * open), oldest first, each with its own summary and video.
     *
     * The snackbar alone is not enough: it times out, and a queued analysis can
     * land a minute or more after the set it belongs to, so its result was easy
     * to miss entirely. This drives a persistent affordance that survives until
     * each summary is actually viewed. The sets themselves are always persisted
     * regardless of whether this is ever acted on.
     */
    val pendingResults: List<PendingSetResult> = emptyList(),
    /** Before a jump set: the camera sees the athlete from the front instead of side-on. */
    val cameraViewWarning: Boolean = false,
    /**
     * Analyses that failed but left their recording on disk, oldest first, each with what
     * the athlete needs to recognise it. One stays until it is retried, dismissed or the
     * screen is left. A retry marks it [FailedAnalysis.retrying]; success removes it and a
     * repeat failure updates it in place.
     */
    val failedAnalyses: List<FailedAnalysis> = emptyList(),
    /** The stored calibration is the 170 cm skip default, not a height the athlete entered. */
    val calibrationIsDefault: Boolean = false,
    /** The athlete closed the default-height banner on this visit to the screen (not stored). */
    val defaultHeightBannerDismissed: Boolean = false,
    /** The first analysis was handed over and the notification permission was not asked yet. */
    val notificationPromptPending: Boolean = false
) {
    /** The screen may show the notification prompt now: never over a recording or a countdown. */
    val notificationPromptDue: Boolean get() = notificationPromptPending && !setRunningOrStarting

    /** The "height not set" row is on screen: never over a set that runs or is about to start. */
    val showDefaultHeightBanner: Boolean
        get() = calibrationIsDefault && !defaultHeightBannerDismissed && !setRunningOrStarting

    /** Its "Set height" action leaves the screen, so it is offered only when leaving asks nothing. */
    val canSetHeightFromBanner: Boolean get() = leaveDialog == LeaveDialog.NONE

    /** Finished analyses whose summary has not been opened yet. */
    val unseenAnalysisCount: Int get() = pendingResults.size

    /** The banner was dismissed for the analysis that is on screen; the next analysis gets it back. */
    val analysisBannerHidden: Boolean
        get() = analysisProgressDismissed && dismissedRunIndex == analysisRunIndex

    /** Something is analyzing: the service reports progress or this screen has work in flight. */
    private val analysisWorking: Boolean get() = analysisProgress != null || analysesInFlight > 0

    /** Sets the small indicator names: the ones in flight, else the running one plus its queue. */
    val analysisIndicatorCount: Int
        get() = if (analysesInFlight > 0) analysesInFlight else 1 + (analysisProgress?.queued ?: 0)

    /**
     * What the top stack shows about analyses: the banner while one runs and its banner is not
     * hidden, else the results chip while a result is unseen, else the small indicator while
     * work is still in flight, else nothing.
     */
    val analysisNotice: AnalysisNotice
        get() = when {
            analysisProgress != null && !analysisBannerHidden -> AnalysisNotice.BANNER
            unseenAnalysisCount > 0 -> AnalysisNotice.RESULTS_CHIP
            analysisWorking -> AnalysisNotice.INDICATOR
            else -> AnalysisNotice.NONE
        }

    /** Which dialog leaving the screen needs right now. */
    val leaveDialog: LeaveDialog
        get() = when {
            isRecording || isVideoRecording -> LeaveDialog.STOP_RECORDING
            analysesInFlight > 0 -> LeaveDialog.WAIT_FOR_ANALYSIS
            completedSetCount > 0 -> LeaveDialog.SAVE
            else -> LeaveDialog.NONE
        }

    /** A set is being recorded or about to be: nothing may open over it. */
    val setRunningOrStarting: Boolean get() = isVideoRecording || isRecording || countdownSecondsLeft != null

    /**
     * Closing the summary would delete an annotated export the athlete asked for and has not
     * saved. A plain recording comes with every set, so it only gets the note on its card.
     */
    val unsavedAnnotatedVideo: Boolean
        get() = playbackIsAnnotated && annotatedVideo?.savedToGallery == false

    /** Start would be offered: camera mode, no summary open, nothing recording. */
    val canStartSet: Boolean get() = !isManualEntryMode && !isSummaryOpen && !isVideoRecording && !isRecording

    /** A summary sheet is actually on screen. */
    val isSummaryOpen: Boolean get() = isSetSummaryVisible && lastSetSummary != null

    /** This state with [result]'s summary open. */
    fun showing(result: PendingSetResult) = copy(
        lastSetSummary = result.summary,
        isSetSummaryVisible = true,
        annotatedVideo = result.annotatedVideo,
        playbackIsAnnotated = result.playbackIsAnnotated,
        plateReanalysis = result.plateReanalysis
    )
}

/** What the workout screen's top stack shows about analyses. */
enum class AnalysisNotice { NONE, BANNER, INDICATOR, RESULTS_CHIP }

/** What leaving the workout screen has to ask first. */
enum class LeaveDialog { NONE, STOP_RECORDING, WAIT_FOR_ANALYSIS, SAVE }

/**
 * An analysis that failed with its recording still on disk, as it was asked for: the lift
 * and load are the original ones, whatever the athlete has selected since.
 *
 * @property recordingPath Identifies the entry (one analysis per recording at a time)
 * @property failedAtMs Wall-clock time the failure reached the screen
 */
data class FailedAnalysis(
    val recordingPath: String,
    val exercise: ExerciseType,
    val weight: Kilograms,
    val targetReps: RepCount,
    val message: String,
    val failedAtMs: Long,
    /** A retry is running: the entry stays in its place until it succeeds or fails again. */
    val retrying: Boolean = false,
    /**
     * An analysis still holds the recording. It outlives [retrying] when the athlete abandons
     * a retry: the service runs it to its end, and a second one must not start on the same file.
     */
    val recordingInUse: Boolean = false
) {
    /** Retry and Discard are offered; a busy entry shows progress instead. */
    val actionsOffered: Boolean get() = !retrying && !recordingInUse
}

/** A finished analysis whose summary has not been opened yet. */
data class PendingSetResult(
    val summary: SetSummary,
    val annotatedVideo: AnnotatedVideoInfo?,
    val playbackIsAnnotated: Boolean,
    val plateReanalysis: PlateReanalysis? = null
)

/**
 * Metadata for a freshly rendered annotated workout video (Feature 09).
 *
 * @property path Absolute path to the app-private MP4
 * @property sizeBytes File size used to show an estimate in the preview card
 * @property savedToGallery A copy is in the gallery, so closing the summary loses nothing
 */
data class AnnotatedVideoInfo(
    val path: String,
    val sizeBytes: Long,
    val savedToGallery: Boolean = false
)

/**
 * Which analysis pipeline a tracked set uses.
 */
enum class AnalysisMode {
    /** Legacy: lite model runs on every frame during the set. */
    REAL_TIME,

    /** Default: record video during the set, analyze afterwards with the heavy model. */
    POST_EXERCISE
}

/**
 * Progress of the post-exercise analysis, surfaced as a dismissible banner.
 */
data class AnalysisProgress(
    val currentFrame: Int,
    val totalFrames: Int,
    val percentComplete: Float,
    val currentRep: Int,
    /** Recordings waiting behind this analysis */
    val queued: Int = 0,
    /** Waiting for the set being recorded to end */
    val paused: Boolean = false
)

/**
 * The lifts the live rep counter is offered for. At about 5 frames per second the others
 * (cleans, snatches, jumps, deadlifts, air squats) are miscounted or missed.
 */
val REP_COUNTER_EXERCISES: Set<ExerciseType> = setOf(
    ExerciseType.BACK_SQUAT,
    ExerciseType.FRONT_SQUAT,
    ExerciseType.BENCH_PRESS
)
