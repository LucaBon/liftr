package com.liftr.ui.screens.workout

import com.liftr.domain.exercise.JumpPathWindow
import com.liftr.domain.exercise.RepFrame
import com.liftr.domain.model.JumpExcursion
import com.liftr.domain.model.JumpQuality
import com.liftr.domain.model.aggregateFormIssues
import com.liftr.domain.model.RepJumpData
import com.liftr.domain.model.CameraView
import com.liftr.domain.calculator.CameraViewClassifier
import com.liftr.domain.calculator.CenterOfMassCalculator
import com.liftr.domain.model.JumpMechanics
import android.content.Context
import android.net.Uri
import androidx.camera.core.ImageProxy
import androidx.camera.video.VideoRecordEvent
import androidx.core.content.ContextCompat
import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.liftr.R
import com.liftr.data.export.VideoShareManager
import com.liftr.service.VideoAnalysisService
import com.liftr.vision.adapter.ImageProxyFrameSource
import com.liftr.vision.camera.CameraManager
import com.liftr.vision.camera.PostExerciseRecorder
import com.liftr.vision.camera.VideoRecordingManager
import dagger.hilt.android.qualifiers.ApplicationContext
import com.liftr.domain.exercise.BarPathAnalyzer
import com.liftr.domain.exercise.normalizedXY
import com.liftr.domain.exercise.trackingPoint
import com.liftr.domain.exercise.ExercisePhaseState
import com.liftr.domain.model.FormIssue
import com.liftr.domain.exercise.RepQualityScorer
import com.liftr.domain.exercise.TempoAdherence
import com.liftr.domain.exercise.TempoCue
import com.liftr.domain.exercise.TempoState
import com.liftr.domain.exercise.TempoTracker
import com.liftr.domain.exercise.VelocityLossState
import com.liftr.domain.exercise.VelocityLossTracker
import com.liftr.domain.exercise.strategy.JumpStrategy
import com.liftr.domain.feedback.IFeedbackEmitter
import com.liftr.domain.logging.Logger
import com.liftr.domain.model.AggregateFormIssue
import com.liftr.domain.model.CatchType
import com.liftr.domain.model.BarPathData
import com.liftr.domain.model.BarPathPoint
import com.liftr.domain.model.TempoPrescription
import com.liftr.domain.model.CalibrationData
import com.liftr.domain.model.DepthValidationResult
import com.liftr.domain.model.ExerciseType
import com.liftr.domain.model.FeedbackEvent
import com.liftr.domain.model.PoseKeypoint
import com.liftr.domain.model.PoseResult
import com.liftr.domain.model.Rep
import com.liftr.domain.model.RepQualityScore
import com.liftr.domain.model.BarTrackSource
import com.liftr.domain.model.Set
import com.liftr.vision.video.VideoFrameExtractor
import com.liftr.domain.model.SetSummary
import com.liftr.domain.model.VbtZone
import com.liftr.domain.model.Workout
import com.liftr.domain.model.WorkoutDraft
import com.liftr.domain.repository.CalibrationRepository
import com.liftr.domain.repository.SettingsKeys
import com.liftr.domain.repository.countdownSecondsFrom
import com.liftr.domain.repository.SettingsRepository
import com.liftr.domain.repository.VideoStorageRepository
import com.liftr.domain.repository.WorkoutDraftRepository
import com.liftr.domain.usecase.AnalyzeRepUseCase
import com.liftr.domain.usecase.ProcessWorkoutFrameUseCase
import com.liftr.domain.usecase.FrameProcessingResult
import com.liftr.domain.usecase.CheckPersonalRecordsUseCase
import com.liftr.domain.usecase.LogManualSetUseCase
import com.liftr.domain.usecase.SaveWorkoutUseCase
import com.liftr.domain.repository.CustomExerciseRepository
import com.liftr.domain.value.Kilograms
import com.liftr.domain.value.Meters
import com.liftr.domain.value.MetersPerSecond
import com.liftr.domain.value.RepCount
import com.liftr.domain.value.Watts
import com.liftr.domain.vision.IPoseDetector
import com.liftr.ui.common.UiError
import com.liftr.ui.common.toUiError
import com.liftr.domain.model.MovementPhase
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.delay
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.*
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.util.Date
import java.util.concurrent.atomic.AtomicLong
import java.io.File
import javax.inject.Inject
import kotlin.math.roundToInt

