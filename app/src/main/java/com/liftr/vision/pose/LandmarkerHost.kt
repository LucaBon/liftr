package com.liftr.vision.pose

import com.liftr.domain.logging.Logger
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import java.util.concurrent.Callable
import java.util.concurrent.ExecutionException
import java.util.concurrent.ExecutorService
import java.util.concurrent.Future
import java.util.concurrent.RejectedExecutionException
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean

/**
 * Owns the one live landmarker and runs every create, use and close of it on
 * [executor], which must be a real single thread: MediaPipe's GPU context is tied
 * to the thread that created it, and closing a landmarker from another thread
 * (or while it is still starting) crashed natively (SIGBUS in mediapipe_gl_runner).
 *
 * - Creation is lazy and never blocks the caller: the first frame schedules it on
 *   [executor] and gets null, as does every frame until the landmarker is ready
 *   (including while any create or close is queued or running).
 * - [requestModel] records the wish and, when it differs from the live landmarker,
 *   schedules an eager CLOSE of that landmarker: with no frames flowing (leaving
 *   calibration in a release build) nothing stays alive. The new model is created
 *   only when a frame arrives. No periodic release/recreate cycle.
 * - A landmarker is never closed younger than [MIN_LANDMARKER_LIFETIME_MS]: the
 *   pose thread waits first (closing one whose GL thread is still starting crashed
 *   natively). Frames keep getting null meanwhile.
 * - The old landmarker is closed before the new one is created, so two never exist.
 *   If the requested model changed while a creation ran, or the host was closed, the
 *   new landmarker is closed instead of published.
 * - A model that failed to load (GPU and CPU) is not retried on every frame: it is
 *   retried when a different model is requested. [available] reports the outcome.
 *
 * @param create Runs on [executor] only, with a generation number for the landmarker
 *   (see [isCurrent]). Returns null when the model cannot be created.
 * @param clockMs Monotonic milliseconds; injected so tests do not really wait.
 * @param sleeper Sleeps on the pose thread; injected for the same reason.
 * @param beforeSubmit Test seam: runs between the readiness check and the submit in [run].
 */
