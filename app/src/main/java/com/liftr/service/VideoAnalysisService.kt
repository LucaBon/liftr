package com.liftr.service

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.os.Build
import android.os.PowerManager
import android.os.SystemClock
import androidx.core.app.NotificationCompat
import androidx.lifecycle.LifecycleService
import androidx.lifecycle.lifecycleScope
import com.liftr.BuildConfig
import com.liftr.R
import com.liftr.domain.error.LiftrError
import com.liftr.domain.logging.Logger
import com.liftr.domain.model.BarTrackSource
import com.liftr.domain.model.CalibrationData
import com.liftr.domain.model.ExerciseType
import com.liftr.domain.model.FrameAnnotation
import com.liftr.domain.model.SetSummary
import com.liftr.domain.model.TempoPrescription
import com.liftr.domain.repository.SettingsKeys
import com.liftr.domain.repository.SettingsRepository
import com.liftr.domain.repository.VideoStorageRepository
import com.liftr.domain.usecase.AnalyzeVideoUseCase
import com.liftr.domain.value.Kilograms
import com.liftr.domain.vision.PlateTracker
import com.liftr.infrastructure.crash.CrashLog
import com.liftr.ui.common.labelRes
import com.liftr.vision.camera.LensDistortionCorrector
import com.liftr.vision.pose.VideoFramePoseDetector
import com.liftr.vision.recording.AnnotatedVideoGenerator
import com.liftr.vision.recording.FrameCompositor
import com.liftr.vision.video.VideoFilePoseSource
import com.liftr.vision.video.VideoFrameExtractor
import dagger.hilt.android.AndroidEntryPoint
import java.io.File
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap
import javax.inject.Inject
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * Foreground service that runs post-exercise video analysis (Feature 17).
 *
 * Runs in the foreground so analysis survives the user navigating away or
 * locking the screen. Progress is published through the companion
 * [analysisState] StateFlow, and each finished analysis through [results],
 * which keeps it until the screen that started it collects it.
 *
 * Analyses wait while a set is being recorded (see [setRecordingActive]), so
 * the recording never competes with them for the CPU and GPU.
 */
@AndroidEntryPoint
class VideoAnalysisService : LifecycleService() {

    @Inject lateinit var analyzeVideoUseCase: AnalyzeVideoUseCase
    @Inject lateinit var videoStorageRepository: VideoStorageRepository
    @Inject lateinit var annotatedVideoGenerator: AnnotatedVideoGenerator
    @Inject lateinit var settingsRepository: SettingsRepository
    @Inject lateinit var lensDistortionCorrector: LensDistortionCorrector
    @Inject lateinit var logger: Logger
    @Inject lateinit var crashLog: CrashLog

    private val journal by lazy { AnalysisJournal(crashLog) }

    sealed class AnalysisState {
        data object Idle : AnalysisState()

        /**
         * @property queued Recordings waiting behind this one
         * @property paused Waiting for the set being recorded to end
         * @property runIndex Which analysis this is (1 for the first since the service
         *   started, then up by one each time the queue moves on), so a screen can tell
         *   the analysis it dismissed from the next one
         */
        data class Analyzing(
            val progress: AnalyzeVideoUseCase.Progress,
            val queued: Int = 0,
            val paused: Boolean = false,
            val runIndex: Long = 0
        ) : AnalysisState()

        /**
         * @property recordedVideoPath Raw workout recording kept for in-app replay.
         * @property annotatedVideoPath Shareable annotated export (Feature 09),
         *   or null if disabled / generation failed.
         */
        data class Complete(
            val summary: SetSummary,
            val recordedVideoPath: String,
            val annotatedVideoPath: String? = null,
            /** The recording that was analyzed; still on disk only if it was kept (see runAnalysis). */
            val sourceVideoPath: String? = null
        ) : AnalysisState()
        /**
         * @property recordingPath The recording the failed analysis left on disk, if
         *   there is one, so a retry can find it.
         */
        data class Error(val message: String, val recordingPath: String? = null) : AnalysisState()
    }