@HiltViewModel
class WorkoutViewModel @Inject constructor(
    private val processFrameUseCase: ProcessWorkoutFrameUseCase,
    private val analyzeRepUseCase: AnalyzeRepUseCase,
    private val saveWorkoutUseCase: SaveWorkoutUseCase,
    private val checkPersonalRecordsUseCase: CheckPersonalRecordsUseCase,
    private val logManualSetUseCase: LogManualSetUseCase,
    private val customExerciseRepository: CustomExerciseRepository,
    private val calibrationRepository: CalibrationRepository,
    private val settingsRepository: SettingsRepository,
    private val feedbackEmitter: IFeedbackEmitter,
    private val videoRecordingManager: VideoRecordingManager,
    private val postExerciseRecorder: PostExerciseRecorder,
    private val videoStorageRepository: VideoStorageRepository,
    private val workoutDraftRepository: WorkoutDraftRepository,
    private val videoShareManager: VideoShareManager,
    private val cameraManager: CameraManager,
    private val poseDetector: IPoseDetector,
    private val realTimeModeGate: RealTimeModeGate,
    @ApplicationContext private val context: Context,
    private val logger: Logger,
    private val savedStateHandle: SavedStateHandle
) : ViewModel() {

    companion object {
        private const val TAG = "WorkoutViewModel"
        private const val KEY_EXERCISE = "exercise_type"
        private const val KEY_WEIGHT = "weight"
        private const val KEY_TARGET_REPS = "target_reps"
        // Camera view check: judge the last few seconds (enough preview snapshots at 2/s)
        private const val VIEW_WINDOW_MS = 3000L
        // Self-heal: how long to wait for an async camera rebind to produce a
        // VideoCapture before giving up, and how often to poll for it.
        private const val REBIND_TIMEOUT_MS = 2500L
        private const val REBIND_POLL_MS = 100L
        private const val COUNTDOWN_TICK_MS = 1000L
    }

    // IMPROVE-7: Restore user selections after process death
    private val _uiState = MutableStateFlow(
        (savedStateHandle.get<String>(KEY_EXERCISE)
            ?.let { name -> ExerciseType.entries.find { it.name == name } }
            ?: ExerciseType.FRONT_SQUAT).let { exercise ->
        WorkoutState(
        selectedExercise = exercise,
        weight = weightFor(exercise),
        targetReps = RepCount(savedStateHandle.get<Int>(KEY_TARGET_REPS) ?: 5)
        )
    })
    val uiState: StateFlow<WorkoutState> = _uiState.asStateFlow()

    private var calibrationData: CalibrationData? = null
    private var exerciseState = ExercisePhaseState.initial()  // Immutable state for thread safety

    // VBT settings loaded from repository
    @Volatile private var velocityLossThreshold = VelocityLossState.DEFAULT_THRESHOLD
    @Volatile private var vbtZonesEnabled = true

    private var noPoseFrameCount = 0
    // Thread-safe: read/written from coroutines (BUG-G fix)
    private val lastNoPoseLogTime = AtomicLong(0L)

    // IMPROVE-1: AtomicReference holds latest frame. Old frames are closed immediately
    // when replaced, preventing memory buildup on slow devices.
    private val latestFrame = java.util.concurrent.atomic.AtomicReference<ImageProxy?>(null)
    @Volatile private var isProcessingFrame = false

    /**
     * Bumped whenever a set starts or stops. Frames captured under one
     * generation must not apply their results under another — frame processing
     * is asynchronous, so a result can land after the set it belongs to is over.
     */
    @Volatile private var setGeneration = 0

    /** Guards against a second save being started while one is in flight. */
    private var isSaving = false

    // Track previous rep count to detect new reps
    private var previousRepCount = 0

    // --- Bar Path: real-time state for overlay ---
    private val _currentBarPathPoints = MutableStateFlow<List<BarPathPoint>>(emptyList())
    val currentBarPathPoints: StateFlow<List<BarPathPoint>> = _currentBarPathPoints.asStateFlow()

    // --- Rep Quality Scoring: per-rep accumulators ---
    private var currentRepBarPathPoints = mutableListOf<BarPathPoint>()
    private var jumpPath = JumpPathWindow()

    /** Recent shoulder width ratios (time, ratio) for the pre-set camera view check. */
    private val viewSamples = ArrayDeque<Pair<Long, Float>>()
    private var currentJumpExcursion: JumpExcursion? = null
    private var currentRepFormIssues = mutableListOf<FormIssue>()
    // Buffered frames for the in-progress rep. Drained into AnalyzeRepUseCase
    // on rep completion so the heavy form/metric work never runs per-frame.
    private var currentRepPoses = mutableListOf<RepFrame>()
    private var currentRepEccentricStartTime: Long = 0L
    private var currentRepBottomTime: Long = 0L
    private var currentRepDepthValidation: DepthValidationResult? = null
    private var previousPhase: MovementPhase = MovementPhase.IDLE

    // --- Auto-stop on target reps ---
    @Volatile private var autoStopOnTargetReps = true
    private var autoStopFiredForCurrentSet = false

    // --- Rep Quality Scoring: per-set accumulators ---
    private var setRepScores = mutableListOf<RepQualityScore>()
    private var setRepVelocities = mutableListOf<MetersPerSecond>()
    private var setJumpHeights = mutableListOf<Meters>()
    private var setApexHeights = mutableListOf<Meters?>()
    private var setPeakPowers = mutableListOf<Watts?>()
    private var setCatchTypes = mutableListOf<CatchType?>()
    private var setJumpQualities = mutableListOf<JumpQuality>()
    private var setMechanics = mutableListOf<JumpMechanics?>()
    private var setContactTimesMs = mutableListOf<Float?>()
    private var setReactiveStrengthIndices = mutableListOf<Float?>()
    private var previousConcentricDurations = mutableListOf<Float>()

    // --- Bar Path: per-set analyzed paths ---
    private var setBarPaths = mutableListOf<BarPathData>()

    // --- Per-set Rep domain objects for persistence ---
    private var setReps = mutableListOf<Rep>()

    // --- Session-level accumulators for workout persistence ---
    private val completedSets = mutableListOf<Set>()

    /** Sets handed to [saveWorkout] whose write has not succeeded yet: still part of the draft. */
    private var setsBeingSaved = emptyList<Set>()

    /** Reads back the draft of an interrupted workout; nothing writes the draft before it ends. */
    private val draftRestored: Job

    /** Tap re-analyses in flight, by raw recording path: which set each will replace. */
    private val pendingReanalyses = mutableMapOf<String, PlateReanalysis>()

    /**
     * What each analysis handed to the service was asked to do, by recording path, so a failed
     * one can be run again exactly as it was (lift, load, calibration, tempo and capture rate
     * of the time, not the athlete's current selection).
     */
    private class AnalysisRequest(
        val exercise: ExerciseType,
        val weight: Kilograms,
        val targetReps: Int,
        val calibration: CalibrationData,
        val tempoPrescription: TempoPrescription?,
        val plateSeed: Pair<Float, Float>?
    )
    private val analysisRequests = mutableMapOf<String, AnalysisRequest>()

    /** Capture rate of each analyzed recording, so a re-analysis reads the file the same way. */
    private val analysisCaptureFps = mutableMapOf<String, Int?>()
    private var workoutStartTime: Long = 0L

    // --- Tempo Training ---
    private var tempoState: TempoState? = null
    @Volatile private var tempoModeEnabled = false
    private var lastTempoCountdownSecond = -1

    // --- Rest Timer ---
    private var restTimerJob: Job? = null
    @Volatile private var restTimerEnabled = true
    @Volatile private var restDurationDefault = SettingsKeys.DEFAULT_REST_DURATION_SECONDS

    // --- Post-exercise analysis (Feature 17) ---
    /** What the live rep counter would do for the exercise and mode now: setting, lift and mode all agree. */
    @Volatile private var repCounterEnabled = false
    @Volatile private var repCounterSetting = false
    private var recordingTimerJob: Job? = null

    // --- Get-ready countdown and volume key ---
    private var countdownJob: Job? = null
    @Volatile private var countdownSeconds = SettingsKeys.DEFAULT_GET_READY_COUNTDOWN_SECONDS
    @Volatile private var volumeKeyEnabled = false

    // Above init: the collectors init launches read these.
    /**
     * Identifies this workout's analyses, so their results come back here and nowhere else.
     * It changes when the athlete abandons the analyses in flight: everything the old owner
     * still produces is dropped by the result bus, so it can never be mistaken for a newer set.
     */
    private val analysisOwner = MutableStateFlow(java.util.UUID.randomUUID().toString())

    /** A stopped recording CameraX is still writing out; analyses keep waiting. */
    private val recordingFinalizing = MutableStateFlow(false)

    init {
        logger.d(TAG, "WorkoutViewModel initialized")
        draftRestored = viewModelScope.launch { restoreDraft() }
        observePoseAvailability()
        viewModelScope.launch {
            calibrationRepository.getCalibrationData().collect { calibration ->
                calibrationData = calibration
                logger.i(TAG, "Calibration data loaded: pixelsPerMeter=${calibration?.pixelsPerMeter}, isCalibrated=${calibration != null}")
            }
        }
        loadVbtSettings()
        loadFeedbackSettings()
        loadRestTimerSettings()
        loadTempoSettings()
        loadAutoStopSettings()
        loadCountdownSettings()
        loadCustomExerciseNames()
        loadAnalysisModeSettings()
        observeAnalysisService()
        viewModelScope.launch {
            settingsRepository.getBooleanSetting(SettingsKeys.CALIBRATION_IS_DEFAULT, false)
                .collect { isDefault -> _uiState.update { it.copy(calibrationIsDefault = isDefault) } }
        }
    }

    /**
     * The notification prompt was raised in this session: not raised again. Whether this device
     * ever asked is the screen's to check (a device-local flag, not a setting that travels).
     */
    private var notificationPromptOffered = false

    /**
     * The first analysis is on its way: ask the screen to offer the notification permission once.
     * Called after the hand-over, so the analysis never waits for the answer.
     */
    private fun raiseNotificationPromptOnce() {
        if (notificationPromptOffered) return
        notificationPromptOffered = true
        _uiState.update { it.copy(notificationPromptPending = true) }
    }

    /** The screen answered the notification prompt (or had nothing to ask); whatever the answer, it ends here. */
    fun onNotificationPermissionHandled() {
        _uiState.update { it.copy(notificationPromptPending = false) }
    }

    /** Hides the default-height banner until the athlete next opens the screen. */
    fun dismissDefaultHeightBanner() {
        _uiState.update { it.copy(defaultHeightBannerDismissed = true) }
    }

    /**
     * The landmarker is created lazily by the first live frame, so availability is learned
     * (and can be regained) after init. Surface a friendly message (instead of crashing) when
     * on-device pose detection couldn't load: camera tracking is disabled, manual entry works.
     */
    private fun observePoseAvailability() {
        viewModelScope.launch {
            poseDetector.availability.collect { available ->
                val unavailableText = context.getString(R.string.pose_detection_unavailable)
                if (!available) logger.w(TAG, "Pose detection unavailable on this device")
                _uiState.update { state ->
                    val shown = state.error
                    state.copy(
                        poseDetectionAvailable = available,
                        error = when {
                            !available -> UiError.Message(unavailableText)
                            shown == UiError.Message(unavailableText) -> null
                            else -> shown
                        }
                    )
                }
            }
        }
    }

    // ── Post-exercise analysis (Feature 17) ──────────────────────────

    private fun loadAnalysisModeSettings() {
        viewModelScope.launch {
            settingsRepository.getStringSetting(
                SettingsKeys.ANALYSIS_MODE,
                SettingsKeys.ANALYSIS_MODE_POST_EXERCISE
            ).collect { mode ->
                // A shipped build always records, whatever an earlier tester stored.
                val parsed = when {
                    mode == SettingsKeys.ANALYSIS_MODE_REAL_TIME && realTimeModeGate.allowed -> AnalysisMode.REAL_TIME
                    else -> AnalysisMode.POST_EXERCISE
                }
                _uiState.update { it.copy(analysisMode = parsed) }
                refreshRepCounter()
            }
        }
        viewModelScope.launch {
            settingsRepository.getBooleanSetting(
                SettingsKeys.LIGHTWEIGHT_REP_COUNTER,
                false
            ).collect { enabled ->
                repCounterSetting = enabled
                refreshRepCounter()
            }
        }
    }

    /**
     * The counter exists only in post-exercise mode and only for the lifts it can count
     * at about 5 frames per second. Elsewhere the camera binds without the analysis use
     * case and the HUD stays off.
     */
    private fun refreshRepCounter() {
        val current = _uiState.value
        // A release build ignores a stored "on": the gate wins over the setting.
        val enabled = realTimeModeGate.repCounterAllowed &&
            repCounterSetting &&
            current.analysisMode == AnalysisMode.POST_EXERCISE &&
            current.selectedExercise in REP_COUNTER_EXERCISES
        _uiState.update { it.copy(repCounterEnabled = enabled) }
        repCounterEnabled = enabled
    }

    /**
     * Observes the global analysis service state and folds it into UI state.
     * On completion the analyzed set is persisted exactly like a real-time set.
     */
    @OptIn(ExperimentalCoroutinesApi::class)
    private fun observeAnalysisService() {
        viewModelScope.launch {
            VideoAnalysisService.analysisState.collect { state ->
                when (state) {
                    is VideoAnalysisService.AnalysisState.Analyzing -> _uiState.update {
                        it.copy(
                            analysisProgress = state.toProgress(),
                            analysisRunIndex = state.runIndex,
                            analysisError = null
                        )
                    }
                    // Queue drained: the next analysis gets its banner back.
                    is VideoAnalysisService.AnalysisState.Idle -> _uiState.update {
                        it.copy(analysisProgress = null, analysisProgressDismissed = false)
                    }
                    else -> Unit
                }
            }
        }
        viewModelScope.launch {
            analysisOwner.flatMapLatest { VideoAnalysisService.results(it) }.collect { result ->
                when (result) {
                    is VideoAnalysisService.AnalysisState.Complete -> onAnalysisComplete(result)
                    is VideoAnalysisService.AnalysisState.Error -> {
                        logger.e(TAG, "Analysis error: ${result.message}")
                        analysisSettled()
                        recordFailure(result.recordingPath, result.message)
                        // An analysis that failed to start never ran, so no
                        // Idle follows to drop its banner: drop it here unless
                        // another analysis is still running.
                        val running = VideoAnalysisService.analysisState.value !is
                            VideoAnalysisService.AnalysisState.Idle
                        _uiState.update {
                            if (running) {
                                it.copy(analysisError = result.message)
                            } else {
                                it.copy(
                                    analysisError = result.message,
                                    analysisProgress = null,
                                    analysisProgressDismissed = false
                                )
                            }
                        }
                    }
                    else -> Unit
                }
            }
        }
        // Analyses wait while a set is recorded, and until its file is
        // written out, so they never compete with it.
        viewModelScope.launch {
            combine(
                _uiState.map { it.isRecording || it.isVideoRecording },
                recordingFinalizing
            ) { recording, finalizing -> recording || finalizing }
                .distinctUntilChanged()
                .collect { VideoAnalysisService.setRecordingActive(it) }
        }
    }

    /**
     * An analysis that finished no longer needs its request. A [VideoAnalysisService.AnalysisState.Complete]
     * always carries its source path; requests left behind are errors without a recording path.
     */
    private fun forgetRequest(recordingPath: String?) {
        recordingPath?.let {
            analysisRequests.remove(it)
            dropFailedAnalysis(it)
        }
    }

    /**
     * Keeps a failed analysis that left its recording behind, so it can be retried. A repeat
     * failure replaces its entry where it stands.
     */
    private fun recordFailure(path: String?, message: String) {
        val request = path?.let { analysisRequests[it] } ?: return
        val failed = FailedAnalysis(
            recordingPath = path,
            exercise = request.exercise,
            weight = request.weight,
            targetReps = RepCount(request.targetReps),
            message = message,
            failedAtMs = System.currentTimeMillis()
        )
        _uiState.update { state ->
            val known = state.failedAnalyses.any { it.recordingPath == path }
            state.copy(
                failedAnalyses = if (known) {
                    state.failedAnalyses.map { if (it.recordingPath == path) failed else it }
                } else {
                    state.failedAnalyses + failed
                }
            )
        }
    }

    private fun onAnalysisComplete(state: VideoAnalysisService.AnalysisState.Complete) {
        analysisSettled()
        forgetRequest(state.sourceVideoPath)
        val playbackFile = java.io.File(state.recordedVideoPath)
            .takeIf { it.exists() && it.length() > 0 }
        val tapped = state.sourceVideoPath?.let { pendingReanalyses.remove(it) }
        val setKey = saveAnalyzedSet(state.summary, tapped)
        // The raw recording survives only for a plate-tracked set whose plate was
        // not found (or when it is the playback file itself): offer the tap again.
        val keptRaw = state.sourceVideoPath?.takeIf { java.io.File(it).exists() }
        val offer = if (
            keptRaw != null &&
            state.summary.exerciseType.tracksBarPlate() &&
            state.summary.barTrackSource == BarTrackSource.LANDMARKS
        ) PlateReanalysis(keptRaw, setKey, tapped = tapped != null) else null
        val result = PendingSetResult(
            summary = state.summary,
            annotatedVideo = playbackFile?.let { AnnotatedVideoInfo(it.absolutePath, it.length()) },
            playbackIsAnnotated = state.annotatedVideoPath != null &&
                playbackFile?.absolutePath == state.annotatedVideoPath,
            plateReanalysis = offer
        )
        _uiState.update { current ->
            // The athlete may already be recording the next set: leave the
            // recording alone (clearing its flag rebinds the camera and kills
            // it). Never pop a summary over it, nor replace one being read:
            // queue it, oldest first, to be opened from the chip.
            val recordingNext = current.setRunningOrStarting
            if (recordingNext || current.isSummaryOpen || current.analysisBannerHidden) {
                current.copy(
                    pendingResults = current.pendingResults + result,
                    // Its "View results" can only open it once nothing is in
                    // the way; otherwise the chip is the notice.
                    analysisCompleteMessage = if (!recordingNext && !current.isSummaryOpen) {
                        context.getString(R.string.analysis_complete_snackbar)
                    } else {
                        null
                    }
                )
            } else {
                current.showing(result)
            }
        }
    }

    /**
     * Persists a set produced by post-exercise analysis. Mirrors the tail of the
     * real-time [stopRecording] (accumulate set, PR check). It never touches the rest timer.
     *
     * A tap re-analysis ([reanalysis]) replaces the set it was made from instead of
     * adding one: the session holds it once and the PR check sees only the replacing
     * set (session tonnage is counted once).
     *
     * @return the key ([Set.timestamp]) of the session set this result stands for, or null
     */
    private fun saveAnalyzedSet(summary: SetSummary, reanalysis: PlateReanalysis? = null): Long? {
        // A recording started and stopped by mistake: nothing to keep.
        if (summary.completedReps.value == 0) {
            logger.i(TAG, "Analyzed ${summary.exerciseType} set has no reps, not saved")
            return reanalysis?.setKey
        }
        if (completedSets.isEmpty() && workoutStartTime == 0L) {
            workoutStartTime = System.currentTimeMillis()
        }
        val now = System.currentTimeMillis()
        val reps = summary.repScores.mapIndexed { index, score ->
            val v = summary.repVelocities.getOrNull(index) ?: MetersPerSecond(0f)
            val eccentric = summary.repEccentricDurations.getOrNull(index) ?: 0f
            val concentric = summary.repConcentricDurations.getOrNull(index) ?: 0f
            val pauseMs = summary.repPauseMs.getOrNull(index)
            Rep(
                setId = 0,
                repNumber = index + 1,
                peakVelocity = summary.repPeakVelocities.getOrNull(index) ?: v,
                avgVelocity = v,
                timeUnderTension = eccentric + (pauseMs ?: 0L) / 1000f + concentric,
                rangeOfMotion = summary.repRangeOfMotion.getOrNull(index) ?: Meters(0f),
                startPosition = Meters(0f),
                endPosition = Meters(0f),
                eccentricDuration = eccentric,
                concentricDuration = concentric,
                velocityProfile = emptyList(),
                positionProfile = emptyList(),
                timestamp = now,
                qualityScore = score.totalScore,
                scoreParts = score.parts,
                meanEccentricVelocity = summary.repEccentricVelocities.getOrNull(index)?.value,
                bottomPauseMs = pauseMs
            )
        }
        val completedSet = Set(
            workoutId = 0,
            exerciseType = summary.exerciseType,
            weight = summary.weight,
            targetReps = summary.targetReps,
            completedReps = summary.completedReps,
            avgVelocity = summary.avgVelocity,
            peakVelocity = summary.peakVelocity,
            // Suspect jumps never make a personal record.
            jumpHeight = summary.recordJumpHeight,
            timestamp = now,
            reps = withCatchTypes(withJumpData(reps, summary), summary)
        )
        val update = applyAnalyzedSet(completedSets, completedSet, reanalysis)
        if (update.action == AnalyzedSetAction.SKIP) {
            logger.i(TAG, "Re-analyzed set is no longer in the session, not saved again")
            return reanalysis?.setKey
        }
        completedSets.clear()
        completedSets.addAll(update.sets)
        _uiState.update { it.copy(completedSetCount = completedSets.size) }
        syncDraft()
        logger.i(TAG, "Analyzed set ${update.action} (${completedSets.size} sets in session)")

        checkForPersonalRecords(completedSet)

        // A re-analysis is not a new set: no rest to start.
        if (update.action == AnalyzedSetAction.REPLACE) return completedSet.timestamp

        // No rest timer here: rest counts from the Stop press (stopPostExerciseRecording),
        // however late the result arrives, and an imported video is not a set just ended.
        return completedSet.timestamp
    }

    /**
     * Attach each jump's measurements and center-of-mass path to its rep, so
     * they are saved with the set; reps of other exercises are unchanged.
     */
    private fun withJumpData(reps: List<Rep>, summary: SetSummary): List<Rep> {
        if (!summary.exerciseType.isJumpExercise()) return reps
        return reps.mapIndexed { index, rep ->
            val height = summary.repJumpHeights.getOrNull(index) ?: return@mapIndexed rep
            rep.copy(
                jump = RepJumpData.from(
                    flightHeightCm = height.value * 100f,
                    apexHeightCm = summary.repApexHeights.getOrNull(index)?.let { it.value * 100f },
                    barPath = summary.repBarPaths.getOrNull(index),
                    peakPowerW = summary.repPeakPowers.getOrNull(index)?.value,
                    mechanics = summary.repMechanics.getOrNull(index),
                    contactTimeMs = summary.repContactTimesMs.getOrNull(index),
                    reactiveStrengthIndex = summary.repReactiveStrengthIndices.getOrNull(index)
                )
            )
        }
    }

    /** Attach each rep's catch (snatch, clean) so it is saved with the set. */
    private fun withCatchTypes(reps: List<Rep>, summary: SetSummary): List<Rep> =
        reps.mapIndexed { index, rep -> rep.copy(catchType = summary.repCatchTypes.getOrNull(index)) }

    /** Dismiss the post-analysis error banner. */
    fun clearAnalysisError() {
        _uiState.update { it.copy(analysisError = null) }
    }

    /** Hide the analysis progress banner; analysis keeps running in background. */
    fun dismissAnalysisProgress() {
        _uiState.update {
            it.copy(analysisProgressDismissed = true, dismissedRunIndex = it.analysisRunIndex)
        }
    }

    /** Bring the progress banner back from the small indicator. */
    fun showAnalysisProgress() {
        _uiState.update { it.copy(analysisProgressDismissed = false) }
    }

    /** Open the oldest summary not seen yet; the chip keeps counting the rest. */
    fun showPendingAnalysisResults() {
        _uiState.update {
            val next = it.pendingResults.firstOrNull()
            if (it.isSummaryOpen || next == null) {
                it.copy(analysisCompleteMessage = null)
            } else {
                it.copy(analysisCompleteMessage = null, pendingResults = it.pendingResults.drop(1)).showing(next)
            }
        }
    }

    fun clearAnalysisCompleteMessage() {
        _uiState.update { it.copy(analysisCompleteMessage = null) }
    }

    private fun startRecordingTimer() {
        recordingTimerJob?.cancel()
        _uiState.update { it.copy(recordingElapsedSeconds = 0) }
        recordingTimerJob = viewModelScope.launch {
            while (true) {
                delay(1000)
                _uiState.update { it.copy(recordingElapsedSeconds = it.recordingElapsedSeconds + 1) }
            }
        }
    }

    private fun stopRecordingTimer() {
        recordingTimerJob?.cancel()
        recordingTimerJob = null
    }

    private fun loadAutoStopSettings() {
        viewModelScope.launch {
            settingsRepository.getBooleanSetting(
                SettingsKeys.AUTO_STOP_ON_TARGET_REPS,
                true
            ).collect { enabled ->
                autoStopOnTargetReps = enabled
            }
        }
    }

    private fun loadCountdownSettings() {
        viewModelScope.launch {
            settingsRepository.getFloatSetting(
                SettingsKeys.GET_READY_COUNTDOWN_SECONDS,
                SettingsKeys.DEFAULT_GET_READY_COUNTDOWN_SECONDS.toFloat()
            ).collect { seconds ->
                countdownSeconds = countdownSecondsFrom(seconds)
            }
        }
        viewModelScope.launch {
            settingsRepository.getBooleanSetting(SettingsKeys.VOLUME_KEY_START_STOP, false)
                .collect { enabled -> volumeKeyEnabled = enabled }
        }
    }

    private fun loadVbtSettings() {
        viewModelScope.launch {
            settingsRepository.getBooleanSetting(
                SettingsKeys.VBT_ZONES_ENABLED,
                true
            ).collect { enabled ->
                vbtZonesEnabled = enabled
                _uiState.update { it.copy(vbtZonesEnabled = enabled) }
            }
        }
        viewModelScope.launch {
            settingsRepository.getFloatSetting(
                SettingsKeys.VELOCITY_LOSS_THRESHOLD,
                VelocityLossState.DEFAULT_THRESHOLD
            ).collect { threshold ->
                velocityLossThreshold = threshold
                // Update the current loss state's threshold if not mid-set
                if (!_uiState.value.isRecording) {
                    _uiState.update {
                        it.copy(velocityLossState = VelocityLossTracker.reset(threshold))
                    }
                }
            }
        }
    }

    private fun loadFeedbackSettings() {
        viewModelScope.launch {
            settingsRepository.getBooleanSetting(
                SettingsKeys.AUDIO_FEEDBACK_ENABLED,
                true
            ).collect { enabled ->
                feedbackEmitter.setAudioEnabled(enabled)
            }
        }
        viewModelScope.launch {
            settingsRepository.getBooleanSetting(
                SettingsKeys.HAPTIC_FEEDBACK_ENABLED,
                true
            ).collect { enabled ->
                feedbackEmitter.setHapticEnabled(enabled)
            }
        }
        viewModelScope.launch {
            settingsRepository.getStringSetting(
                SettingsKeys.FEEDBACK_LANGUAGE,
                com.liftr.domain.feedback.FeedbackLanguage.DEFAULT.name
            ).collect { name ->
                feedbackEmitter.setLanguage(
                    com.liftr.domain.feedback.FeedbackLanguage.fromString(name)
                )
            }
        }
        viewModelScope.launch {
            settingsRepository.getStringSetting(
                SettingsKeys.FEEDBACK_VERBOSITY,
                com.liftr.domain.feedback.FeedbackVerbosity.DEFAULT.name
            ).collect { name ->
                feedbackEmitter.setVerbosity(
                    com.liftr.domain.feedback.FeedbackVerbosity.fromString(name)
                )
            }
        }
        viewModelScope.launch {
            settingsRepository.getStringSetting(
                SettingsKeys.FEEDBACK_TTS_ENGINE,
                ""
            ).collect { pkg ->
                feedbackEmitter.setTtsEngine(pkg.takeIf { it.isNotBlank() })
            }
        }
    }

    /**
     * Process camera frame with backpressure (IMPROVE-1).
     * If processing is slower than the camera frame rate, intermediate frames
     * are dropped and their ImageProxy closed immediately to free camera buffers.
     */
    fun processFrame(imageProxy: ImageProxy) {
        // Replace the latest frame, closing the old one if it wasn't processed yet
        val oldFrame = latestFrame.getAndSet(imageProxy)
        oldFrame?.close()

        // Only launch processing if not already running
        if (!isProcessingFrame) {
            isProcessingFrame = true
            viewModelScope.launch {
                try {
                    // Drain: take the latest frame for processing
                    val frame = latestFrame.getAndSet(null) ?: return@launch
                    // Tie this frame to the set it was captured in, so a result
                    // that lands after the set boundary can be discarded.
                    val generation = setGeneration
                    val result = processFrameUseCase(
                        ProcessWorkoutFrameUseCase.Params(
                            frame = ImageProxyFrameSource(frame),
                            timestamp = System.currentTimeMillis(),
                            calibrationData = calibrationData,
                            exerciseType = _uiState.value.selectedExercise,
                            isRecording = _uiState.value.isRecording,
                            exerciseState = exerciseState,
                            currentRepCount = _uiState.value.repCount.value,
                            weight = _uiState.value.weight
                        )
                    )
                    if (generation != setGeneration) {
                        // The set was stopped (and possibly a new one started)
                        // while this frame was in flight. Applying it now would
                        // overwrite the fresh state with the previous set's
                        // mid-rep phase and rep count — which can immediately
                        // re-trigger auto-stop and bank a garbage set.
                        logger.d(TAG, "Dropping frame result from previous set")
                        return@launch
                    }
                    handleFrameProcessingResult(result)
                } finally {
                    isProcessingFrame = false
                }
            }
        }
    }

    /** Applies a completed rep's velocity to the VBT zone and the velocity-loss tracker. */
    private fun withVbt(
        state: WorkoutState,
        lossBefore: VelocityLossState,
        repAvgVelocity: MetersPerSecond
    ): WorkoutState {
        val newLossState = VelocityLossTracker.update(lossBefore, repAvgVelocity)
        if (newLossState.shouldStop) {
            logger.i(TAG, "VBT: Velocity loss threshold exceeded " +
                "(${(newLossState.currentLossPercent * 100).toInt()}% > " +
                "${(newLossState.threshold * 100).toInt()}%)")
        }
        return state.copy(
            vbtZone = if (vbtZonesEnabled) VbtZone.fromVelocity(repAvgVelocity) else state.vbtZone,
            velocityLossState = newLossState
        )
    }

    private suspend fun handleFrameProcessingResult(result: FrameProcessingResult) {
        when (result) {
            is FrameProcessingResult.Success -> {
                // Update exercise state with new immutable state from phase detection
                result.phaseResult?.let { phaseResult ->
                    exerciseState = phaseResult.newState
                }

                val newRepCount = result.phaseResult?.repCount ?: _uiState.value.repCount.value
                val repJustCounted = result.phaseResult?.repCounted == true
                val newPhase = result.phaseResult?.newState?.currentPhase ?: previousPhase

                // The live counter beside a video recording only counts: the saved set comes
                // from the analysis of the video, so nothing is scored or measured here.
                val countOnly = _uiState.value.isVideoRecording

                // Rep quality: collect data and detect phase transitions
                if (_uiState.value.isRecording && !countOnly) {
                    collectRepQualityData(result, newPhase, repJustCounted)
                }

                onViewSample(result.poseResult)

                _uiState.update { state ->
                    var updatedState = state.copy(
                        poseResult = result.poseResult,
                        velocityData = result.velocityData,
                        repCount = RepCount(newRepCount),
                        calibrationQuality = result.calibrationQuality,
                        lastJumpHeight = if (countOnly) state.lastJumpHeight
                            else result.phaseResult?.jump?.height ?: state.lastJumpHeight,
                        error = null
                    )

                    // VBT: Update zone and velocity loss on rep completion
                    val repAvgVelocity = repVelocityOf(result)
                    if (repJustCounted && repAvgVelocity != null && !countOnly) {
                        updatedState = withVbt(updatedState, state.velocityLossState, repAvgVelocity)
                    }

                    updatedState
                }

                // Feedback: emit events after state update (only when recording)
                if (_uiState.value.isRecording) {
                    emitFeedbackEvents(result, repJustCounted, newRepCount, countOnly)
                }

                previousRepCount = newRepCount
                previousPhase = newPhase
            }

            is FrameProcessingResult.NoPoseDetected -> {
                noPoseFrameCount++
                val currentTime = System.currentTimeMillis()
                if (currentTime - lastNoPoseLogTime.get() > 2000) {
                    logger.w(TAG, "No pose detected (missed $noPoseFrameCount frames in last 2s)")
                    noPoseFrameCount = 0
                    lastNoPoseLogTime.set(currentTime)
                }
            }

            is FrameProcessingResult.NoCalibration -> {
                if (System.currentTimeMillis() % 5000 < 50) {
                    logger.w(TAG, "No calibration data available")
                }
            }

            is FrameProcessingResult.Error -> {
                logger.e(TAG, "Frame processing error: ${result.message}")
                result.cause?.let { error ->
                    _uiState.update { state ->
                        state.copy(
                            error = error.toUiError(
                                onRetry = { /* Retry logic if needed */ }
                            )
                        )
                    }
                }
            }
        }
    }

    /**
     * Collects per-rep quality data during recording.
     * Detects phase transitions and accumulates bar X positions and form issues.
     */
    private suspend fun collectRepQualityData(
        result: FrameProcessingResult.Success,
        newPhase: MovementPhase,
        repJustCounted: Boolean
    ) {
        val now = System.currentTimeMillis()

        // A deadlift rep is the pull: it starts leaving the floor and ends at
        // lockout, so the lowering afterwards isn't part of it. Timing the pull
        // from here makes it the rep's concentric duration.
        if (_uiState.value.selectedExercise.startsWithConcentric() &&
            previousPhase == MovementPhase.IDLE && newPhase == MovementPhase.CONCENTRIC
        ) {
            currentRepBarPathPoints.clear()
            _currentBarPathPoints.value = emptyList()
            currentRepFormIssues.clear()
            currentRepPoses.clear()
            currentRepDepthValidation = null
            currentRepEccentricStartTime = 0L
            currentRepBottomTime = now
        }

        // Detect phase transitions
        if (newPhase != previousPhase) {
            when (newPhase) {
                MovementPhase.ECCENTRIC -> {
                    // New rep starting: reset per-rep accumulators
                    currentRepBarPathPoints.clear()
                    _currentBarPathPoints.value = emptyList()
                    currentRepFormIssues.clear()
                    currentRepPoses.clear()
                    currentRepDepthValidation = null
                    currentRepEccentricStartTime = now
                    currentRepBottomTime = 0L
                    // Clear the depth-not-reached flash once the lifter is
                    // descending into the next rep.
                    if (_uiState.value.lastRepDepthOk != null) {
                        _uiState.update { it.copy(lastRepDepthOk = null) }
                    }
                    // Reset tempo state for new rep
                    tempoState?.let { ts ->
                        tempoState = TempoTracker.reset(ts.prescription)
                        tempoState = TempoTracker.onPhaseTransition(tempoState!!, newPhase, now)
                        lastTempoCountdownSecond = -1
                    }
                }
                MovementPhase.BOTTOM -> {
                    currentRepBottomTime = now
                    // Store depth validation from phase result
                    result.phaseResult?.depthValidation?.let {
                        currentRepDepthValidation = it
                    }
                    tempoState?.let { ts ->
                        tempoState = TempoTracker.onPhaseTransition(ts, newPhase, now)
                    }
                }
                else -> {
                    // Update tempo state for CONCENTRIC and TOP transitions
                    tempoState?.let { ts ->
                        tempoState = TempoTracker.onPhaseTransition(ts, newPhase, now)
                    }
                }
            }
        }

        // Emit tempo cues every frame during recording
        tempoState?.let { ts ->
            val cue = TempoTracker.getCue(ts, now)
            _uiState.update { it.copy(tempoState = ts, tempoCue = cue) }
            emitTempoCueFeedback(cue, ts, now)
        }

        // Collect bar path position + buffer pose frames during active rep phases.
        // Form validation used to run per-frame here; it's now deferred to
        // AnalyzeRepUseCase at rep-completion time so the hot path stays light.
        if (newPhase in listOf(MovementPhase.ECCENTRIC, MovementPhase.BOTTOM, MovementPhase.CONCENTRIC)) {
            extractBarPathPoint(result.poseResult, result.velocityData, _uiState.value.selectedExercise)?.let {
                currentRepBarPathPoints.add(it)
                _currentBarPathPoints.value = currentRepBarPathPoints.toList()
            }
            currentRepPoses.add(RepFrame(result.poseResult, newPhase))
        }

        // A jump's path runs from the dip through the flight, which the phases
        // above leave out: keep every point and cut the window at landing.
        if (_uiState.value.selectedExercise.isJumpExercise()) {
            val point = extractBarPathPoint(result.poseResult, result.velocityData, _uiState.value.selectedExercise)
            val scale = calibrationData?.let { JumpPathWindow.cmPerUnitY(result.poseResult, it.userHeight) }
            jumpPath.onFrame(point, newPhase, now, scale)
            val jump = result.phaseResult?.jump
            if (repJustCounted && jump != null) {
                // Path points carry the wall clock, the jump's times the pose clock.
                val toWallClock = now - result.poseResult.timestamp
                val window = jumpPath.pathForLanding(
                    now, jump.flightTimeMs,
                    jump.takeoffAtMs?.let { it + toWallClock },
                    jump.landingAtMs?.let { it + toWallClock }
                )
                currentRepBarPathPoints.clear()
                currentRepBarPathPoints.addAll(window.points)
                // The dip from standing means nothing after a run-up.
                val excursion = window.excursion.takeUnless { _uiState.value.selectedExercise == ExerciseType.APPROACH_JUMP }
                currentJumpExcursion = excursion
                excursion?.let {
                    logger.i(TAG, "Jump: dip %.1f cm, peak %.1f cm above standing".format(it.countermovementCm, it.peakRiseCm))
                    logger.i(TAG, "Jump fit check: ${it.fitCheck?.describe() ?: "n/a"}")
                }
                _currentBarPathPoints.value = currentRepBarPathPoints.toList()
            }
        }

        // Score the rep when it completes
        if (repJustCounted) {
            // A rep complete at lockout (deadlift) reports its lockout here, scored as its depth part.
            result.phaseResult?.depthValidation?.let { currentRepDepthValidation = it }
            scoreCurrentRep(result, now)
        }
    }

    /**
     * Scores the just-completed rep and adds it to the set accumulators.
     * Also builds a Rep domain object for persistence.
     *
     * This is where the deferred form validation + metric calculation runs:
     * we replay the buffered poses through [AnalyzeRepUseCase] once per rep
     * instead of doing it every frame on the camera hot path.
     */
    private suspend fun scoreCurrentRep(result: FrameProcessingResult.Success, now: Long) {
        val eccentricDuration = if (currentRepBottomTime > 0 && currentRepEccentricStartTime > 0) {
            (currentRepBottomTime - currentRepEccentricStartTime) / 1000f
        } else 0f

        val concentricDuration = if (currentRepBottomTime > 0) {
            (now - currentRepBottomTime) / 1000f
        } else 0f

        // Calculate tempo adherence if in tempo mode
        val tempoAdherence: TempoAdherence? = tempoState?.let { ts ->
            // Finalize the concentric phase duration before scoring
            val finalizedState = TempoTracker.onPhaseTransition(ts, MovementPhase.IDLE, now)
            tempoState = TempoTracker.reset(ts.prescription)
            TempoTracker.calculateAdherence(finalizedState, _uiState.value.selectedExercise)
        }

        // Deferred heavy analysis over buffered rep frames.
        val calib = calibrationData
        val analysis: AnalyzeRepUseCase.Result? = if (calib != null && currentRepPoses.isNotEmpty()) {
            runCatching {
                analyzeRepUseCase(
                    AnalyzeRepUseCase.Params(
                        exerciseType = _uiState.value.selectedExercise,
                        calibrationData = calib,
                        weight = _uiState.value.weight,
                        bufferedFrames = currentRepPoses.toList(),
                        finalVelocityData = result.velocityData,
                        phaseState = exerciseState
                    )
                )
            }.onFailure {
                // Never swallow cancellation: the caller's scope is dying.
                if (it is kotlinx.coroutines.CancellationException) throw it
                logger.w(TAG, "AnalyzeRepUseCase failed: ${it.message}")
            }.getOrNull()
        } else null

        val analyzedFormIssues = analysis?.formValidation?.issues ?: emptyList()
        currentRepFormIssues.clear()
        currentRepFormIssues.addAll(analyzedFormIssues)

        val score = RepQualityScorer.scoreRep(
            exerciseType = _uiState.value.selectedExercise,
            depthValidation = currentRepDepthValidation,
            barXPositions = barXMeters(),
            eccentricDuration = eccentricDuration,
            concentricDuration = concentricDuration,
            previousConcentricDurations = previousConcentricDurations.toList(),
            formIssues = analyzedFormIssues,
            tempoAdherence = tempoAdherence
        )

        // Analyze bar path for this rep
        val barPathData = BarPathAnalyzer.analyze(
            repNumber = setRepScores.size + 1,
            points = currentRepBarPathPoints.toList(),
            excursion = currentJumpExcursion
        )
        currentJumpExcursion = null
        setBarPaths.add(barPathData)

        setRepScores.add(score)
        previousConcentricDurations.add(concentricDuration)
        setCatchTypes.add(analysis?.catchType)

        // Track per-rep velocity
        val jump = result.phaseResult?.jump
        val repAvgVelocity = repVelocityOf(result) ?: MetersPerSecond(0f)
        val repPeakVelocity = jump?.takeoffVelocity
            ?: result.velocityData?.instantaneous
            ?: MetersPerSecond(0f)
        repVelocityOf(result)?.let { setRepVelocities.add(it) }
        jump?.let {
            setJumpHeights.add(it.height)
            setApexHeights.add(it.apexHeight)
            // Power needs no per-rep state: a fresh strategy computes it.
            val strategy = JumpStrategy(_uiState.value.selectedExercise, logger)
            setPeakPowers.add(calib?.let { c -> strategy.peakPower(it, c, _uiState.value.weight) })
            setMechanics.add(calib?.let { c ->
                strategy.pushOffMechanics(it, barPathData.excursion, c, _uiState.value.weight)
            })
            setJumpQualities.add(JumpQuality.of(barPathData.excursion?.fitCheck))
            setContactTimesMs.add(it.contactTimeMs)
            setReactiveStrengthIndices.add(it.reactiveStrengthIndex)
        }

        // Build Rep domain object for persistence
        val rep = Rep(
            setId = 0, // assigned during persistence
            repNumber = setRepScores.size,
            peakVelocity = repPeakVelocity,
            avgVelocity = repAvgVelocity,
            timeUnderTension = eccentricDuration + concentricDuration,
            rangeOfMotion = Meters(0f),
            startPosition = Meters(0f),
            endPosition = Meters(0f),
            eccentricDuration = eccentricDuration,
            concentricDuration = concentricDuration,
            velocityProfile = emptyList(),
            positionProfile = emptyList(),
            timestamp = now,
            qualityScore = score.totalScore,
            scoreParts = score.parts
        )
        setReps.add(rep)

        logger.i(TAG, "Rep ${setRepScores.size} scored: ${score.totalScore}/100 " +
            "(depth=${score.depthScore}, barPath=${score.barPathScore}, " +
            "tempo=${score.tempoScore}, form=${score.formScore}) " +
            "grade=${score.grade.label}")

        // Update UI with latest rep score and depth cue (null when depth
        // validation wasn't applicable — e.g. non-squat lifts).
        val depthOk = currentRepDepthValidation?.isValid
        _uiState.update { it.copy(currentRepScore = score, lastRepDepthOk = depthOk) }
    }

    /**
     * The velocity a counted rep is judged by: a jump's takeoff velocity (from
     * flight time), otherwise the tracked bar velocity. Using takeoff velocity
     * lets VBT zones and velocity loss work unchanged for jumps.
     */
    private fun repVelocityOf(result: FrameProcessingResult.Success): MetersPerSecond? =
        result.phaseResult?.jump?.takeoffVelocity ?: result.velocityData?.average

    /** The rep's horizontal bar positions in meters; none without a scale, which scores as insufficient data. */
    private fun barXMeters(): List<Float> = when {
        (calibrationData?.pixelsPerMeter ?: 0f) <= 0f -> emptyList()
        else -> currentRepBarPathPoints.map { it.realWorldXCm / 100f }
    }

    /**
     * Extracts a full bar path point from the pose result and velocity data.
     * The tracked body part depends on the exercise type.
     */
    private fun extractBarPathPoint(
        poseResult: PoseResult,
        velocityData: com.liftr.domain.model.VelocityData?,
        exerciseType: ExerciseType
    ): BarPathPoint? {
        val loadFraction = if (exerciseType == ExerciseType.LOADED_JUMP) {
            CenterOfMassCalculator.loadFraction(
                _uiState.value.weight.value,
                calibrationData?.anthropometricData?.userWeight
            )
        } else 0f
        val (nx, ny) = normalizedXY(poseResult, trackingPoint(exerciseType), loadFraction) ?: return null

        val ppm = calibrationData?.pixelsPerMeter ?: 1f
        val imageWidth = poseResult.imageWidth.toFloat()
        val imageHeight = poseResult.imageHeight.toFloat()

        return BarPathPoint(
            normalizedX = nx,
            normalizedY = ny,
            realWorldXCm = (nx * imageWidth / ppm) * 100f,
            realWorldYCm = (ny * imageHeight / ppm) * 100f,
            velocity = velocityData?.instantaneous ?: MetersPerSecond(0f),
            timestamp = System.currentTimeMillis()
        )
    }

    /**
     * Clears the current error state.
     */
    fun clearError() {
        _uiState.update { it.copy(error = null) }
    }

    /**
     * Start a tracked set. Dispatches to the real-time or post-exercise pipeline
     * based on the configured [AnalysisMode].
     */
    fun startRecording() {
        if (_uiState.value.countdownSecondsLeft != null) {
            cancelCountdown()
            return
        }
        if (countdownSeconds > 0 && canCountDown()) {
            startCountdown(countdownSeconds)
            return
        }
        startNow()
    }

    private fun canCountDown(): Boolean = with(_uiState.value) {
        poseDetectionAvailable && !isVideoRecording && !isRecording
    }

    /** Ends a running get-ready countdown without starting anything. */
    fun cancelCountdown() {
        countdownJob?.cancel()
        countdownJob = null
        if (_uiState.value.countdownSecondsLeft != null) {
            _uiState.update { it.copy(countdownSecondsLeft = null) }
        }
    }

    /**
     * Volume-down on the workout screen: Start when idle, cancel during the countdown, Stop
     * while recording. False (the key keeps its volume job) when the setting is off or the
     * screen is not at a point where Start or Stop is offered.
     */
    fun onVolumeKey(): Boolean {
        val current = _uiState.value
        return when {
            !volumeKeyEnabled -> false
            current.countdownSecondsLeft != null -> { cancelCountdown(); true }
            current.isRecording || current.isVideoRecording -> { stopRecording(); true }
            current.isManualEntryMode || current.isSummaryOpen -> false
            else -> { startRecording(); true }
        }
    }

    private fun startCountdown(seconds: Int) {
        countdownJob = viewModelScope.launch {
            for (left in seconds downTo 1) {
                _uiState.update { it.copy(countdownSecondsLeft = left) }
                feedbackEmitter.playCountdownBeep()
                delay(COUNTDOWN_TICK_MS)
            }
            countdownJob = null
            val current = _uiState.value
            _uiState.update { it.copy(countdownSecondsLeft = null) }
            // The athlete may have changed the screen under the number: start only if Start
            // would still be offered.
            if (current.canStartSet) startNow()
        }
    }

    private fun startNow() {
        if (!_uiState.value.poseDetectionAvailable) {
            logger.w(TAG, "startRecording ignored: pose detection unavailable")
            _uiState.update {
                it.copy(error = UiError.Message(context.getString(R.string.pose_detection_unavailable)))
            }
            return
        }
        when (_uiState.value.analysisMode) {
            AnalysisMode.POST_EXERCISE -> startPostExerciseRecording()
            AnalysisMode.REAL_TIME -> {
                // The next set ends the rest: no timer over a set in progress.
                skipRest()
                startRealTimeRecording()
            }
        }
    }

    /**
     * Begin recording video for post-exercise analysis. The camera was already
     * bound in RECORDING mode by the screen, so we just start the [Recording].
     */
    private fun startPostExerciseRecording() {
        setGeneration++
        val capture = postExerciseRecorder.acquire()
        if (capture != null) {
            beginPostExerciseRecording(capture)
            return
        }

        // A navigation/timing race occasionally leaves the shared camera bound in
        // analysis-only mode (no VideoCapture). Rather than failing outright,
        // self-heal by rebinding into recording mode and retrying once ready.
        logger.w(TAG, "No VideoCapture bound; attempting camera rebind for recording")
        val rebindInitiated = cameraManager.ensureRecordingBinding(
            videoRecordingManager = videoRecordingManager,
            withRepCounter = repCounterEnabled
        )
        if (!rebindInitiated) {
            logger.e(TAG, "No VideoCapture bound and rebind could not be attempted")
            _uiState.update {
                it.copy(analysisError = "Camera not ready for recording. Try again.")
            }
            return
        }

        viewModelScope.launch {
            val healed = awaitVideoCapture(REBIND_TIMEOUT_MS)
            if (healed != null) {
                logger.i(TAG, "Camera rebind succeeded; starting recording")
                beginPostExerciseRecording(healed)
            } else {
                logger.e(TAG, "Camera rebind timed out; still no VideoCapture")
                _uiState.update {
                    it.copy(analysisError = "Camera not ready for recording. Try again.")
                }
            }
        }
    }

    /**
     * Poll for a bound video capture for up to [timeoutMs], since rebinding the
     * camera into recording mode is asynchronous (CameraX provider future).
     */
    private suspend fun awaitVideoCapture(timeoutMs: Long): PostExerciseRecorder.Capture? {
        val deadline = System.currentTimeMillis() + timeoutMs
        while (System.currentTimeMillis() < deadline) {
            postExerciseRecorder.acquire()?.let { return it }
            delay(REBIND_POLL_MS)
        }
        return postExerciseRecorder.acquire()
    }

    /** Start the actual recording once a video capture is confirmed bound. */
    private fun beginPostExerciseRecording(capture: PostExerciseRecorder.Capture) {
        if (completedSets.isEmpty() && workoutStartTime == 0L) {
            workoutStartTime = System.currentTimeMillis()
        }

        logger.i(TAG, "START VIDEO RECORDING - Exercise: ${_uiState.value.selectedExercise}")
        exerciseState = ExercisePhaseState.initial()
        previousRepCount = 0
        previousPhase = MovementPhase.IDLE
        autoStopFiredForCurrentSet = false
        // Forget the last set's locked position scale and velocity history. Only when the
        // counter runs: the calculators are shared with the background analysis.
        if (repCounterEnabled) processFrameUseCase.startSet()

        val generation = setGeneration
        val started = capture.start(
            exerciseType = _uiState.value.selectedExercise
        ) { event ->
            // A recording that dies on its own (storage full, camera taken)
            // never gets a Stop; without this the set looks like it is still
            // being recorded and every queued analysis stays paused.
            val failure = event.ownFailure(generation)
            if (failure != null) {
                if (_uiState.value.analysisMode == AnalysisMode.POST_EXERCISE) {
                    // The partial file may still be usable; stopPostExerciseRecording
                    // is idempotent against a user stop racing this callback.
                    stopPostExerciseRecording(interrupted = true)
                } else {
                    onRecordingFailed(failure.error)
                }
            }
        }
        if (!started) {
            logger.e(TAG, "VideoRecordingManager refused to start recording")
            _uiState.update {
                it.copy(analysisError = "Recording failed — nothing to analyze.")
            }
            return
        }

        // The next set ends the rest: no timer over a set in progress.
        skipRest()

        // When the lite rep counter is enabled, isRecording drives the live
        // counter via processFrame; otherwise the frame pipeline stays idle so
        // the GPU is dedicated to video capture.
        _uiState.update {
            it.copy(
                isVideoRecording = true,
                isRecording = repCounterEnabled,
                repCount = RepCount(0),
                error = null,
                analysisError = null,
                lastSetSummary = null,
                isSetSummaryVisible = false,
                currentRepScore = null
            )
        }
        startRecordingTimer()
    }

    /** Only this recording's own failure counts: a late one from an abandoned recording must not stop the next. */
    private fun VideoRecordEvent.ownFailure(generation: Int): VideoRecordEvent.Finalize? =
        (this as? VideoRecordEvent.Finalize)?.takeIf {
            it.hasError() && generation == setGeneration && _uiState.value.isVideoRecording
        }

    private fun onRecordingFailed(error: Int) {
        logger.e(TAG, "Recording failed on its own (error=$error)")
        setGeneration++
        stopRecordingTimer()
        _currentBarPathPoints.value = emptyList()
        videoRecordingManager.abandonRecording()
        _uiState.update {
            it.copy(
                isVideoRecording = false,
                isRecording = false,
                analysisError = "Recording failed — nothing to analyze."
            )
        }
    }

    private fun startRealTimeRecording() {
        setGeneration++
        // Initialize workout start time on first set
        if (completedSets.isEmpty()) {
            workoutStartTime = System.currentTimeMillis()
        }

        logger.i(TAG, "START RECORDING - Exercise: ${_uiState.value.selectedExercise}, Weight: ${_uiState.value.weight.value}kg")
        noPoseFrameCount = 0
        lastNoPoseLogTime.set(0L)
        previousRepCount = 0
        exerciseState = ExercisePhaseState.initial()  // Reset to fresh state
        processFrameUseCase.startSet()

        // Reset rep quality scoring accumulators
        currentRepBarPathPoints.clear()
        jumpPath = JumpPathWindow()
        currentJumpExcursion = null
        _currentBarPathPoints.value = emptyList()
        currentRepFormIssues.clear()
        currentRepPoses.clear()
        currentRepDepthValidation = null
        currentRepEccentricStartTime = 0L
        currentRepBottomTime = 0L
        setRepScores.clear()
        setRepVelocities.clear()
        setJumpHeights.clear()
        setApexHeights.clear()
        setPeakPowers.clear()
        setCatchTypes.clear()
        setJumpQualities.clear()
        setMechanics.clear()
        setContactTimesMs.clear()
        setReactiveStrengthIndices.clear()
        previousConcentricDurations.clear()
        setBarPaths.clear()
        setReps.clear()
        previousPhase = MovementPhase.IDLE
        autoStopFiredForCurrentSet = false

        // Initialize tempo tracking if enabled
        val prescription = _uiState.value.tempoPrescription
        if (tempoModeEnabled) {
            tempoState = TempoTracker.reset(prescription)
            lastTempoCountdownSecond = -1
        } else {
            tempoState = null
        }

        _uiState.update {
            it.copy(
                isRecording = true,
                repCount = RepCount(0),
                lastJumpHeight = null,
                error = null,
                vbtZone = null,
                velocityLossState = VelocityLossTracker.reset(velocityLossThreshold),
                velocityLossAlertDismissed = false,
                currentRepScore = null,
                lastSetSummary = null,
                tempoState = tempoState,
                tempoCue = null
            )
        }
        logger.d(TAG, "Recording state updated, exercise state reset, VBT loss tracker reset")
    }

    private fun emitFeedbackEvents(
        result: FrameProcessingResult.Success,
        repJustCounted: Boolean,
        newRepCount: Int,
        countOnly: Boolean
    ) {
        // Count-only: the rep count is the one thing spoken, and it never ends the set.
        if (countOnly) {
            if (repJustCounted) feedbackEmitter.emit(FeedbackEvent.RepCounted(newRepCount))
            return
        }

        // Rep counted
        if (repJustCounted) {
            val jump = result.phaseResult?.jump
            feedbackEmitter.emit(
                if (jump != null) FeedbackEvent.JumpMeasured((jump.height.value * 100).roundToInt())
                else FeedbackEvent.RepCounted(newRepCount)
            )

            // Depth-not-reached cue (only real-time form cue that survived the
            // per-frame strip — it's robust and critical to rep validity).
            val depth = currentRepDepthValidation
            if (depth != null && !depth.isValid) {
                feedbackEmitter.emit(FeedbackEvent.DepthInsufficient)
            }

            // Check if target reps reached → emit SetComplete and, if enabled,
            // auto-stop the set exactly once.
            val targetReps = _uiState.value.targetReps.value
            if (targetReps > 0 && newRepCount >= targetReps) {
                feedbackEmitter.emit(FeedbackEvent.SetComplete)
                if (autoStopOnTargetReps && !autoStopFiredForCurrentSet) {
                    autoStopFiredForCurrentSet = true
                    logger.i(TAG, "Auto-stop: target reps ($targetReps) reached, ending set")
                    stopRecording()
                }
            }
        }

        // Velocity loss alert
        val lossState = _uiState.value.velocityLossState
        if (repJustCounted && lossState.shouldStop) {
            feedbackEmitter.emit(FeedbackEvent.VelocityLossAlert(lossState.currentLossPercent))
        }

        // Per-frame form warnings/critical alerts were removed from the hot
        // path: they're prone to false positives (noisy angle thresholds) and
        // now come from the deferred analysis summary shown during rest.
    }

    /**
     * Emits audio/haptic feedback for tempo cues. Debounces countdown to once per second.
     */
    private fun emitTempoCueFeedback(cue: TempoCue, state: TempoState, now: Long) {
        when (cue) {
            is TempoCue.Countdown -> {
                val secondsLeft = cue.remainingSeconds.toInt()
                if (secondsLeft != lastTempoCountdownSecond && secondsLeft > 0) {
                    lastTempoCountdownSecond = secondsLeft
                    if (cue.phase == MovementPhase.BOTTOM || cue.phase == MovementPhase.TOP) {
                        feedbackEmitter.emit(FeedbackEvent.TempoHold(secondsLeft))
                    } else {
                        feedbackEmitter.emit(FeedbackEvent.TempoCountdown(secondsLeft, cue.phase))
                    }
                }
            }
            is TempoCue.TooFast -> {
                feedbackEmitter.emit(FeedbackEvent.TempoSpeedCue(isTooFast = true))
            }
            is TempoCue.TooSlow -> {
                feedbackEmitter.emit(FeedbackEvent.TempoSpeedCue(isTooFast = false))
            }
            is TempoCue.OnPace, is TempoCue.Explosive, is TempoCue.None -> {
                // No audio feedback needed
            }
        }
    }

    /**
     * Stop a tracked set. Dispatches based on [AnalysisMode].
     */
    fun stopRecording() {
        when (_uiState.value.analysisMode) {
            AnalysisMode.POST_EXERCISE -> stopPostExerciseRecording()
            AnalysisMode.REAL_TIME -> stopRealTimeRecording()
        }
    }

    /**
     * Stop video recording and hand the file off to [VideoAnalysisService] for
     * heavy-model analysis. The summary arrives later via [observeAnalysisService].
     */
    private fun stopPostExerciseRecording(interrupted: Boolean = false) {
        // Idempotence guard: a second stop (double tap, or a user tap racing
        // auto-stop) would find the recording already handed off, report a
        // spurious "recording failed", and wipe the progress of the analysis
        // the first call just started.
        if (!_uiState.value.isVideoRecording) {
            logger.d(TAG, "stopPostExerciseRecording ignored - not recording")
            return
        }
        setGeneration++
        stopRecordingTimer()
        // Clear any live-counter overlay state.
        _currentBarPathPoints.value = emptyList()

        val calibration = calibrationData
        if (calibration == null) {
            logger.e(TAG, "Cannot analyze: calibration missing")
            viewModelScope.launch {
                videoRecordingManager.stopRecording()
                _uiState.update {
                    it.copy(
                        isVideoRecording = false,
                        isRecording = false,
                        analysisError = "Calibration required before analysis."
                    )
                }
            }
            return
        }

        // Set before the recording flags drop, so paused analyses never see
        // a gap between "recording" and "writing the file".
        recordingFinalizing.value = true
        _uiState.update {
            it.copy(
                isRecording = false,
                isVideoRecording = false,
                // An analysis already running keeps its progress; the service
                // adds this recording to its queue count.
                analysisProgress = it.analysisProgress ?: AnalysisProgress(0, 1, 0f, 0),
                analysisProgressDismissed = false,
                // Counted from the stop on: the file write is not yet a queued analysis.
                analysesInFlight = it.analysesInFlight + 1
            )
        }

        // Rest counts from the press, not from the end of the file write: start it now and
        // take it back in finishStoppedRecording if the recording turns out to be thrown away.
        // A recording that died on its own did not end with a press: no rest.
        val restTimer = if (restTimerEnabled && !interrupted) {
            startRestTimer(getRestDurationForExercise(_uiState.value.selectedExercise))
            restTimerJob
        } else {
            null
        }

        // Read before the suspend: a camera release while the file finalizes clears it.
        val captureFps = cameraManager.recordingFps
        val owner = analysisOwner.value
        // The set is what was selected at the Stop press, whatever is picked while the file is written.
        val request = analysisRequest(calibration)
        viewModelScope.launch { finishStoppedRecording(owner, request, captureFps, interrupted, restTimer) }
    }

    /**
     * Waits for the stopped recording's file and hands it to the analysis service, if still wanted.
     * [restTimer] is the job of the rest timer the Stop press started: it ends with a discarded recording.
     */
    private suspend fun finishStoppedRecording(
        owner: String,
        request: AnalysisRequest,
        captureFps: Int?,
        interrupted: Boolean,
        restTimer: Job?
    ) {
        val videoFile = try {
            videoRecordingManager.stopRecording()
        } finally {
            recordingFinalizing.value = false
        }
        if (owner != analysisOwner.value) {
            // Abandoned while the file was being written: nothing to analyze or report.
            logger.i(TAG, "Recording abandoned before its analysis was handed over")
            videoFile?.let { videoStorageRepository.deleteRecording(it) }
            cancelRestTimerOf(restTimer)
            return
        }
        if (videoFile == null) {
            logger.e(TAG, "Cannot analyze: recording file missing after finalize")
            cancelRestTimerOf(restTimer)
            _uiState.update {
                it.copy(
                    analysisProgress = null,
                    analysisError = "Recording failed — nothing to analyze."
                )
            }
            analysisSettled()
            return
        }

        if (interrupted) {
            _uiState.update {
                it.copy(analysisError = context.getString(R.string.recording_interrupted_analyzing))
            }
        }
        startAnalysis(videoFile, request, captureFps)
    }

    /**
     * What to analyze a video as: the current selection, or the set of [reanalyzing].
     * Read it when the athlete acts, not when the file is ready.
     */
    private fun analysisRequest(
        calibration: CalibrationData,
        plateSeed: Pair<Float, Float>? = null,
        reanalyzing: SetSummary? = null
    ): AnalysisRequest {
        val state = _uiState.value
        return AnalysisRequest(
            exercise = reanalyzing?.exerciseType ?: state.selectedExercise,
            weight = reanalyzing?.weight ?: state.weight,
            targetReps = reanalyzing?.targetReps?.value ?: state.targetReps.value,
            calibration = calibration,
            tempoPrescription = if (state.tempoModeEnabled) state.tempoPrescription else null,
            plateSeed = plateSeed
        )
    }

    private fun startAnalysis(videoFile: File, request: AnalysisRequest, captureFps: Int?) {
        analysisCaptureFps[videoFile.absolutePath] = captureFps
        analysisRequests[videoFile.absolutePath] = request
        dispatchAnalysis(videoFile, request)
        raiseNotificationPromptOnce()
    }

    /** Hands [request] for [videoFile] to the service under the current owner; the caller has counted it in flight. */
    private fun dispatchAnalysis(videoFile: File, request: AnalysisRequest) {
        val intent = VideoAnalysisService.createIntent(
            context = context,
            owner = analysisOwner.value,
            videoFile = videoFile,
            exerciseType = request.exercise,
            weight = request.weight,
            targetReps = request.targetReps,
            calibrationData = request.calibration,
            tempoPrescription = request.tempoPrescription,
            knownCaptureFps = analysisCaptureFps[videoFile.absolutePath],
            plateSeed = request.plateSeed
        )
        try {
            ContextCompat.startForegroundService(context, intent)
        } catch (e: IllegalStateException) {
            analysisNotStarted(videoFile, e)
            return
        } catch (e: SecurityException) {
            analysisNotStarted(videoFile, e)
            return
        }
        logger.i(TAG, "Post-exercise analysis service started for ${videoFile.name} (${videoFile.length()} bytes)")
    }

    /** The service refused to start: nothing will report back for this one, so do not wait for it. */
    private fun analysisNotStarted(videoFile: File, cause: Exception) {
        // The recording stays on disk: it is the athlete's only copy of the set.
        logger.e(TAG, "Could not start the analysis service; recording kept at ${videoFile.absolutePath}", cause)
        analysisSettled()
        val message = context.getString(R.string.analysis_start_failed)
        recordFailure(videoFile.absolutePath, message)
        // Nothing ran, so no Idle follows to drop the placeholder: drop it unless another analysis runs.
        val running = VideoAnalysisService.analysisState.value !is VideoAnalysisService.AnalysisState.Idle
        _uiState.update {
            if (running) {
                it.copy(analysisError = message)
            } else {
                it.copy(analysisError = message, analysisProgress = null, analysisProgressDismissed = false)
            }
        }
    }

    /**
     * The first frame of the recording as the tracker sees it (decoded by the
     * app's own pipeline, upright), for the tap-the-plate dialog; null if it can't be read.
     */
    suspend fun loadPlateFrame(videoPath: String): android.graphics.Bitmap? = withContext(Dispatchers.IO) {
        runCatching {
            VideoFrameExtractor(File(videoPath), logger, analysisCaptureFps[videoPath]).use { extractor ->
                extractor.extractFrames().first().bitmap
            }
        }.onFailure { logger.e(TAG, "Could not read the first frame of $videoPath", it) }.getOrNull()
    }

    /**
     * Analyzes the open summary's recording again with the plate [seed] the lifter tapped
     * (normalized x by width, y by height of the upright frame). The new result replaces
     * the set saved from the first analysis. The summary closes so the usual progress
     * shows; the raw recording stays until the re-analysis ends or its summary is dismissed.
     */
    fun reanalyzeWithPlateTap(seed: Pair<Float, Float>) {
        val current = _uiState.value
        val offer = current.plateReanalysis ?: return
        val summary = current.lastSetSummary ?: return
        val raw = File(offer.videoPath)
        val calibration = calibrationData
        if (!raw.exists()) {
            _uiState.update { it.copy(analysisError = "The recording is no longer available.") }
            return
        }
        if (calibration == null) {
            _uiState.update { it.copy(analysisError = "Calibration required before analysis.") }
            return
        }
        pendingReanalyses[offer.videoPath] = offer
        // The first result's annotated export is superseded; the raw file is the re-analysis input.
        current.annotatedVideo?.path?.takeIf { it != offer.videoPath }?.let { runCatching { File(it).delete() } }
        _uiState.update {
            it.copy(
                lastSetSummary = null,
                isSetSummaryVisible = false,
                annotatedVideo = null,
                playbackIsAnnotated = false,
                plateReanalysis = null,
                analysisProgress = it.analysisProgress ?: AnalysisProgress(0, 1, 0f, 0),
                analysisProgressDismissed = false,
                analysesInFlight = it.analysesInFlight + 1
            )
        }
        startAnalysis(raw, analysisRequest(calibration, seed, summary), analysisCaptureFps[offer.videoPath])
    }

    /** Deletes the kept raw recording of [offer] unless a re-analysis is still reading it. */
    private fun releaseKeptRecording(offer: PlateReanalysis?) {
        if (offer == null || offer.videoPath in pendingReanalyses) return
        runCatching { File(offer.videoPath).delete() }
        analysisCaptureFps.remove(offer.videoPath)
    }

    private var importInProgress = false

    /**
     * Analyze a video picked from the gallery (e.g. a slow-motion clip from the
     * phone's camera app). The capture rate comes from the file's metadata.
     */
    fun importVideo(uri: Uri) {
        val state = _uiState.value
        if (importInProgress) return  // a double tap on the picker result would queue two analyses
        if (state.isRecording || state.isVideoRecording) {
            logger.d(TAG, "importVideo ignored - recording in progress")
            return
        }
        val calibration = calibrationData
        if (calibration == null) {
            _uiState.update { it.copy(analysisError = "Calibration required before analysis.") }
            return
        }
        // The set is what was selected at the pick, whatever is chosen while the file is copied.
        val request = analysisRequest(calibration)
        val owner = analysisOwner.value
        importInProgress = true
        _uiState.update { it.copy(analysesInFlight = it.analysesInFlight + 1) }
        viewModelScope.launch {
            try {
                // The picked file may be removed or unreadable; never leave a partial copy behind.
                val target = videoStorageRepository.getRecordingFile(request.exercise, System.currentTimeMillis())
                val copied = withContext(Dispatchers.IO) {
                    runCatching {
                        val input = context.contentResolver.openInputStream(uri)
                            ?: error("Cannot open $uri")
                        input.use { src -> target.outputStream().use { src.copyTo(it) } }
                        target.length() > 0
                    }.onFailure { logger.e(TAG, "Video import copy failed", it) }
                        .getOrDefault(false)
                        .also { ok -> if (!ok) videoStorageRepository.deleteRecording(target) }
                }
                if (owner != analysisOwner.value) {
                    // Abandoned while copying: nothing to analyze or report.
                    logger.i(TAG, "Import abandoned before its analysis was handed over")
                    if (copied) videoStorageRepository.deleteRecording(target)
                    return@launch
                }
                if (!copied) {
                    _uiState.update { it.copy(analysisError = "Could not import the video.") }
                    analysisSettled()
                    return@launch
                }
                _uiState.update {
                    it.copy(
                        analysisProgress = it.analysisProgress ?: AnalysisProgress(0, 1, 0f, 0),
                        analysisProgressDismissed = false
                    )
                }
                startAnalysis(target, request, captureFps = null)
            } finally {
                importInProgress = false
            }
        }
    }

    private fun stopRealTimeRecording() {
        // Idempotence guard: generateSetSummary() stays non-null until the next
        // set starts, so a second stop would build the same Set again and append
        // a duplicate to completedSets (and re-run the PR check). Reachable by
        // double-tapping Stop, or by a queued user tap arriving just after
        // auto-stop already fired.
        if (!_uiState.value.isRecording) {
            logger.d(TAG, "stopRealTimeRecording ignored - not recording")
            return
        }
        setGeneration++
        logger.i(TAG, "STOP RECORDING - Total reps: ${_uiState.value.repCount}")

        val summary = generateSetSummary()

        // Build Set domain object and accumulate for workout persistence
        if (summary != null) {
            val state = _uiState.value
            val completedSet = Set(
                workoutId = 0, // assigned during persistence
                exerciseType = state.selectedExercise,
                weight = state.weight,
                targetReps = state.targetReps,
                completedReps = RepCount(setRepScores.size),
                avgVelocity = summary.avgVelocity,
                peakVelocity = summary.peakVelocity,
                // Suspect jumps never make a personal record.
                jumpHeight = summary.recordJumpHeight,
                timestamp = System.currentTimeMillis(),
                reps = withCatchTypes(withJumpData(setReps.toList(), summary), summary)
            )
            completedSets.add(completedSet)
            syncDraft()
            logger.i(TAG, "Set accumulated for persistence (${completedSets.size} sets in session)")

            // Check for personal records
            checkForPersonalRecords(completedSet)
        }

        // Clear real-time bar path overlay
        _currentBarPathPoints.value = emptyList()

        _uiState.update {
            it.copy(
                isRecording = false,
                lastSetSummary = summary,
                isSetSummaryVisible = summary != null,
                completedSetCount = completedSets.size,
                velocityLossAlertDismissed = false
            )
        }

        if (summary != null) {
            logger.i(TAG, "Set summary: overall=${summary.overallScore}/100 " +
                "(${summary.overallGrade.label}), reps=${summary.completedReps.value}")
        }

        // Auto-start rest timer after tracked set if enabled
        if (restTimerEnabled && summary != null) {
            startRestTimer()
        }
    }

    /**
     * Dismisses the velocity-loss stop alert for the remainder of the current set.
     * Feedback events (haptic/audio) still fire on threshold breach — this only
     * hides the visual banner so the lifter can complete the set unobstructed.
     */
    fun dismissVelocityLossAlert() {
        _uiState.update { it.copy(velocityLossAlertDismissed = true) }
    }

    /**
     * Saves the current workout session to the database.
     * Creates a Workout from all accumulated sets and persists it.
     */
    fun saveWorkout() {
        if (completedSets.isEmpty()) {
            logger.w(TAG, "No sets to save")
            return
        }
        // Re-entrancy guard: without it, two taps before the first write
        // finishes both pass the isEmpty() check and persist the workout twice.
        // A set still being analyzed would be lost with the screen: the caller
        // asks the athlete first (analysesInFlight says why nothing was written).
        if (isSaving || _uiState.value.analysesInFlight > 0) {
            logger.w(TAG, "Save skipped: in progress=$isSaving, analyses in flight=${_uiState.value.analysesInFlight}")
            return
        }
        isSaving = true

        // Take the sets out of the accumulator up front. Clearing after the
        // suspended write instead would discard anything appended in the
        // meantime — a background analysis finishing mid-save, or a manual set —
        // without ever having persisted it.
        val setsToSave = completedSets.toList()
        val startedAt = workoutStartTime
        completedSets.clear()
        setsBeingSaved = setsToSave
        _uiState.update { it.copy(completedSetCount = 0) }

        // The screen closes right after the tap. The write and the draft that goes with it
        // must both finish, or the saved workout would come back as an interrupted one.
        viewModelScope.launch {
            withContext(NonCancellable) { persistSession(setsToSave, startedAt) }
        }
    }

    private suspend fun persistSession(setsToSave: List<Set>, startedAt: Long) {
        val workout = Workout(
            date = Date(startedAt),
            duration = System.currentTimeMillis() - startedAt,
            sets = setsToSave
        )

        val result = saveWorkoutUseCase(SaveWorkoutUseCase.Params(workout))
        result.onSuccess { id ->
            logger.i(TAG, "Workout saved: id=$id, sets=${setsToSave.size}")
            workoutStartTime = 0L
            _uiState.update { it.copy(workoutSaved = true) }
        }.onFailure { error ->
            logger.e(TAG, "Failed to save workout: ${error.message}", error)
            // Put the sets back so the session isn't lost, keeping any that
            // arrived while the write was in flight.
            completedSets.addAll(0, setsToSave)
            _uiState.update {
                it.copy(
                    completedSetCount = completedSets.size,
                    analysisError = "Could not save workout. Your sets are still here."
                )
            }
        }
        setsBeingSaved = emptyList()
        writeDraft()
        isSaving = false
    }

    /** The athlete chose to leave without saving: the finished sets go, on disk too. */
    fun discardSession() {
        completedSets.clear()
        _uiState.update { it.copy(completedSetCount = 0) }
        syncDraft()
    }

    fun dismissRecoveredSession() {
        _uiState.update { it.copy(recoveredSession = null) }
    }

    /**
     * Brings back the sets of a workout the app was closed in the middle of. They rejoin this
     * session if it can still be the same workout; an older one is saved as it was.
     */
    private suspend fun restoreDraft() {
        val draft = workoutDraftRepository.load() ?: return
        val saved = !draft.canResumeAt(System.currentTimeMillis()) && saveInterrupted(draft)
        if (!saved) {
            completedSets.addAll(0, draft.sets)
            workoutStartTime = draft.startedAtMs
        }
        logger.i(TAG, "Interrupted workout: ${draft.sets.size} sets ${if (saved) "saved to history" else "restored"}")
        _uiState.update {
            it.copy(
                completedSetCount = completedSets.size,
                recoveredSession = RecoveredSession(draft.sets.size, savedToHistory = saved)
            )
        }
    }

    /** Saves an old [draft] as its own workout, ending with its last set; false if the write failed. */
    private suspend fun saveInterrupted(draft: WorkoutDraft): Boolean = withContext(NonCancellable) {
        val workout = Workout(
            date = Date(draft.startedAtMs),
            duration = (draft.lastSetAtMs - draft.startedAtMs).coerceAtLeast(0L),
            sets = draft.sets
        )
        saveWorkoutUseCase(SaveWorkoutUseCase.Params(workout)).isSuccess.also { if (it) workoutDraftRepository.clear() }
    }

    /** Brings the draft on disk up to date with the session. */
    private fun syncDraft() {
        viewModelScope.launch {
            withContext(NonCancellable) {
                draftRestored.join()
                writeDraft()
            }
        }
    }

    /** Reads the session when it runs, so the last of several queued writes always holds all of it. */
    private suspend fun writeDraft() {
        val sets = setsBeingSaved + completedSets
        if (sets.isEmpty()) {
            workoutDraftRepository.clear()
        } else {
            val startedAt = workoutStartTime.takeIf { it > 0L } ?: sets.first().timestamp
            workoutDraftRepository.save(WorkoutDraft(startedAt, sets))
        }
    }

    /**
     * Checks if the just-completed set breaks any personal records.
     */
    private fun checkForPersonalRecords(set: Set) {
        viewModelScope.launch {
            try {
                // Calculate session tonnage so far
                val sessionTonnage = completedSets.sumOf {
                    (it.weight.value * it.completedReps.value).toDouble()
                }.toFloat()

                val newPRs = checkPersonalRecordsUseCase(
                    CheckPersonalRecordsUseCase.Params(
                        exerciseType = set.exerciseType,
                        set = set,
                        sessionTonnage = sessionTonnage
                    )
                )

                if (newPRs.isNotEmpty()) {
                    logger.i(TAG, "New PRs detected: ${newPRs.map { it.type.displayName }}")
                    _uiState.update { it.copy(newPersonalRecords = newPRs) }
                    feedbackEmitter.emit(FeedbackEvent.PersonalRecord)
                }
            } catch (e: Exception) {
                logger.e(TAG, "Error checking personal records: ${e.message}", e)
            }
        }
    }

    /** True while sets are saved in the session or still being recorded-out or analyzed. */
    fun hasUnsavedSets(): Boolean = completedSets.isNotEmpty() || _uiState.value.analysesInFlight > 0

    /**
     * The athlete chose to discard what is still in flight, never the finished sets.
     * What the leave dialog was asking about goes: a running recording, else the sets
     * still being analyzed. [completedSets] stays as it is and can be saved.
     *
     * Whatever an abandoned analysis produces later is dropped: the athlete discarded
     * that set, and applying it after they have since chosen to save or leave would put
     * a set in the session they never saw. Each stage that was still running here (a file
     * being written out, an import being copied) notices the owner changed and hands
     * nothing over.
     */
    fun abandonInFlightWork() {
        val state = _uiState.value
        if (state.isRecording || state.isVideoRecording) {
            logger.i(TAG, "Recording abandoned by the athlete")
            setGeneration++
            stopRecordingTimer()
            _currentBarPathPoints.value = emptyList()
            videoRecordingManager.abandonRecording()
            _uiState.update { it.copy(isRecording = false, isVideoRecording = false) }
        } else if (state.analysesInFlight > 0) {
            logger.i(TAG, "Abandoning ${state.analysesInFlight} analysis(es) in flight")
            // A new owner for whatever comes next; the bus drops everything the old one
            // still delivers (and deletes its videos), including start-time errors.
            VideoAnalysisService.release(analysisOwner.value)
            analysisOwner.value = java.util.UUID.randomUUID().toString()
            // Their plate re-analyses are over with them; the bus deletes those recordings.
            pendingReanalyses.keys.retainAll(_uiState.value.failedAnalyses.map { it.recordingPath }.toSet())
            // The requests of the analyses in flight go with them. Failed entries stay: the athlete
            // did not discard those, and a retry dispatches under the new owner.
            val failedPaths = _uiState.value.failedAnalyses.map { it.recordingPath }.toSet()
            analysisRequests.keys.retainAll(failedPaths)
            // An idle service will never emit again to drop the placeholder a stop shows while
            // its file is written. A busy one keeps driving the banner with its own state: that
            // is the global queue (the athlete's other analyses too), so it is left alone.
            val serviceIdle = VideoAnalysisService.analysisState.value is VideoAnalysisService.AnalysisState.Idle
            _uiState.update {
                if (serviceIdle) {
                    it.copy(
                        analysesInFlight = 0,
                        analysisProgress = null,
                        analysisProgressDismissed = false,
                        failedAnalyses = it.failedAnalyses.map { f -> f.copy(retrying = false) }
                    )
                } else {
                    it.copy(
                        analysesInFlight = 0,
                        failedAnalyses = it.failedAnalyses.map { f -> f.copy(retrying = false) }
                    )
                }
            }
        }
    }

    /**
     * Runs a failed analysis again with the lift, load, calibration and tempo it had, whatever
     * is selected now. It goes through the normal hand-over: counted in flight, under the
     * current owner. The entry stays in place marked retrying, so a second call does nothing;
     * success removes it ([forgetRequest]) and a failure, also a refused start, updates it in
     * place ([recordFailure]).
     */
    fun retryFailedAnalysis(recordingPath: String) {
        val request = analysisRequests[recordingPath]
        val entry = _uiState.value.failedAnalyses.firstOrNull { it.recordingPath == recordingPath }
        if (request == null || entry == null || entry.retrying) return
        val videoFile = File(recordingPath)
        if (videoFile.exists()) {
            _uiState.update {
                it.copy(
                    failedAnalyses = it.failedAnalyses.map { f ->
                        if (f.recordingPath == recordingPath) f.copy(retrying = true) else f
                    },
                    analysisProgress = it.analysisProgress ?: AnalysisProgress(0, 1, 0f, 0),
                    analysisProgressDismissed = false,
                    analysesInFlight = it.analysesInFlight + 1
                )
            }
            dispatchAnalysis(videoFile, request)
        } else {
            dropFailedAnalysis(recordingPath)
            logger.w(TAG, "Retry skipped, recording gone: $recordingPath")
            analysisRequests.remove(recordingPath)
            pendingReanalyses.remove(recordingPath)
            _uiState.update { it.copy(analysisError = context.getString(R.string.analysis_retry_recording_gone)) }
        }
    }

    /**
     * Discards a failed analysis and its kept recording. The entry is claimed first (a second
     * call finds nothing), then the file goes through [VideoStorageRepository.deleteRecording].
     * An entry that is retrying belongs to the service now and is left alone.
     */
    fun dismissFailedAnalysis(recordingPath: String) {
        val entry = _uiState.value.failedAnalyses.firstOrNull { it.recordingPath == recordingPath } ?: return
        if (entry.retrying) return
        dropFailedAnalysis(recordingPath)
        analysisRequests.remove(recordingPath)
        pendingReanalyses.remove(recordingPath)
        viewModelScope.launch(Dispatchers.IO) { videoStorageRepository.deleteRecording(File(recordingPath)) }
    }

    private fun dropFailedAnalysis(recordingPath: String) {
        _uiState.update {
            it.copy(failedAnalyses = it.failedAnalyses.filterNot { f -> f.recordingPath == recordingPath })
        }
    }

    /** One analysis handed over by this screen has ended, with a result or a failure. */
    private fun analysisSettled() {
        _uiState.update { it.copy(analysesInFlight = (it.analysesInFlight - 1).coerceAtLeast(0)) }
    }

    /**
     * Generates a SetSummary from accumulated per-rep data.
     * Returns null if no reps were completed.
     */
    private fun generateSetSummary(): SetSummary? {
        if (setRepScores.isEmpty()) return null

        val state = _uiState.value
        val velocities = setRepVelocities.toList()
        val scores = setRepScores.toList()

        val avgVelocity = if (velocities.isNotEmpty()) {
            MetersPerSecond(velocities.map { it.value }.average().toFloat())
        } else MetersPerSecond(0f)

        val peakVelocity = if (velocities.isNotEmpty()) {
            velocities.maxBy { it.value }
        } else MetersPerSecond(0f)

        return SetSummary(
            exerciseType = state.selectedExercise,
            weight = state.weight,
            targetReps = state.targetReps,
            completedReps = RepCount(scores.size),
            repScores = scores,
            repVelocities = velocities,
            avgVelocity = avgVelocity,
            peakVelocity = peakVelocity,
            velocityLossPercent = state.velocityLossState.currentLossPercent,
            overallScore = scores.map { it.totalScore }.average().toInt(),
            bestRepIndex = scores.indices.maxByOrNull { scores[it].totalScore } ?: 0,
            worstRepIndex = scores.indices.minByOrNull { scores[it].totalScore } ?: 0,
            aggregateFormIssues = aggregateFormIssues(scores),
            repBarPaths = setBarPaths.toList(),
            repJumpHeights = setJumpHeights.toList(),
            repApexHeights = setApexHeights.toList(),
            repPeakPowers = setPeakPowers.toList(),
            repCatchTypes = setCatchTypes.toList(),
            repJumpQualities = setJumpQualities.toList(),
            repMechanics = setMechanics.toList(),
            repContactTimesMs = setContactTimesMs.toList(),
            repReactiveStrengthIndices = setReactiveStrengthIndices.toList()
        )
    }

    /**
     * Dismisses the post-set summary sheet. Any annotated video that was neither
     * shared nor saved is a transient app-private file; sharing/saving copies it
     * out, so we delete the original on dismiss to avoid orphan accumulation.
     */
    fun dismissSummary() {
        _uiState.value.annotatedVideo?.let { info ->
            runCatching { java.io.File(info.path).delete() }
        }
        releaseKeptRecording(_uiState.value.plateReanalysis)
        _uiState.update {
            it.copy(
                lastSetSummary = null,
                isSetSummaryVisible = false,
                annotatedVideo = null,
                playbackIsAnnotated = false,
                plateReanalysis = null
            )
        }
    }

    // ── Annotated video (Feature 09) ─────────────────────────────────

    /** Open the system share sheet for the annotated workout video. */
    fun shareAnnotatedVideo() {
        val info = _uiState.value.annotatedVideo ?: return
        val file = java.io.File(info.path)
        if (!file.exists()) {
            logger.w(TAG, "shareAnnotatedVideo: file missing ${info.path}")
            return
        }
        videoShareManager.share(
            file = file,
            chooserTitle = context.getString(R.string.video_share_chooser_title)
        )
    }

    private var gallerySaveInProgress = false

    /** Copy the annotated workout video into the device gallery. */
    fun saveAnnotatedVideoToGallery() {
        val info = _uiState.value.annotatedVideo ?: return
        if (gallerySaveInProgress) return  // a second tap would copy the video again
        gallerySaveInProgress = true
        viewModelScope.launch {
            try {
                // A large video copy: off the main thread. The message is set back on main below.
                val saved = withContext(Dispatchers.IO) {
                    runCatching { videoShareManager.saveToGallery(java.io.File(info.path)) }.getOrDefault(false)
                }
                val message = if (saved) {
                    context.getString(R.string.video_saved_to_gallery)
                } else {
                    context.getString(R.string.video_save_failed)
                }
                _uiState.update { it.copy(videoMessage = message) }
            } finally {
                gallerySaveInProgress = false
            }
        }
    }

    /** Delete the annotated workout video and dismiss its preview. */
    fun deleteAnnotatedVideo() {
        _uiState.value.annotatedVideo?.let { info ->
            runCatching { java.io.File(info.path).delete() }
        }
        _uiState.update { it.copy(annotatedVideo = null) }
    }

    /** Clears the transient video snackbar message. */
    fun clearVideoMessage() {
        _uiState.update { it.copy(videoMessage = null) }
    }

    fun dismissPRCelebration() {
        _uiState.update { it.copy(newPersonalRecords = emptyList()) }
    }

    fun setWeight(weight: Float) {
        savedStateHandle[KEY_WEIGHT] = weight
        _uiState.update { it.copy(weight = Kilograms(weight)) }
    }

    /** Sets the rep target; anything below 1 is no target and keeps the current one. */
    fun setTargetReps(reps: Int) {
        if (reps < 1) return
        savedStateHandle[KEY_TARGET_REPS] = reps
        _uiState.update { it.copy(targetReps = RepCount(reps)) }
    }

    fun setExercise(exercise: ExerciseType) {
        logger.i(TAG, "Exercise changed to: $exercise")
        savedStateHandle[KEY_EXERCISE] = exercise.name
        // Clear rest timer when exercise changes
        skipRest()
        viewSamples.clear()
        _uiState.update {
            it.copy(selectedExercise = exercise, weight = weightFor(exercise), cameraViewWarning = false)
        }
        refreshRepCounter()
    }

    /**
     * Checks, before a set, that the camera sees the athlete side-on: fed by
     * the live pose stream or by preview snapshots when there is none.
     */
    fun onViewSample(pose: PoseResult) {
        val state = _uiState.value
        if (!state.selectedExercise.canJudgeCameraView() || state.isRecording || state.isVideoRecording) {
            viewSamples.clear()
            return
        }
        val now = System.currentTimeMillis()
        CameraViewClassifier.shoulderWidthRatio(pose)?.let { viewSamples.addLast(now to it) }
        while (viewSamples.isNotEmpty() && now - viewSamples.first().first > VIEW_WINDOW_MS) {
            viewSamples.removeFirst()
        }
        val frontView = CameraViewClassifier.classify(viewSamples.map { it.second }) == CameraView.FRONT
        if (frontView != state.cameraViewWarning) {
            logger.i(TAG, if (frontView) "Camera view: front" else "Camera view: no longer front")
            _uiState.update { it.copy(cameraViewWarning = frontView) }
        }
    }

    /**
     * The entered weight, or none for a bodyweight exercise. The entered value
     * is kept, so it comes back when switching to a loaded exercise.
     */
    private fun weightFor(exercise: ExerciseType): Kilograms =
        Kilograms(if (exercise.hasExternalLoad()) savedStateHandle.get<Float>(KEY_WEIGHT) ?: 0f else 0f)

    // ── Manual Entry ─────────────────────────────────────────────────

    fun toggleManualEntryMode() {
        cancelCountdown()
        _uiState.update { it.copy(isManualEntryMode = !it.isManualEntryMode) }
    }

    fun logManualSet(exerciseName: String, weight: Float, reps: Int, notes: String = "") {
        if (exerciseName.isBlank() || weight < 0f || reps <= 0) return

        // Initialize workout start time on first set
        if (completedSets.isEmpty()) {
            workoutStartTime = System.currentTimeMillis()
        }

        viewModelScope.launch {
            val set = logManualSetUseCase(
                exerciseName = exerciseName,
                weight = weight,
                reps = reps,
                notes = notes
            )
            completedSets.add(set)
            syncDraft()
            logger.i(TAG, "Manual set logged: $exerciseName ${weight}kg x $reps (${completedSets.size} sets in session)")
            _uiState.update { it.copy(completedSetCount = completedSets.size) }

            // Start rest timer after manual set if enabled. The exercise was typed, not
            // selected, so no exercise-specific duration applies.
            if (restTimerEnabled) {
                startRestTimer(restDurationDefault)
            }
        }
    }

    private fun loadCustomExerciseNames() {
        viewModelScope.launch {
            customExerciseRepository.getExerciseNames().collect { names ->
                _uiState.update { it.copy(customExerciseNames = names) }
            }
        }
    }

    // ── Tempo Training ───────────────────────────────────────────────

    private fun loadTempoSettings() {
        viewModelScope.launch {
            settingsRepository.getBooleanSetting(
                SettingsKeys.TEMPO_MODE_ENABLED,
                false
            ).collect { enabled ->
                tempoModeEnabled = enabled
                _uiState.update { it.copy(tempoModeEnabled = enabled) }
            }
        }
        viewModelScope.launch {
            settingsRepository.getStringSetting(
                SettingsKeys.LAST_TEMPO_PRESCRIPTION,
                ""
            ).collect { notation ->
                if (notation.isNotEmpty()) {
                    TempoPrescription.fromString(notation)?.let { prescription ->
                        _uiState.update { it.copy(tempoPrescription = prescription) }
                    }
                }
            }
        }
    }

    fun toggleTempoMode(enabled: Boolean) {
        tempoModeEnabled = enabled
        _uiState.update { it.copy(tempoModeEnabled = enabled) }
        viewModelScope.launch {
            settingsRepository.saveBooleanSetting(SettingsKeys.TEMPO_MODE_ENABLED, enabled)
        }
    }

    fun setTempoPrescription(prescription: TempoPrescription) {
        _uiState.update { it.copy(tempoPrescription = prescription) }
        viewModelScope.launch {
            settingsRepository.saveStringSetting(
                SettingsKeys.LAST_TEMPO_PRESCRIPTION,
                "${prescription.eccentricSeconds.toInt()}-${prescription.pauseBottomSeconds.toInt()}-" +
                    "${if (prescription.isExplosiveConcentric) "X" else prescription.concentricSeconds.toInt().toString()}-" +
                    "${prescription.pauseTopSeconds.toInt()}"
            )
        }
    }

    // ── Rest Timer ──────────────────────────────────────────────────

    private fun loadRestTimerSettings() {
        viewModelScope.launch {
            settingsRepository.getBooleanSetting(
                SettingsKeys.REST_TIMER_ENABLED,
                true
            ).collect { enabled ->
                restTimerEnabled = enabled
                _uiState.update { it.copy(restTimerEnabled = enabled) }
            }
        }
        viewModelScope.launch {
            settingsRepository.getFloatSetting(
                SettingsKeys.REST_DURATION_DEFAULT,
                SettingsKeys.DEFAULT_REST_DURATION_SECONDS.toFloat()
            ).collect { seconds -> restDurationDefault = seconds.toInt() }
        }
    }

    fun getRestDurationForExercise(exerciseType: ExerciseType): Int {
        // Exercise-specific durations in seconds; the others take the one set in Settings
        return when (exerciseType) {
            ExerciseType.BACK_SQUAT, ExerciseType.FRONT_SQUAT, ExerciseType.AIR_SQUAT -> 180
            ExerciseType.BENCH_PRESS -> 120
            ExerciseType.DEADLIFT -> 180
            ExerciseType.VERTICAL_JUMP, ExerciseType.LOADED_JUMP, ExerciseType.APPROACH_JUMP -> 60
            else -> restDurationDefault
        }
    }

    fun startRestTimer(durationOverride: Int? = null) {
        restTimerJob?.cancel()

        val exercise = _uiState.value.selectedExercise
        val duration = durationOverride ?: getRestDurationForExercise(exercise)

        _uiState.update {
            it.copy(
                restTimerState = com.liftr.domain.model.RestTimerState(
                    totalSeconds = duration,
                    remainingSeconds = duration,
                    exerciseType = exercise
                )
            )
        }

        restTimerJob = viewModelScope.launch {
            while (_uiState.value.restTimerState?.isComplete == false) {
                delay(1000)
                _uiState.update { state ->
                    val timer = state.restTimerState ?: return@update state
                    if (timer.isRunning) {
                        val newRemaining = (timer.remainingSeconds - 1).coerceAtLeast(0)
                        if (newRemaining == 0) {
                            feedbackEmitter.emit(FeedbackEvent.RestComplete)
                        }
                        state.copy(restTimerState = timer.copy(remainingSeconds = newRemaining))
                    } else state
                }
            }
        }
    }

    fun skipRest() {
        restTimerJob?.cancel()
        _uiState.update { it.copy(restTimerState = null) }
    }

    /** Ends the rest only if [job] is still the timer on screen: a newer one is not its to cancel. */
    private fun cancelRestTimerOf(job: Job?) {
        if (job != null && job === restTimerJob) skipRest()
    }

    fun extendRest(seconds: Int = 30) {
        _uiState.update { state ->
            val timer = state.restTimerState ?: return@update state
            state.copy(
                restTimerState = timer.copy(
                    totalSeconds = timer.totalSeconds + seconds,
                    remainingSeconds = timer.remainingSeconds + seconds
                )
            )
        }
    }

    override fun onCleared() {
        super.onCleared()
        restTimerJob?.cancel()
        recordingTimerJob?.cancel()
        countdownJob?.cancel()
        // Must not block here: CameraX delivers Finalize on the main executor,
        // which is the thread onCleared runs on — awaiting it would deadlock
        // until the finalize timeout expires.
        videoRecordingManager.abandonRecording()
        // Release the camera buffer that was latched for processing but never
        // consumed, otherwise the frame leaks when the screen goes away.
        latestFrame.getAndSet(null)?.close()
        // Drop any annotated video that was never shared or saved.
        _uiState.value.annotatedVideo?.let { info ->
            runCatching { java.io.File(info.path).delete() }
        }
        _uiState.value.pendingResults.forEach { result ->
            result.annotatedVideo?.let { runCatching { java.io.File(it.path).delete() } }
        }
        // Raw recordings kept for a tap re-analysis (the service drops the ones it still holds).
        _uiState.value.plateReanalysis?.let { runCatching { java.io.File(it.videoPath).delete() } }
        _uiState.value.pendingResults.forEach { result ->
            result.plateReanalysis?.let { runCatching { java.io.File(it.videoPath).delete() } }
        }
        // No set is being recorded once this screen is gone, and nobody is
        // left to open the summaries of analyses still queued.
        VideoAnalysisService.setRecordingActive(false)
        VideoAnalysisService.release(analysisOwner.value)
        feedbackEmitter.stopCurrentSpeech()
    }
}

private fun VideoAnalysisService.AnalysisState.Analyzing.toProgress() = AnalysisProgress(
    currentFrame = progress.currentFrame,
    totalFrames = progress.totalFrames,
    percentComplete = progress.percentComplete,
    currentRep = progress.currentRep,
    queued = queued,
    paused = paused
)
