package com.liftr.ui.screens.workout

import androidx.lifecycle.ViewModel
import com.liftr.domain.feedback.IFeedbackEmitter
import com.liftr.domain.logging.Logger
import com.liftr.domain.model.FeedbackEvent
import com.liftr.domain.model.Rep
import com.liftr.domain.model.RepJumpData
import com.liftr.domain.model.Set
import com.liftr.domain.model.SetSummary
import com.liftr.domain.model.Workout
import com.liftr.domain.model.WorkoutDraft
import com.liftr.domain.repository.WorkoutDraftRepository
import com.liftr.domain.usecase.CheckPersonalRecordsUseCase
import com.liftr.domain.usecase.SaveWorkoutUseCase
import com.liftr.domain.value.Meters
import com.liftr.domain.value.MetersPerSecond
import java.util.Date
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * The sets finished in one workout, from the first set to the save: it keeps their draft on
 * disk, brings back the one of an interrupted workout, saves the session and checks each new
 * set for personal records.
 *
 * Main thread only, like the ViewModel that owns it.
 *
 * @param uiState the screen's state, shared with the ViewModel
 * @param saveFailedMessage the text to show when the workout could not be written
 */
internal class WorkoutSession(
    private val scope: CoroutineScope,
    private val uiState: MutableStateFlow<WorkoutState>,
    private val saveWorkoutUseCase: SaveWorkoutUseCase,
    private val checkPersonalRecordsUseCase: CheckPersonalRecordsUseCase,
    private val workoutDraftRepository: WorkoutDraftRepository,
    private val feedbackEmitter: IFeedbackEmitter,
    private val logger: Logger,
    private val saveFailedMessage: () -> String
) {
    /** Guards against a second save being started while one is in flight. */
    private var isSaving = false

    // --- Session-level accumulators for workout persistence ---
    private val completedSets = mutableListOf<Set>()

    /** Sets handed to [saveWorkout] whose write has not succeeded yet: still part of the draft. */
    private var setsBeingSaved = emptyList<Set>()

    private var workoutStartTime: Long = 0L

    /** Reads back the draft of an interrupted workout; nothing writes the draft before it ends. */
    private val draftRestored: Job = scope.launch { restoreDraft() }

    /** Sets finished in this session and not handed to a save. */
    val setCount: Int get() = completedSets.size

    /** A set recorded for analysis starts: the first one starts the workout. */
    fun startIfNew() {
        if (completedSets.isEmpty() && workoutStartTime == 0L) {
            workoutStartTime = System.currentTimeMillis()
        }
    }

    /** A live or manual set starts: with no finished set, the workout starts now. */
    fun startIfEmpty() {
        if (completedSets.isEmpty()) {
            workoutStartTime = System.currentTimeMillis()
        }
    }

    /** Adds a finished set to the session and its draft. */
    fun add(set: Set) {
        completedSets.add(set)
        uiState.update { it.withLoggedSet(completedSets.size) }
        syncDraft()
    }

    private fun WorkoutState.withLoggedSet(sets: Int) =
        copy(completedSetCount = sets, loggedSet = LoggedSet(number = sets))

    /**
     * Persists a set produced by post-exercise analysis. Mirrors the tail of the
     * real-time stop (accumulate set, PR check). It never touches the rest timer.
     *
     * A tap re-analysis ([reanalysis]) replaces the set it was made from instead of
     * adding one: the session holds it once and the PR check sees only the replacing
     * set (session tonnage is counted once).
     *
     * @return the key ([Set.timestamp]) of the session set this result stands for, or null
     */
    fun saveAnalyzedSet(summary: SetSummary, reanalysis: PlateReanalysis? = null): Long? {
        // A recording started and stopped by mistake: nothing to keep.
        if (summary.completedReps.value == 0) {
            logger.i(TAG, "Analyzed ${summary.exerciseType} set has no reps, not saved")
            return reanalysis?.setKey
        }
        startIfNew()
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
        uiState.update {
            // A re-analysis corrects a set the athlete already saw logged.
            if (update.action == AnalyzedSetAction.REPLACE) {
                it.copy(completedSetCount = completedSets.size)
            } else {
                it.withLoggedSet(completedSets.size)
            }
        }
        syncDraft()
        logger.i(TAG, "Analyzed set ${update.action} (${completedSets.size} sets in session)")

        checkForPersonalRecords(completedSet)

        // A re-analysis is not a new set: no rest to start.
        if (update.action == AnalyzedSetAction.REPLACE) return completedSet.timestamp

        // No rest timer here: rest counts from the Stop press (WorkoutViewModel.stopPostExerciseRecording),
        // however late the result arrives, and an imported video is not a set just ended.
        return completedSet.timestamp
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
        if (isSaving || uiState.value.analysesInFlight > 0) {
            logger.w(TAG, "Save skipped: in progress=$isSaving, analyses in flight=${uiState.value.analysesInFlight}")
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
        uiState.update { it.copy(completedSetCount = 0, loggedSet = null) }

        // The screen closes right after the tap. The write and the draft that goes with it
        // must both finish, or the saved workout would come back as an interrupted one.
        scope.launch {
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
            uiState.update { it.copy(workoutSaved = true) }
        }.onFailure { error ->
            logger.e(TAG, "Failed to save workout: ${error.message}", error)
            // Put the sets back so the session isn't lost, keeping any that
            // arrived while the write was in flight.
            completedSets.addAll(0, setsToSave)
            uiState.update {
                it.copy(
                    completedSetCount = completedSets.size,
                    analysisError = saveFailedMessage()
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
        uiState.update { it.copy(completedSetCount = 0, loggedSet = null) }
        syncDraft()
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
        uiState.update {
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
        scope.launch {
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
     * Checks if the just-completed [set], already in the session, breaks any personal records:
     * the saved ones and the session's other sets, which are not saved yet.
     */
    fun checkForPersonalRecords(set: Set) {
        // Read now: by the time the check runs another set may have joined, and it would hide this one's record.
        val others = (setsBeingSaved + completedSets).filterNot { it === set }
        scope.launch {
            try {
                // Calculate session tonnage so far
                val sessionTonnage = completedSets.sumOf {
                    (it.weight.value * it.completedReps.value).toDouble()
                }.toFloat()

                val newPRs = checkPersonalRecordsUseCase(
                    CheckPersonalRecordsUseCase.Params(
                        exerciseType = set.exerciseType,
                        set = set,
                        sessionTonnage = sessionTonnage,
                        otherSessionSets = others
                    )
                )

                if (newPRs.isNotEmpty()) {
                    logger.i(TAG, "New PRs detected: ${newPRs.map { it.type.displayName }}")
                    uiState.update { it.copy(newPersonalRecords = newPRs) }
                    feedbackEmitter.emit(FeedbackEvent.PersonalRecord)
                }
            } catch (e: Exception) {
                logger.e(TAG, "Error checking personal records: ${e.message}", e)
            }
        }
    }

    private companion object {
        const val TAG = "WorkoutSession"
    }
}

/**
 * Attach each jump's measurements and center-of-mass path to its rep, so
 * they are saved with the set; reps of other exercises are unchanged.
 */
internal fun withJumpData(reps: List<Rep>, summary: SetSummary): List<Rep> {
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
internal fun withCatchTypes(reps: List<Rep>, summary: SetSummary): List<Rep> =
    reps.mapIndexed { index, rep -> rep.copy(catchType = summary.repCatchTypes.getOrNull(index)) }