    /**
     * One queued analysis, with the calibration and tempo [createIntent] handed
     * over for it, and the [owner] its result goes back to.
     */
    private data class AnalysisRequest(
        val ticket: AnalysisTicket,
        val videoFile: File,
        val exerciseType: ExerciseType,
        val weight: Kilograms,
        val targetReps: Int,
        val calibrationData: CalibrationData,
        val tempoPrescription: TempoPrescription?,
        val knownCaptureFps: Int?,
        val plateSeed: Pair<Float, Float>?
    )

    private val requests = Channel<AnalysisRequest>(Channel.UNLIMITED)
    private val queue = AnalysisQueue()

    /** What the notification shows now, so a start while work is pending does not reset it. */
    @Volatile
    private var lastNotification: Notification? = null

    override fun onCreate() {
        super.onCreate()
        // Single worker: analyses run strictly one at a time. Launching one
        // coroutine per start let concurrent runs interleave their writes to the
        // shared state flow, and the first to finish tore down the service (and
        // therefore lifecycleScope) out from under the others.
        lifecycleScope.launch {
            for (request in requests) {
                queue.begin(request.ticket)
                try {
                    // lifecycleScope dispatches to Dispatchers.Main.immediate and
                    // this service shares the app's process, so the analysis must
                    // be moved off that thread explicitly — otherwise minutes of
                    // frame decoding and ML inference block the UI and the app
                    // ANRs. Service lifecycle calls below stay on Main.
                    withContext(Dispatchers.Default) { keepingCpuAwake { runAnalysis(request) } }
                } catch (e: CancellationException) {
                    // The service is going down mid-analysis: the owner still gets its one result.
                    val interrupted = failed(request.videoFile, getString(R.string.analysis_interrupted))
                    deliver(request.ticket, interrupted, "cancelled")
                    throw e
                } finally {
                    AnalysisResultBus.giveBack(request.videoFile)
                    val stopId = queue.finishRunning()
                    // Idle is the last value written, also after failAll emptied the queue.
                    if (queue.pending == 0) {
                        _analysisState.value = AnalysisState.Idle
                        stopForegroundCompat()
                        // The analysis has unwound by now, so no late post can follow this; a
                        // plain notification is not removed by stopForeground.
                        lastNotification = null
                        getSystemService(NotificationManager::class.java).cancel(NOTIFICATION_ID)
                    }
                    // The newest start id: the system refuses it while a newer start is still
                    // on its way to onStartCommand, and honours it after a refused start.
                    stopId?.let(::stopSelf)
                }
            }
        }
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        super.onStartCommand(intent, flags, startId)
        queue.noteStart(startId)

        val owner = intent?.getStringExtra(EXTRA_OWNER)
        val videoPath = intent?.getStringExtra(EXTRA_VIDEO_PATH)
        val exerciseTypeName = intent?.getStringExtra(EXTRA_EXERCISE_TYPE)
        val inputs = intent?.getStringExtra(EXTRA_INPUTS_KEY)?.let { pendingInputs.remove(it) }

        // First, whatever happens next: a service started with startForegroundService that
        // stops without calling this is crashed by the system.
        val shown = lastNotification.takeIf { queue.pending > 0 }
            ?: createNotification(getString(R.string.analysis_preparing), indeterminate = true)
        if (!startForegroundOrFail(shown)) {
            refuseStart(startId, owner, videoPath, exerciseTypeName, AnalysisJournal.STAGE_REFUSED_FOREGROUND)
            return START_NOT_STICKY
        }

        if (owner == null || videoPath == null || exerciseTypeName == null || inputs == null) {
            // Must publish an error: the screen is waiting on this recording's
            // result, and returning silently leaves it waiting forever.
            logger.w(TAG, "Missing analysis params, stopping service")
            refuseStart(startId, owner, videoPath, exerciseTypeName, AnalysisJournal.STAGE_REFUSED_PARAMETERS)
            return START_NOT_STICKY
        }

        val weight = intent.getFloatExtra(EXTRA_WEIGHT, 0f)
        val targetReps = intent.getIntExtra(EXTRA_TARGET_REPS, 0)
        val knownCaptureFps = intent.getIntExtra(EXTRA_CAPTURE_FPS, 0).takeIf { it > 0 }
        val videoFile = File(videoPath)
        if (!videoFile.exists() || videoFile.length() <= 0L) {
            logger.e(TAG, "Recording file missing or empty: $videoPath")
            AnalysisResultBus.giveBack(videoFile)
            refuse(
                startId, owner, AnalysisState.Error(getString(R.string.analysis_recording_missing)),
                exerciseTypeName, AnalysisJournal.STAGE_REFUSED_RECORDING
            )
            return START_NOT_STICKY
        }

        val exerciseType = runCatching { ExerciseType.valueOf(exerciseTypeName) }
            .getOrDefault(ExerciseType.BACK_SQUAT)
        val request = AnalysisRequest(
            ticket = AnalysisTicket(owner, videoFile, exerciseType.name),
            videoFile = videoFile,
            exerciseType = exerciseType,
            weight = Kilograms(weight.coerceAtLeast(0f)),
            targetReps = targetReps,
            calibrationData = inputs.calibrationData,
            tempoPrescription = inputs.tempoPrescription,
            knownCaptureFps = knownCaptureFps,
            plateSeed = inputs.plateSeed
        )
        queue.accept(startId, request.ticket)
        if (requests.trySend(request).isSuccess) {
            // The analysis already running shows how many wait behind it.
            updateAnalyzing { it.copy(queued = queue.pending - 1) }
        } else {
            logger.e(TAG, "Could not queue analysis request")
            val failure = startFailure(videoPath, getString(R.string.analysis_service_start_failed))
            deliver(request.ticket, failure, "queue closed")
            journal.ended(listOf(request.ticket), AnalysisJournal.STAGE_QUEUE_CLOSED)
            AnalysisResultBus.giveBack(videoFile)
            stopIfDrained(queue.withdraw(request.ticket))
        }
        return START_NOT_STICKY
    }