@Suppress("LongParameterList") // the clock, sleeper and seam are test injections with defaults
internal class LandmarkerHost<T : AutoCloseable>(
    private val executor: ExecutorService,
    private val logger: Logger,
    initialModel: String,
    private val clockMs: () -> Long = { System.nanoTime() / NANOS_PER_MS },
    private val sleeper: (Long) -> Unit = { Thread.sleep(it) },
    private val beforeSubmit: () -> Unit = {},
    private val create: (modelPath: String, generation: Int) -> T?
) {
    private val _available = MutableStateFlow(true)

    /** False once creation failed for the requested model; true again after a successful one. */
    val available: StateFlow<Boolean> = _available.asStateFlow()

    @Volatile private var requestedModel = initialModel
    @Volatile private var closed = false

    // True from the moment a create or close is scheduled until it is done.
    private val setupQueued = AtomicBoolean(false)

    // Touched only on [executor]; the volatile mirrors are for the cheap readiness check.
    private var landmarker: T? = null
    private var createdAtMs = 0L
    private var nextGeneration = 0
    @Volatile private var landmarkerModel: String? = null
    @Volatile private var failedModel: String? = null
    @Volatile private var liveGeneration = NO_GENERATION

    /** The model the next frames will use (the last one requested). */
    val currentModel: String get() = requestedModel

    /**
     * Whether results of the landmarker created with [generation] still count: false once
     * it is being closed or replaced, so a late result cannot reach the next landmarker's state.
     */
    fun isCurrent(generation: Int): Boolean = generation == liveGeneration

    fun requestModel(modelPath: String) {
        if (modelPath != requestedModel) {
            // A different request earns a fresh attempt, and a failure of the old one no
            // longer counts: the next frame tries again; a new failure reports unavailable again.
            failedModel = null
            _available.value = true
        }
        requestedModel = modelPath
        if (!closed && landmarkerModel != null && landmarkerModel != modelPath) scheduleSetup(createMissing = false)
    }

    /**
     * Runs [block] with the landmarker on [executor], blocking the caller until it is
     * done, or returns null at once when the landmarker is not ready: still being
     * created, switched or closed, failed, or closed for good. The block never runs
     * after this returns, even when the caller is interrupted, so the caller may
     * release what it passed in.
     */
    fun <R> run(block: (T) -> R): R? {
        val wanted = requestedModel
        if (closed || setupQueued.get() || landmarkerModel != wanted) {
            if (!closed && failedModel != wanted) scheduleSetup(createMissing = true)
            return null
        }
        beforeSubmit()
        return try {
            val task = executor.submit(Callable { landmarker?.takeIf { landmarkerModel == wanted }?.let(block) })
            awaitUninterruptibly(logger, task)
        } catch (e: RejectedExecutionException) {
            logger.w(TAG, "Frame dropped, the landmarker thread is stopped: ${e.message}")
            null
        } catch (e: ExecutionException) {
            throw e.cause ?: e
        }
    }


    private fun scheduleSetup(createMissing: Boolean) {
        if (!setupQueued.compareAndSet(false, true)) return
        try {
            executor.execute {
                try {
                    applyRequestedModel(createMissing)
                } finally {
                    setupQueued.set(false)
                    // A request that came in while this ran saw the flag and did not schedule.
                    if (!closed && landmarkerModel != null && landmarkerModel != requestedModel) {
                        scheduleSetup(createMissing = false)
                    }
                }
            }
        } catch (e: RejectedExecutionException) {
            logger.w(TAG, "Setup not scheduled, the landmarker thread is stopped: ${e.message}")
            setupQueued.set(false)
        }
    }

    // On [executor]
    private fun applyRequestedModel(createMissing: Boolean) {
        if (closed) {
            closeCurrent()
            return
        }
        val target = requestedModel
        if (landmarkerModel != null && landmarkerModel != target) closeCurrent()
        if (createMissing && landmarkerModel != target) createAndPublish(target)
    }

    // On [executor]. Creation catches Throwable: a missing native library is an Error.
    @Suppress("TooGenericExceptionCaught")
    private fun createAndPublish(target: String) {
        val created = try {
            create(target, nextGeneration)
        } catch (t: Throwable) {
            logger.e(TAG, "Creating the landmarker threw", t)
            null
        }
        // An abandoned or closed-over attempt says nothing about the wanted model.
        val wanted = !closed && requestedModel == target
        if (created == null) {
            if (wanted) {
                failedModel = target
                _available.value = false
            }
            return
        }
        val generation = nextGeneration++
        val born = clockMs()
        if (!wanted) {
            logger.i(TAG, "Dropping the landmarker for $target: no longer wanted")
            closeAged(created, born)
            return
        }
        failedModel = null
        _available.value = true
        landmarker = created
        createdAtMs = born
        landmarkerModel = target
        liveGeneration = generation
    }

    /**
     * Closes the landmarker on [executor] and stops it, once it is old enough. Not
     * cancellable: it is not a coroutine, and it waits a bounded time for the close.
     * Blocks the caller for up to the minimum age plus 5 s: never call it on the main thread.
     */
    fun close() {
        closed = true
        try {
            executor.execute { closeCurrent() }
        } catch (e: RejectedExecutionException) {
            logger.d(TAG, "Already closed: ${e.message}")
            return
        }
        executor.shutdown()
        try {
            executor.awaitTermination(CLOSE_WAIT_SECONDS, TimeUnit.SECONDS)
        } catch (e: InterruptedException) {
            Thread.currentThread().interrupt()
            logger.w(TAG, "Interrupted while waiting for the landmarker to close: ${e.message}")
        }
    }

    // On [executor]
    private fun closeCurrent() {
        val current = landmarker ?: return
        logger.i(TAG, "Closing the landmarker for $landmarkerModel")
        // Frames and results stop counting now; the close itself may wait for the minimum age.
        landmarkerModel = null
        liveGeneration = NO_GENERATION
        landmarker = null
        closeAged(current, createdAtMs)
    }

    private fun closeAged(l: T, bornMs: Long) {
        val wait = MIN_LANDMARKER_LIFETIME_MS - (clockMs() - bornMs)
        if (wait > 0) sleeper(wait)
        closeQuietly(l)
    }

    // A native close failure must not stop the switch or the shutdown.
    @Suppress("TooGenericExceptionCaught")
    private fun closeQuietly(l: T) {
        try {
            l.close()
        } catch (t: Throwable) {
            logger.e(TAG, "Error closing landmarker", t)
        }
    }

    companion object {
        private const val TAG = "LandmarkerHost"
        private const val CLOSE_WAIT_SECONDS = 5L
        private const val NANOS_PER_MS = 1_000_000L
        private const val NO_GENERATION = -1

        /** Youngest age at which a landmarker may be closed. */
        const val MIN_LANDMARKER_LIFETIME_MS = 1_000L
    }
}

// The task is short and bounded; abandoning it would let the pose thread read a frame
// the caller is about to close. The interrupt is passed on once the task is done.
private fun <R> awaitUninterruptibly(logger: Logger, future: Future<R?>): R? {
    var interrupted = false
    try {
        while (true) {
            try {
                return future.get()
            } catch (e: InterruptedException) {
                interrupted = true
                logger.w("LandmarkerHost", "Interrupted while waiting for a frame: ${e.message}")
            }
        }
    } finally {
        if (interrupted) Thread.currentThread().interrupt()
    }
}
