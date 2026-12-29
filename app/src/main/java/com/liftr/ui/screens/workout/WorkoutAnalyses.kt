package com.liftr.ui.screens.workout

import android.content.Context
import android.net.Uri
import androidx.core.content.ContextCompat
import com.liftr.R
import com.liftr.domain.logging.Logger
import com.liftr.domain.model.BarTrackSource
import com.liftr.domain.model.CalibrationData
import com.liftr.domain.model.ExerciseType
import com.liftr.domain.model.SetSummary
import com.liftr.domain.model.TempoPrescription
import com.liftr.domain.repository.VideoStorageRepository
import com.liftr.domain.value.Kilograms
import com.liftr.domain.value.RepCount
import com.liftr.service.VideoAnalysisService
import com.liftr.vision.video.VideoFrameExtractor
import java.io.File
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * The post-exercise analyses of one workout: it hands recordings and imported videos to
 * [VideoAnalysisService], follows them, and keeps what is needed to retry the failed ones or
 * to analyze a set again with a tapped plate.
 *
 * Main thread only, like the ViewModel that owns it.
 *
 * @param uiState the screen's state, shared with the ViewModel
 * @param saveAnalyzedSet puts an analyzed set in the session (replacing the re-analyzed one, if
 *   given) and returns the key of the session set the result stands for, or null
 */