    /**
     * A start that ran no analysis. It must not stop the service while analyses are queued
     * or running; the worker stops it when the last one ends.
     */
    private fun refuse(startId: Int, owner: String?, error: AnalysisState.Error, exercise: String?, reason: String) {
        journal.refused(exercise, reason)
        if (owner != null) finish(owner, error)
        stopIfDrained(queue.refuse(startId))
    }

    /** [refuse] with the generic start-failure message, which names the recording when it exists. */
    private fun refuseStart(startId: Int, owner: String?, videoPath: String?, exercise: String?, reason: String) {
        videoPath?.let { AnalysisResultBus.giveBack(File(it)) }
        refuse(startId, owner, startFailure(videoPath, getString(R.string.analysis_service_start_failed)),
            exercise, reason)
    }

    private fun stopIfDrained(stopId: Int?) {
        if (stopId == null) return
        _analysisState.value = AnalysisState.Idle
        stopForegroundCompat()
        stopSelf(stopId)
    }

    /**
     * False when the system refuses a foreground start (from the background, or after a
     * dataSync timeout on Android 15): IllegalStateException, whose subclass
     * ForegroundServiceStartNotAllowedException exists from API 31, or SecurityException
     * for a type the app may not use. Catching the base types needs no API guard.
     */
    private fun startForegroundOrFail(notification: Notification): Boolean = try {
        startForegroundCompat(notification)
        true
    } catch (e: IllegalStateException) {
        logger.e(TAG, "Foreground start refused", e)
        false
    } catch (e: SecurityException) {
        logger.e(TAG, "Foreground start refused", e)
        false
    }

