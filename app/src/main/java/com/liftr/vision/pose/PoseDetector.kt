package com.liftr.vision.pose

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Matrix
import androidx.camera.core.ImageProxy
import com.google.mediapipe.framework.image.BitmapImageBuilder
import com.google.mediapipe.tasks.core.BaseOptions
import com.google.mediapipe.tasks.core.Delegate
import com.google.mediapipe.tasks.vision.core.RunningMode
import com.google.mediapipe.tasks.vision.poselandmarker.PoseLandmarker
import com.google.mediapipe.tasks.vision.poselandmarker.PoseLandmarkerResult
import com.liftr.BuildConfig
import com.liftr.domain.logging.Logger
import com.liftr.domain.model.PoseKeypoint
import com.liftr.domain.model.PoseResult
import com.liftr.domain.vision.IPoseDetector
import com.liftr.util.Constants
import com.liftr.vision.calculator.LandmarkOneEuroFilter
import com.liftr.vision.camera.LensDistortionCorrector
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.flow.StateFlow
import java.nio.ByteBuffer
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicReference
import javax.inject.Inject
import javax.inject.Singleton

@Singleton
class PoseDetector @Inject constructor(
    @ApplicationContext private val context: Context,
    private val logger: Logger,
    private val lensDistortionCorrector: LensDistortionCorrector,
    private val landmarkFilter: LandmarkOneEuroFilter
) : IPoseDetector {
    companion object {
        private const val TAG = "PoseDetector"
    }
    /**
     * Cached already-filtered PoseResult with its associated dimensions.
     * Filtering happens once per MediaPipe callback so the OneEuro filter never
     * re-smooths stale landmarks when we return the cached value on skipped frames.
     */
    private data class CachedResult(
        val poseResult: PoseResult?,
        val width: Int,
        val height: Int
    )

    // Every landmarker create, use and close runs on the host's own single thread
    // (never the main thread, never the camera analyzer thread). The landmarker is
    // created lazily by the first frame: until it is ready frames get no pose, and if
    // it cannot be created (GPU and CPU, e.g. a missing native library on an x86_64
    // emulator) `availability` turns false and the UI explains instead of crashing.
    private val host = LandmarkerHost(
        executor = Executors.newSingleThreadExecutor { Thread(it, "liftr-pose-landmarker") },
        logger = logger,
        initialModel = Constants.POSE_MODEL_WORKOUT,
        create = ::createLandmarker
    )

    // Used only on the pose thread, inside host.run.
    private val frameConverter = RgbaFrameConverter(logger)

    // Thread-safe: accessed from MediaPipe callback thread and camera processing thread (BUG-A fix)
    private val cachedResult = AtomicReference<CachedResult?>(null)
    @Volatile private var lastProcessedTimestamp = 0L
    @Volatile private var isProcessing = false
    private val minFrameIntervalMs = 66L // ~15 FPS max - more aggressive for buffer management

    @Volatile private var detectionCount = 0
    @Volatile private var skippedFrames = 0

    /**
     * Creates a landmarker for [modelPath], GPU first, CPU as the fallback. Runs on the
     * host's thread, after the previous landmarker was closed. Returns null when neither
     * delegate works.
     *
     * @param modelPath Path to a MediaPipe model file (use Constants.POSE_MODEL_*):
     *   POSE_MODEL_FULL for real-time workouts, POSE_MODEL_HEAVY for calibration.
     */
    // Catches Throwable: a missing native library surfaces as an UnsatisfiedLinkError.
    @Suppress("TooGenericExceptionCaught")
    private fun createLandmarker(modelPath: String, generation: Int): PoseLandmarker? {
        // Old filter state would have stale dt after the gap, and a frame in flight
        // on the closed landmarker never reports back.
        landmarkFilter.reset()
        cachedResult.set(null)
        isProcessing = false
        for (delegate in listOf(Delegate.GPU, Delegate.CPU)) {
            try {
                val options = landmarkerOptions(modelPath, delegate, generation)
                val landmarker = PoseLandmarker.createFromOptions(context, options)
                logger.i(TAG, "PoseLandmarker initialized with ${delegate.name} delegate, model: $modelPath")
                return landmarker
            } catch (t: Throwable) {
                logger.w(TAG, "PoseLandmarker failed with ${delegate.name} delegate: ${t.message}")
            }
        }
        logger.e(TAG, "Failed to initialize PoseLandmarker; pose detection disabled")
        return null
    }

    private fun landmarkerOptions(
        modelPath: String,
        delegate: Delegate,
        generation: Int
    ): PoseLandmarker.PoseLandmarkerOptions {
        val baseOptions = BaseOptions.builder()
            .setModelAssetPath(modelPath)
            .setDelegate(delegate)
            .build()
        return PoseLandmarker.PoseLandmarkerOptions.builder()
            .setBaseOptions(baseOptions)
            .setRunningMode(RunningMode.LIVE_STREAM)
            .setNumPoses(1)
            .setMinPoseDetectionConfidence(Constants.POSE_MIN_DETECTION_CONFIDENCE)
            .setMinPosePresenceConfidence(Constants.POSE_MIN_PRESENCE_CONFIDENCE)
            .setMinTrackingConfidence(Constants.POSE_MIN_TRACKING_CONFIDENCE)
            .setResultListener { result, input ->
                // A result of a landmarker that is closed or replaced must not reach the
                // next one's filter and cache.
                if (!host.isCurrent(generation)) return@setResultListener
                detectionCount++
                // Dimensions come from the image this result was actually
                // produced from. Reading them from the shared cache instead
                // raced the camera thread, which could already have queued a
                // differently-rotated frame with width/height swapped.
                val w = input.width
                val h = input.height
                val filtered = if (w > 0 && h > 0) {
                    buildFilteredPoseResult(result, result.timestampMs(), w, h)
                } else null
                cachedResult.set(CachedResult(filtered, w, h))
                isProcessing = false
                if (BuildConfig.DEBUG && detectionCount % 30 == 0) {
                    logger.d(TAG, "Pose detections: $detectionCount, skipped frames: $skippedFrames")
                }
            }
            .setErrorListener { error ->
                logger.e(TAG, "PoseDetector callback error: ${error.message}")
                if (host.isCurrent(generation)) isProcessing = false
            }
            .build()
    }

    override fun isAvailable(): Boolean = availability.value

    override val availability: StateFlow<Boolean> get() = host.available

    override fun detectPose(frame: com.liftr.domain.model.CameraFrame): PoseResult? {
        return frame.data.process(object : com.liftr.domain.model.FrameProcessor<PoseResult?> {
            override fun process(data: Any): PoseResult? {
                val imageProxy = data as ImageProxy
                // Null while the landmarker is being created or switched: the frame is skipped.
                return host.run { landmarker -> processImageProxy(landmarker, imageProxy, frame.timestamp) }
            }
        })
    }

    /**
     * Internal method to process ImageProxy frame data, on the host's thread.
     * This keeps the Android-specific logic isolated. The caller closes the ImageProxy,
     * whatever this returns: a skipped frame is closed like any other.
     */
    private fun processImageProxy(landmarker: PoseLandmarker, imageProxy: ImageProxy, timestamp: Long): PoseResult? {
        // Skip frame if we're still processing or too soon since last frame
        val skip = isProcessing || timestamp - lastProcessedTimestamp < minFrameIntervalMs
        if (!skip) {
            // A failed conversion skips the frame (null)
            val bitmap = frameConverter.convert(imageProxy) ?: return null
            detectAsync(landmarker, bitmap, imageProxy.imageInfo.rotationDegrees, timestamp)
        } else {
            skippedFrames++
        }
        // Latest cached (already-filtered) result, stamped with current frame time.
        return cachedResult.get()?.poseResult?.copy(timestamp = timestamp, timestampUs = timestamp * 1000)
    }

    /**
     * Rotates [originalBitmap] upright and hands it to the landmarker (async, the result comes
     * via the listener). Recycles [originalBitmap] and the rotated copy: both are created
     * here for this frame only, and MediaPipe copies the pixels inside detectAsync.
     */
    @Suppress("TooGenericExceptionCaught") // the native call can fail in many ways: skip this frame
    private fun detectAsync(landmarker: PoseLandmarker, originalBitmap: Bitmap, rotationDegrees: Int, timestamp: Long) {
        var rotatedBitmap: Bitmap? = null
        try {
            // Mark as processing and update timestamp
            isProcessing = true
            lastProcessedTimestamp = timestamp

            // Rotate bitmap to upright orientation for MediaPipe
            // MediaPipe expects upright images (person's head at top)
            rotatedBitmap = rotateBitmap(originalBitmap, rotationDegrees.toFloat(), logger)

            if (BuildConfig.DEBUG && detectionCount % 90 == 0) {
                logger.d(TAG, "Image rotation: ${rotationDegrees}°, " +
                        "Original: ${originalBitmap.width}x${originalBitmap.height}, " +
                        "Rotated: ${rotatedBitmap.width}x${rotatedBitmap.height}")
            }

            // The result listener is the sole writer of cachedResult; it reads
            // the frame's dimensions from the MPImage it was handed. Writing the
            // dimensions from here as well was a read-modify-write on the same
            // AtomicReference from a second thread, which lost freshly filtered
            // poses whenever a callback landed between this get() and set().
            landmarker.detectAsync(BitmapImageBuilder(rotatedBitmap).build(), timestamp)
        } catch (e: Exception) {
            logger.e(TAG, "Pose detection failed", e)
            isProcessing = false
            // No frozen skeleton: a detector that keeps failing yields no pose, not the last good one.
            cachedResult.set(null)
        } finally {
            // If no rotation, rotatedBitmap is the original bitmap itself
            if (rotatedBitmap != null && rotatedBitmap !== originalBitmap) {
                rotatedBitmap.recycle()
            }
            originalBitmap.recycle()
        }
    }

    /**
     * Convert raw MediaPipe landmarks to a PoseResult, applying lens distortion
     * correction followed by a OneEuro filter to reduce jitter (especially under
     * self-occlusion like the bottom of a squat). Called once per fresh detection.
     */
    private fun buildFilteredPoseResult(
        landmarkerResult: PoseLandmarkerResult,
        timestamp: Long,
        imageWidth: Int,
        imageHeight: Int
    ): PoseResult? {
        if (landmarkerResult.landmarks().isEmpty()) return null

        val landmarks = landmarkerResult.landmarks()[0].map { landmark ->
            PoseKeypoint(
                x = landmark.x(),
                y = landmark.y(),
                z = landmark.z(),
                visibility = landmark.visibility().orElse(0f)
            )
        }

        val correctedLandmarks = lensDistortionCorrector.correctLandmarks(
            landmarks,
            imageWidth,
            imageHeight
        )
        val smoothedLandmarks = landmarkFilter.apply(correctedLandmarks, timestamp)

        val isPortrait = imageHeight > imageWidth

        return PoseResult(smoothedLandmarks, timestamp, imageWidth, imageHeight, isPortrait)
    }

    /**
     * Request a different pose detection model (fast for workouts, accurate for calibration).
     *
     * Only records the request, so it is safe from any thread (the calibration screens call
     * it on the main thread). The old landmarker is closed at once on the landmarker thread
     * (once it is old enough), so nothing stays alive when no frames follow; the new one is
     * created by the next frame.
     *
     * @param modelPath Path to the model file (use Constants.POSE_MODEL_*)
     */
    override fun switchModel(modelPath: String) {
        if (modelPath == host.currentModel) {
            logger.d(TAG, "Already using model: $modelPath")
            return
        }
        logger.i(TAG, "Model switch requested: ${host.currentModel} → $modelPath")
        host.requestModel(modelPath)
    }

    /**
     * Get the model in use, or the one the next frame will switch to.
     */
    override fun getCurrentModel(): String = host.currentModel

    /** Blocks until the landmarker is closed (see [LandmarkerHost.close]): never call it on the main thread. */
    override fun close() {
        isProcessing = false
        host.close()
        cachedResult.set(null)
        logger.d(TAG, "PoseDetector closed")
    }
}

/**
 * Rotate a bitmap by the specified angle.
 *
 * This is critical for portrait mode where the camera sensor provides
 * landscape images that need to be rotated 90° for MediaPipe to detect
 * upright poses correctly.
 *
 * @param angle Rotation angle in degrees (typically 0°, 90°, 180°, or 270°)
 * @return Rotated bitmap (the same instance if angle is 0 or the rotation is rejected)
 */
private fun rotateBitmap(source: Bitmap, angle: Float, logger: Logger): Bitmap {
    if (angle == 0f) return source

    val matrix = Matrix()
    matrix.postRotate(angle)

    return try {
        Bitmap.createBitmap(source, 0, 0, source.width, source.height, matrix, true)
    } catch (e: IllegalArgumentException) {
        // createBitmap rejects a bad source or size; an OutOfMemoryError is not caught on purpose.
        logger.e("PoseDetector", "Failed to rotate bitmap by $angle degrees", e)
        source
    }
}