internal class WorkoutAnalyses(
    private val scope: CoroutineScope,
    private val uiState: MutableStateFlow<WorkoutState>,
    private val context: Context,
    private val videoStorageRepository: VideoStorageRepository,
    private val logger: Logger,
    private val saveAnalyzedSet: (SetSummary, PlateReanalysis?) -> Long?
) {
    /** Tap re-analyses in flight, by raw recording path: which set each will replace. */
    private val pendingReanalyses = mutableMapOf<String, PlateReanalysis>()

    /**
     * What each analysis handed to the service was asked to do, by recording path, so a failed
     * one can be run again exactly as it was (lift, load, calibration, tempo and capture rate
     * of the time, not the athlete's current selection).
     */
    class AnalysisRequest(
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

    /**
     * Identifies this workout's analyses, so their results come back here and nowhere else.
     * It changes when the athlete abandons the analyses in flight: everything the old owner
     * still produces is dropped by the result bus, so it can never be mistaken for a newer set.
     */
    private val analysisOwner = MutableStateFlow(java.util.UUID.randomUUID().toString())

    /** The [analysisOwner] now: it changes when what was in flight is abandoned. */
    val currentOwner: String get() = analysisOwner.value

    /** A stopped recording CameraX is still writing out; analyses keep waiting. */
    val recordingFinalizing = MutableStateFlow(false)

    private var importInProgress = false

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
        uiState.update { it.copy(notificationPromptPending = true) }
    }

    /** A failed recording can be retried only once no analysis holds it any more. */
    private suspend fun followRecordingsInUse() {
        VideoAnalysisService.recordingsInUse.collect { inUse ->
            uiState.update { state ->
                val failed = state.failedAnalyses.map { it.copy(recordingInUse = it.recordingPath in inUse) }
                state.copy(failedAnalyses = failed)
            }
        }
    }

    /**
     * Observes the global analysis service state and folds it into UI state.
     * On completion the analyzed set is persisted exactly like a real-time set.
     */
    @OptIn(ExperimentalCoroutinesApi::class)
    fun observeAnalysisService() {
        scope.launch {
            VideoAnalysisService.analysisState.collect { state ->
                when (state) {
                    is VideoAnalysisService.AnalysisState.Analyzing -> uiState.update {
                        it.copy(
                            analysisProgress = state.toProgress(),
                            analysisRunIndex = state.runIndex,
                            analysisError = null
                        )
                    }
                    // Queue drained: the next analysis gets its banner back.
                    is VideoAnalysisService.AnalysisState.Idle -> uiState.update {
                        it.copy(analysisProgress = null, analysisProgressDismissed = false)
                    }
                    else -> Unit
                }
            }
        }
        scope.launch {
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
                        uiState.update {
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
        scope.launch { followRecordingsInUse() }
        // Analyses wait while a set is recorded, and until its file is
        // written out, so they never compete with it.
        scope.launch {
            combine(
                uiState.map { it.isRecording || it.isVideoRecording },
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
            failedAtMs = System.currentTimeMillis(),
            recordingInUse = path in VideoAnalysisService.recordingsInUse.value
        )
        uiState.update { state ->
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
        uiState.update { current ->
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
     * What to analyze a video as: the current selection, or the set of [reanalyzing].
     * Read it when the athlete acts, not when the file is ready.
     */
    fun analysisRequest(
        calibration: CalibrationData,
        plateSeed: Pair<Float, Float>? = null,
        reanalyzing: SetSummary? = null
    ): AnalysisRequest {
        val state = uiState.value
        return AnalysisRequest(
            exercise = reanalyzing?.exerciseType ?: state.selectedExercise,
            weight = reanalyzing?.weight ?: state.weight,
            targetReps = reanalyzing?.targetReps?.value ?: state.targetReps.value,
            calibration = calibration,
            tempoPrescription = if (state.tempoModeEnabled) state.tempoPrescription else null,
            plateSeed = plateSeed
        )
    }

    fun startAnalysis(videoFile: File, request: AnalysisRequest, captureFps: Int?) {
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
        VideoAnalysisService.startRefused(videoFile)
        analysisSettled()
        val message = context.getString(R.string.analysis_start_failed)
        recordFailure(videoFile.absolutePath, message)
        // Nothing ran, so no Idle follows to drop the placeholder: drop it unless another analysis runs.
        val running = VideoAnalysisService.analysisState.value !is VideoAnalysisService.AnalysisState.Idle
        uiState.update {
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
    fun reanalyzeWithPlateTap(seed: Pair<Float, Float>, calibration: CalibrationData?) {
        val current = uiState.value
        val offer = current.plateReanalysis ?: return
        val summary = current.lastSetSummary ?: return
        val raw = File(offer.videoPath)
        if (!raw.exists()) {
            uiState.update { it.copy(analysisError = context.getString(R.string.analysis_retry_recording_gone)) }
            return
        }
        if (calibration == null) {
            uiState.update { it.copy(analysisError = context.getString(R.string.analysis_needs_height)) }
            return
        }
        pendingReanalyses[offer.videoPath] = offer
        // The first result's annotated export is superseded; the raw file is the re-analysis input.
        current.annotatedVideo?.path?.takeIf { it != offer.videoPath }?.let { runCatching { File(it).delete() } }
        uiState.update {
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
    fun releaseKeptRecording(offer: PlateReanalysis?) {
        if (offer == null || offer.videoPath in pendingReanalyses) return
        runCatching { File(offer.videoPath).delete() }
        analysisCaptureFps.remove(offer.videoPath)
    }

    /**
     * Analyze a video picked from the gallery (e.g. a slow-motion clip from the
     * phone's camera app). The capture rate comes from the file's metadata.
     */
    fun importVideo(uri: Uri, calibration: CalibrationData?) {
        val state = uiState.value
        if (importInProgress) return  // a double tap on the picker result would queue two analyses
        if (state.isRecording || state.isVideoRecording) {
            logger.d(TAG, "importVideo ignored - recording in progress")
            return
        }
        if (calibration == null) {
            uiState.update { it.copy(analysisError = context.getString(R.string.analysis_needs_height)) }
            return
        }
        // The set is what was selected at the pick, whatever is chosen while the file is copied.
        val request = analysisRequest(calibration)
        val owner = analysisOwner.value
        importInProgress = true
        uiState.update { it.copy(analysesInFlight = it.analysesInFlight + 1) }
        scope.launch {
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
                    uiState.update { it.copy(analysisError = context.getString(R.string.video_import_failed)) }
                    analysisSettled()
                    return@launch
                }
                uiState.update {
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

    /** Drops the analyses in flight; the failed ones, and the sets already in the session, stay. */
    fun abandonInFlight() {
        logger.i(TAG, "Abandoning ${uiState.value.analysesInFlight} analysis(es) in flight")
        // The failed entries stay, with their recordings: the athlete did not discard those,
        // and a retry dispatches under the new owner.
        val failedPaths = uiState.value.failedAnalyses.map { it.recordingPath }.toSet()
        // A new owner for whatever comes next; the bus drops everything the old one
        // still delivers (and deletes its videos), including start-time errors.
        VideoAnalysisService.release(analysisOwner.value, keep = failedPaths)
        analysisOwner.value = java.util.UUID.randomUUID().toString()
        // Their plate re-analyses are over with them; the bus deletes those recordings.
        pendingReanalyses.keys.retainAll(failedPaths)
        // The requests of the analyses in flight go with them.
        analysisRequests.keys.retainAll(failedPaths)
        // An idle service will never emit again to drop the placeholder a stop shows while
        // its file is written. A busy one keeps driving the banner with its own state: that
        // is the global queue (the athlete's other analyses too), so it is left alone.
        val serviceIdle = VideoAnalysisService.analysisState.value is VideoAnalysisService.AnalysisState.Idle
        uiState.update {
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

    /**
     * Runs a failed analysis again with the lift, load, calibration and tempo it had, whatever
     * is selected now. It goes through the normal hand-over: counted in flight, under the
     * current owner. The entry stays in place marked retrying, so a second call does nothing;
     * success removes it ([forgetRequest]) and a failure, also a refused start, updates it in
     * place ([recordFailure]).
     */
    fun retryFailedAnalysis(recordingPath: String) {
        val request = analysisRequests[recordingPath]
        val entry = uiState.value.failedAnalyses.firstOrNull { it.recordingPath == recordingPath }
        if (request == null || entry == null || !entry.actionsOffered) return
        val videoFile = File(recordingPath)
        if (videoFile.exists()) {
            uiState.update {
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
            uiState.update { it.copy(analysisError = context.getString(R.string.analysis_retry_recording_gone)) }
        }
    }

    /**
     * Discards a failed analysis and its kept recording. The entry is claimed first (a second
     * call finds nothing), then the file goes through [VideoStorageRepository.deleteRecording].
     * An entry whose recording an analysis is still reading is left alone.
     */
    fun dismissFailedAnalysis(recordingPath: String) {
        val entry = uiState.value.failedAnalyses.firstOrNull { it.recordingPath == recordingPath } ?: return
        if (!entry.actionsOffered) return
        dropFailedAnalysis(recordingPath)
        analysisRequests.remove(recordingPath)
        pendingReanalyses.remove(recordingPath)
        scope.launch(Dispatchers.IO) { videoStorageRepository.deleteRecording(File(recordingPath)) }
    }

    private fun dropFailedAnalysis(recordingPath: String) {
        uiState.update {
            it.copy(failedAnalyses = it.failedAnalyses.filterNot { f -> f.recordingPath == recordingPath })
        }
    }

    /** One analysis handed over by this screen has ended, with a result or a failure. */
    fun analysisSettled() {
        uiState.update { it.copy(analysesInFlight = (it.analysesInFlight - 1).coerceAtLeast(0)) }
    }

    /** The screen is gone. */
    fun close() {
        // No set is being recorded once this screen is gone, and nobody is
        // left to open the summaries of analyses still queued.
        VideoAnalysisService.setRecordingActive(false)
        VideoAnalysisService.release(analysisOwner.value)
    }

    private companion object {
        const val TAG = "WorkoutAnalyses"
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