    /**
     * The system gives a time-limited foreground service (dataSync: 6 hours in 24 on
     * Android 15) a few seconds to stop after this. Only publishes results and asks to
     * stop: the worker's cancellation does the rest in [onDestroy].
     */
    override fun onTimeout(startId: Int, fgsType: Int) {
        logger.w(TAG, "Foreground service time limit reached (type $fgsType), stopping")
        failEverythingOpen(getString(R.string.analysis_timed_out), AnalysisJournal.STAGE_TIMED_OUT)
        // The bare form: the service must stop whatever start ids are outstanding.
        stopSelf()
    }

    override fun onDestroy() {
        failEverythingOpen(getString(R.string.analysis_interrupted), AnalysisJournal.STAGE_DESTROYED)
        _analysisState.value = AnalysisState.Idle
        super.onDestroy()
    }

    /** Closes the queue and gives the running and every queued analysis its error result. */
    private fun failEverythingOpen(message: String, stage: String) {
        requests.close()
        generateSequence { requests.tryReceive().getOrNull() }.forEach { AnalysisResultBus.giveBack(it.videoFile) }
        journal.ended(queue.failAll(message), stage)
        _analysisState.value = AnalysisState.Idle
    }

    /** [AnalysisTicket.finish], logging which path lost when the request had already ended. */
    private fun deliver(ticket: AnalysisTicket, result: AnalysisState, path: String) {
        if (!ticket.finish(result)) logger.w(TAG, "Result dropped, the request had already ended ($path)")
    }

    /**
     * Debug builds: copies the recording about to be analysed, with a note of
     * its settings, to the app's external files so it can be pulled with adb
     * and replayed offline. Keeps the newest [DEBUG_RECORDINGS_KEPT].
     */
    private suspend fun keepDebugRecording(
        videoFile: File,
        exerciseType: ExerciseType,
        weight: Kilograms,
        calibrationData: CalibrationData,
        knownCaptureFps: Int?
    ) = withContext(Dispatchers.IO) {
        runCatching {
            val dir = getExternalFilesDir(DEBUG_RECORDINGS_DIR) ?: return@runCatching
            val copy = File(dir, videoFile.name).also { videoFile.copyTo(it, overwrite = true) }
            File(dir, copy.nameWithoutExtension + ".txt").writeText(
                "exercise=$exerciseType\nweightKg=${weight.value}\n" +
                    "userHeightM=${calibrationData.userHeight}\ncaptureFps=${knownCaptureFps ?: "unknown"}\n"
            )
            dir.listFiles { f -> f.extension != "txt" }.orEmpty().sortedByDescending { it.lastModified() }
                .drop(DEBUG_RECORDINGS_KEPT).forEach {
                    it.delete()
                    File(dir, it.nameWithoutExtension + ".txt").delete()
                }
            logger.i(TAG, "Debug copy of the recording: ${copy.absolutePath}")
        }.onFailure { logger.w(TAG, "Could not keep a debug copy of the recording: ${it.message}") }
    }

    /**
     * Holds the CPU awake for one analysis: a foreground service alone lets the phone
     * sleep once the screen is off. The timeout is only a safety net, well past any
     * real analysis; the lock is released when [block] ends, however it ends.
     */
    private suspend fun keepingCpuAwake(block: suspend () -> Unit) {
        val wakeLock = getSystemService(PowerManager::class.java)
            .newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, WAKE_LOCK_TAG)
        wakeLock.setReferenceCounted(false)
        wakeLock.acquire(WAKE_LOCK_TIMEOUT_MS)
        try {
            block()
        } finally {
            wakeLock.release()
        }
    }

    private suspend fun runAnalysis(request: AnalysisRequest) {
        val ticket = request.ticket
        val videoFile = request.videoFile
        val exerciseType = request.exerciseType
        val weight = request.weight
        val targetReps = request.targetReps
        val calibrationData = request.calibrationData
        val tempoPrescription = request.tempoPrescription
        val knownCaptureFps = request.knownCaptureFps
        val plateSeed = request.plateSeed
        val runJournal = journal.run(exerciseType.name)
        try {
            showProgress(ticket, AnalyzeVideoUseCase.Progress(0, 1, 0f, 0))
            waitWhileRecording()
            if (BuildConfig.DEBUG) {
                keepDebugRecording(videoFile, exerciseType, weight, calibrationData, knownCaptureFps)
            }

            // Only checks that the model file opens: a throwaway landmarker here would be a
            // second GPU one. A landmarker that fails to load is caught by the detector
            // factory below, which fails the analysis instead of reporting no poses.
            runJournal.checkingPoseModel()
            if (!VideoFramePoseDetector.isModelAssetAvailable(applicationContext)) {
                discardRecordings(AnalysisEnd.Failed, ticket)
                runJournal.failed(AnalysisJournal.STAGE_POSE_MODEL, getString(R.string.analysis_pose_unavailable))
                deliver(ticket, failed(videoFile, getString(R.string.analysis_pose_unavailable)), "pose model")
                return
            }

            val saveAnnotated = settingsRepository
                .getBooleanSetting(SettingsKeys.SAVE_ANNOTATED_VIDEO, false).first()
            val plateDiameterM = settingsRepository.getFloatSetting(
                SettingsKeys.PLATE_DIAMETER_M, SettingsKeys.DEFAULT_PLATE_DIAMETER_M
            ).first()
            val annotations = if (saveAnnotated) mutableListOf<FrameAnnotation>() else null
            // One per analysis: the service outlives it, and the next must publish at once.
            val throttle = ProgressThrottle(clock = SystemClock::elapsedRealtime)

            runJournal.decoding(0)
            val result = analyzeVideoUseCase.invoke(
                params = AnalyzeVideoUseCase.Params(
                    videoFile = videoFile,
                    exerciseType = exerciseType,
                    weight = weight,
                    targetReps = targetReps,
                    calibrationData = calibrationData,
                    tempoPrescription = tempoPrescription
                ),
                poseSource = VideoFilePoseSource(
                    videoFile,
                    createPoseDetector = {
                        VideoFramePoseDetector(
                            context = applicationContext,
                            logger = logger,
                            lensDistortionCorrector = lensDistortionCorrector,
                            perFrame = exerciseType.isJumpExercise()
                        ).also {
                            if (!it.isAvailable()) {
                                it.close()
                                error(getString(R.string.analysis_pose_unavailable))
                            }
                        }
                    },
                    logger = logger,
                    knownCaptureFps = knownCaptureFps,
                    beforeFrame = ::waitWhileRecording,
                    createPlateTracker = if (exerciseType.tracksBarPlate()) ::PlateTracker else null,
                    exerciseType = exerciseType,
                    calibrationData = calibrationData,
                    plateDiameterM = plateDiameterM,
                    plateSeed = plateSeed
                ),
                onProgress = { progress ->
                    val percent = ProgressThrottle.percentOf(progress)
                    val last = ProgressThrottle.isLast(progress)
                    runJournal.decoding(percent)
                    if (throttle.shouldPublish(percent, last)) showProgress(ticket, progress)
                    if (throttle.shouldNotify(last)) {
                        updateNotification(
                            getString(R.string.analysis_notification_progress, percent),
                            percent = percent
                        )
                    }
                },
                onFrameAnnotation = annotations?.let { sink -> { frame -> sink.add(frame) } }
            )

            result.fold(
                onSuccess = { summary ->
                    runJournal.finishing()
                    val annotatedPath = if (saveAnnotated && !annotations.isNullOrEmpty()) {
                        runJournal.renderingAnnotatedVideo()
                        generateAnnotatedVideo(videoFile, exerciseType, weight, targetReps, annotations)
                    } else null
                    // Keep the raw recording for in-app replay. If an annotated
                    // export was produced, drop the raw file to save space, unless the
                    // plate was not found: the lifter can tap it and analyze again, so
                    // the raw file stays until the summary is dismissed.
                    val keepForTap = exerciseType.tracksBarPlate() &&
                        summary.barTrackSource == BarTrackSource.LANDMARKS
                    val playbackPath = annotatedPath ?: videoFile.absolutePath
                    val complete = AnalysisState.Complete(
                        summary = summary,
                        recordedVideoPath = playbackPath,
                        annotatedVideoPath = annotatedPath,
                        sourceVideoPath = videoFile.absolutePath
                    )
                    // The request is claimed before anything is deleted: a timeout or destroy
                    // may have ended it with an error that names the raw recording.
                    val end = claimComplete(ticket, complete, annotatedPath, keepForTap)
                    if (end is AnalysisEnd.Superseded) {
                        logger.w(TAG, "Result dropped, the request had already ended (complete)")
                    }
                    discardRecordings(end, ticket)
                    logger.i(TAG, "Analysis complete (playback=$playbackPath, annotated=$annotatedPath)")
                },
                onFailure = { error ->
                    discardRecordings(AnalysisEnd.Failed, ticket)
                    runJournal.failed(error, jobActive = true)
                    deliver(ticket, failed(videoFile, userMessage(error)), "failure")
                    logger.e(TAG, "Analysis failed", error)
                }
            )
        } catch (e: CancellationException) {
            // Rethrown only when this job was cancelled (the service is going down): the
            // recording stays and nothing is published. A stray one is an ordinary failure,
            // or it would end the worker loop and strand every later request.
            runJournal.failed(e, jobActive = currentCoroutineContext().isActive)
            currentCoroutineContext().ensureActive()
            discardRecordings(AnalysisEnd.Failed, ticket)
            deliver(ticket, failed(videoFile, userMessage(e)), "stray cancellation")
            logger.e(TAG, "Analysis crashed", e)
        } catch (e: Throwable) {
            discardRecordings(AnalysisEnd.Failed, ticket)
            runJournal.failed(e, jobActive = true)
            deliver(ticket, failed(videoFile, userMessage(e)), "crash")
            logger.e(TAG, "Analysis crashed", e)
        }
        // Per-run resources (pose detectors) are closed by each analysis pass.
        // Tearing down the service is the worker loop's job, once the whole
        // queue is drained — doing it per run cancelled analyses that were
        // still waiting behind this one.
    }

    /**
     * What the athlete reads about a failed analysis. An exception's own message is English and
     * technical: it goes to the log, and the only cause told is the one they can act on.
     */
    private fun userMessage(error: Throwable): String = getString(
        if (error is LiftrError.ValidationError && error.field == VideoFrameExtractor.ERROR_FIELD) {
            R.string.analysis_variable_speed_video
        } else {
            R.string.analysis_failed
        }
    )

    private fun failed(video: File, message: String?) =
        failedAnalysis(video, message, getString(R.string.analysis_failed))

    /** A start-up error that still names the recording when it exists, so a retry can find it. */
    private fun startFailure(videoPath: String?, message: String): AnalysisState.Error {
        val video = videoPath?.let(::File)?.takeIf { it.exists() }
        return if (video != null) failed(video, message) else AnalysisState.Error(message)
    }

    /**
     * The only place a recording is deleted: every way [runAnalysis] ends goes through
     * [recordingsToDelete], which keeps the file of a failed analysis and those the athlete can
     * still retry.
     */
    private fun discardRecordings(end: AnalysisEnd, ticket: AnalysisTicket) {
        recordingsToDelete(ticket.owner, end, ticket.video).forEach { videoStorageRepository.deleteRecording(it) }
    }

    /** Only the running request publishes: a late value after a timeout would undo Idle. */
    private fun showProgress(ticket: AnalysisTicket, progress: AnalyzeVideoUseCase.Progress) {
        if (!queue.isRunning(ticket)) return
        _analysisState.value = AnalysisState.Analyzing(
            progress,
            queued = queue.pending - 1,
            paused = recordingActive.value,
            runIndex = queue.runIndex
        )
    }

    private fun updateAnalyzing(change: (AnalysisState.Analyzing) -> AnalysisState.Analyzing) {
        _analysisState.update { if (it is AnalysisState.Analyzing) change(it) else it }
    }

    /**
     * Suspends while a set is being recorded: decoding and the pose model
     * would compete with the recording for the CPU and GPU, and a dropped
     * frame costs a jump's takeoff timing.
     */
    private suspend fun waitWhileRecording() {
        if (!recordingActive.value) return
        logger.i(TAG, "Recording in progress, analysis paused")
        updateAnalyzing { it.copy(paused = true) }
        updateNotificationIndeterminate(getString(R.string.analysis_notification_paused))
        recordingActive.first { !it }
        updateAnalyzing { it.copy(paused = false) }
        logger.i(TAG, "Recording ended, analysis resumed")
    }

    /**
     * Second pass: burn the skeleton + HUD into a shareable MP4 (Feature 09).
     * Returns the annotated file path, or null on failure (never throws).
     *
     * A set recorded meanwhile stops the render, which starts over once the
     * recording ends: pausing it instead would keep a hardware encoder the
     * camera needs.
     */
    private suspend fun generateAnnotatedVideo(
        videoFile: File,
        exerciseType: ExerciseType,
        weight: Kilograms,
        targetReps: Int,
        annotations: List<FrameAnnotation>
    ): String? {
        while (true) {
            waitWhileRecording()
            updateNotificationIndeterminate(getString(R.string.analysis_notification_rendering))
            val outputFile = videoStorageRepository.getAnnotatedFile(
                exerciseType, System.currentTimeMillis()
            )
            val rendered = annotatedVideoGenerator.generate(
                AnnotatedVideoGenerator.Params(
                    sourceVideo = videoFile,
                    outputFile = outputFile,
                    annotations = annotations,
                    header = FrameCompositor.Header(
                        exerciseLabel = getString(exerciseType.labelRes),
                        weightKg = weight.value,
                        repText = { reps ->
                            if (targetReps > 0) getString(R.string.video_rep_of_target, reps, targetReps)
                            else getString(R.string.video_rep, reps)
                        },
                        zoneText = { zone -> getString(zone.labelRes) }
                    )
                ),
                abortIf = { recordingActive.value }
            )
            if (rendered != null || !recordingActive.value) return rendered?.absolutePath
            logger.i(TAG, "Recording started, annotated video will render again after it")
        }
    }

    private fun startForegroundCompat(notification: Notification) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            startForeground(NOTIFICATION_ID, notification, ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC)
        } else {
            startForeground(NOTIFICATION_ID, notification)
        }
    }

    private fun stopForegroundCompat() {
        stopForeground(STOP_FOREGROUND_REMOVE)
    }

    private fun ensureChannel() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val channel = NotificationChannel(
                CHANNEL_ID, getString(R.string.analysis_channel_name), NotificationManager.IMPORTANCE_LOW
            ).apply { description = getString(R.string.analysis_channel_description) }
            getSystemService(NotificationManager::class.java).createNotificationChannel(channel)
        }
    }

    private fun createNotification(
        text: String,
        percent: Int = 0,
        indeterminate: Boolean = false
    ): Notification {
        ensureChannel()
        val notification = NotificationCompat.Builder(this, CHANNEL_ID)
            .setContentTitle(getString(R.string.analysis_notification_title))
            .setContentText(text)
            .setSmallIcon(android.R.drawable.stat_sys_download)
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .setProgress(100, percent, indeterminate)
            .build()
        lastNotification = notification
        return notification
    }

    /**
     * Posted only while a request runs: after a timeout or destroy the analysis may still
     * unwind on Default, and a late post would outlive the service's own notification.
     */
    private fun post(notification: () -> Notification) {
        if (!queue.hasRunning) return
        getSystemService(NotificationManager::class.java).notify(NOTIFICATION_ID, notification())
    }

    private fun updateNotification(text: String, percent: Int) =
        post { createNotification(text, percent = percent) }

    private fun updateNotificationIndeterminate(text: String) =
        post { createNotification(text, indeterminate = true) }

    companion object {
        private const val TAG = "VideoAnalysisService"
        private const val CHANNEL_ID = "video_analysis"
        private const val NOTIFICATION_ID = 1001
        private const val WAKE_LOCK_TAG = "liftr:video_analysis"
        private const val WAKE_LOCK_TIMEOUT_MS = 2 * 60 * 60 * 1000L

        private const val EXTRA_VIDEO_PATH = "video_path"
        private const val EXTRA_EXERCISE_TYPE = "exercise_type"
        private const val EXTRA_WEIGHT = "weight"
        private const val EXTRA_TARGET_REPS = "target_reps"
        private const val EXTRA_OWNER = "owner"
        private const val EXTRA_INPUTS_KEY = "inputs_key"
        private const val EXTRA_CAPTURE_FPS = "capture_fps"
        private const val DEBUG_RECORDINGS_DIR = "debug_recordings"
        private const val DEBUG_RECORDINGS_KEPT = 5

        private val _analysisState = MutableStateFlow<AnalysisState>(AnalysisState.Idle)

        /** Progress of the queue: [AnalysisState.Analyzing] while it runs, else [AnalysisState.Idle]. */
        val analysisState: StateFlow<AnalysisState> = _analysisState.asStateFlow()

        /** See [AnalysisResultBus.results]. */
        fun results(owner: String): Flow<AnalysisState> = AnalysisResultBus.results(owner)

        /** See [AnalysisResultBus.release]. */
        fun release(owner: String, keep: Set<String> = emptySet()) = AnalysisResultBus.release(owner, keep)

        /** See [AnalysisResultBus.recordingsInUse]. */
        val recordingsInUse: StateFlow<Map<String, Int>> get() = AnalysisResultBus.recordingsInUse

        /** The system refused to start the service with the intent [createIntent] made for [videoFile]. */
        fun startRefused(videoFile: File) = AnalysisResultBus.giveBack(videoFile.absoluteFile)

        private fun finish(owner: String, result: AnalysisState) = AnalysisResultBus.finish(owner, result)

        private val recordingActive = MutableStateFlow(false)

        /** Tell queued and running analyses whether a set is being recorded; they wait while it is. */
        fun setRecordingActive(active: Boolean) {
            recordingActive.value = active
        }

        private class Inputs(
            val calibrationData: CalibrationData,
            val tempoPrescription: TempoPrescription?,
            /** Normalized (x, y) the user tapped on the plate, or null. */
            val plateSeed: Pair<Float, Float>? = null
        )

        // Passed out-of-band because CalibrationData/TempoPrescription are
        // awkward to marshal through Intent extras. Keyed per request, so a
        // queue draining between createIntent and onStartCommand can't drop them.
        private val pendingInputs = ConcurrentHashMap<String, Inputs>()

        /** @param owner Who [results] hands this analysis' result back to. */
        fun createIntent(
            context: Context,
            owner: String,
            videoFile: File,
            exerciseType: ExerciseType,
            weight: Kilograms,
            targetReps: Int,
            calibrationData: CalibrationData,
            tempoPrescription: TempoPrescription? = null,
            knownCaptureFps: Int? = null,
            plateSeed: Pair<Float, Float>? = null
        ): Intent {
            val inputsKey = UUID.randomUUID().toString()
            pendingInputs[inputsKey] = Inputs(calibrationData, tempoPrescription, plateSeed)
            AnalysisResultBus.take(videoFile.absoluteFile)
            return Intent(context, VideoAnalysisService::class.java).apply {
                putExtra(EXTRA_OWNER, owner)
                putExtra(EXTRA_INPUTS_KEY, inputsKey)
                putExtra(EXTRA_VIDEO_PATH, videoFile.absolutePath)
                putExtra(EXTRA_EXERCISE_TYPE, exerciseType.name)
                putExtra(EXTRA_WEIGHT, weight.value)
                putExtra(EXTRA_TARGET_REPS, targetReps)
                knownCaptureFps?.let { putExtra(EXTRA_CAPTURE_FPS, it) }
            }
        }
    }
}
