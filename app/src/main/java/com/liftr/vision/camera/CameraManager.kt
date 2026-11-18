package com.liftr.vision.camera

import android.content.Context
import android.hardware.camera2.CameraCharacteristics
import android.hardware.camera2.CameraManager as SystemCameraManager
import android.util.Size
import androidx.camera.core.*
import androidx.camera.lifecycle.ProcessCameraProvider
import androidx.camera.video.Recorder
import androidx.camera.video.VideoCapture
import androidx.camera.view.PreviewView
import androidx.core.content.ContextCompat
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import androidx.lifecycle.LifecycleOwner
import com.liftr.di.CameraExecutor
import com.liftr.util.Constants
import com.liftr.util.Constants.TAG_CAMERA
import dagger.hilt.android.qualifiers.ApplicationContext
import timber.log.Timber
import java.util.concurrent.ExecutorService
import javax.inject.Inject
import javax.inject.Singleton

/**
 * The set of CameraX use cases bound at once. CameraX supports at most 3
 * simultaneous use cases.
 */
enum class CameraMode {
    /** Preview + ImageAnalysis for real-time ML (default, calibration). */
    ANALYSIS_ONLY,

    /** Post-exercise mode: Preview + VideoCapture (no ML during recording). */
    RECORDING,

    /** Post-exercise mode with optional lite rep counter:
     *  Preview + VideoCapture + ImageAnalysis at low res/fps. */
    RECORDING_WITH_COUNTER
}

@Singleton
class CameraManager @Inject constructor(
    @ApplicationContext private val context: Context,
    @CameraExecutor private val cameraExecutor: ExecutorService,
    private val lensDistortionCorrector: LensDistortionCorrector
) {
    private var camera: Camera? = null
    private var imageAnalysis: ImageAnalysis? = null
    private var preview: Preview? = null
    private var cameraProvider: ProcessCameraProvider? = null
    private var videoCapture: VideoCapture<Recorder>? = null

    /**
     * Frame rate the current recording binding is known to run at: the
     * high-speed session's rate. Null for normal recording, where CameraX
     * only gets a requested target rate and the actual one is not reported.
     */
    private val _recordingFps = MutableStateFlow<Int?>(null)
    var recordingFps: Int?
        get() = _recordingFps.value
        private set(value) { _recordingFps.value = value }

    /** Same value as [recordingFps], observable: the UI warns when fast movements can't get high speed. */
    val recordingFpsFlow: StateFlow<Int?> = _recordingFps.asStateFlow()
    private var currentMode: CameraMode = CameraMode.ANALYSIS_ONLY

    @Volatile
    private var isInitializing = false

    /**
     * Incremented on every start and every stop. The `ProcessCameraProvider`
     * future resolves asynchronously, so a `stopCamera()` issued while a start
     * is still pending would otherwise be undone by the queued listener binding
     * the use cases anyway — leaving the camera live after the screen is gone.
     * The listener captures the generation it was scheduled with and aborts if
     * it no longer matches.
     *
     * Only touched from the main thread (both start paths and [stopCamera] are
     * main-thread entry points, and the listeners run on the main executor).
     */
    private var bindGeneration = 0

    private var frameCount = 0
    private var lastLogTime = System.currentTimeMillis()
    private var currentCameraSelector = CameraSelector.DEFAULT_BACK_CAMERA
    private var currentLifecycleOwner: LifecycleOwner? = null
    private var currentPreviewView: PreviewView? = null
    private var currentOnFrameAnalyzed: ((ImageProxy) -> Unit)? = null
    private var currentUseHighResolution: Boolean = false
    private var currentVideoRecordingManager: VideoRecordingManager? = null
    private var currentPreferHighSpeed: Boolean = false

    fun startCamera(
        lifecycleOwner: LifecycleOwner,
        previewView: PreviewView,
        onFrameAnalyzed: (ImageProxy) -> Unit,
        useFrontCamera: Boolean = false,
        useHighResolution: Boolean = false,  // For calibration, use higher resolution
        preferWideAngle: Boolean = false  // Try to use ultra-wide camera if available
    ) {
        currentCameraSelector = if (useFrontCamera) {
            CameraSelector.DEFAULT_FRONT_CAMERA
        } else {
            // For calibration, prefer ultra-wide camera if available (wider field of view)
            if (preferWideAngle) {
                try {
                    // Try to build a selector for ultra-wide camera
                    CameraSelector.Builder()
                        .requireLensFacing(CameraSelector.LENS_FACING_BACK)
                        .build()
                } catch (e: Exception) {
                    Timber.tag(TAG_CAMERA).w("Could not select ultra-wide camera, using default back camera")
                    CameraSelector.DEFAULT_BACK_CAMERA
                }
            } else {
                CameraSelector.DEFAULT_BACK_CAMERA
            }
        }
        currentLifecycleOwner = lifecycleOwner
        currentPreviewView = previewView
        currentOnFrameAnalyzed = onFrameAnalyzed
        currentUseHighResolution = useHighResolution
        Timber.tag(TAG_CAMERA).d(
            "startCamera() called - camera=$camera, isInitializing=$isInitializing, highRes=$useHighResolution"
        )

        // Prevent multiple camera bindings
        if (camera != null || isInitializing) {
            Timber.tag(TAG_CAMERA).w("Camera already started or initializing, skipping")
            Timber.w("Camera already started or initializing, skipping")
            return
        }

        isInitializing = true
        val bindToken = ++bindGeneration
        Timber.tag(TAG_CAMERA).i("Requesting camera provider instance...")
        val cameraProviderFuture = ProcessCameraProvider.getInstance(context)

        cameraProviderFuture.addListener({
            try {
                Timber.tag(TAG_CAMERA).d("Camera provider future listener triggered")
                if (bindToken != bindGeneration) {
                    Timber.tag(TAG_CAMERA).w("Camera was stopped while initializing, skipping bind")
                    Timber.w("Camera was stopped while initializing, skipping bind")
                    return@addListener
                }
                cameraProvider = cameraProviderFuture.get()
                Timber.tag(TAG_CAMERA).i("Camera provider obtained successfully")

                // Preview uses standard resolution for smooth display
                // ImageAnalysis uses high resolution for better pose detection (if requested)
                val previewWidth = Constants.CAMERA_TARGET_WIDTH
                val previewHeight = Constants.CAMERA_TARGET_HEIGHT
                val analysisWidth = if (useHighResolution) Constants.CAMERA_CALIBRATION_WIDTH else Constants.CAMERA_TARGET_WIDTH
                val analysisHeight = if (useHighResolution) Constants.CAMERA_CALIBRATION_HEIGHT else Constants.CAMERA_TARGET_HEIGHT

                // Get display rotation for proper image orientation
                val displayRotation = (context as? android.app.Activity)?.windowManager?.defaultDisplay?.rotation
                    ?: previewView.display?.rotation
                    ?: android.view.Surface.ROTATION_0

                Timber.tag(TAG_CAMERA).d("Display rotation: $displayRotation")

                // Preview use case - use 16:9 aspect ratio to match ImageAnalysis
                // This ensures both use the same crop and what user sees matches what's analyzed
                val previewUseCase = Preview.Builder()
                    .setTargetAspectRatio(androidx.camera.core.AspectRatio.RATIO_16_9)
                    .setTargetRotation(displayRotation)
                    .build()
                    .also {
                        it.setSurfaceProvider(previewView.surfaceProvider)
                    }
                preview = previewUseCase
                Timber.tag(TAG_CAMERA).d(
                    "Preview use case configured with 16:9 aspect ratio, rotation: $displayRotation"
                )

                // ImageAnalysis use case - use 16:9 to match preview
                // This ensures the analysis sees the same frame as the user
                // IMPORTANT: Set target rotation so CameraX can provide properly oriented images
                imageAnalysis = ImageAnalysis.Builder()
                    .setTargetAspectRatio(androidx.camera.core.AspectRatio.RATIO_16_9)
                    .setTargetRotation(displayRotation)
                    .setBackpressureStrategy(ImageAnalysis.STRATEGY_KEEP_ONLY_LATEST)
                    .setOutputImageFormat(ImageAnalysis.OUTPUT_IMAGE_FORMAT_RGBA_8888)
                    .build()
                    .also {
                        it.setAnalyzer(cameraExecutor) { imageProxy ->
                            frameCount++
                            val currentTime = System.currentTimeMillis()
                            // Log FPS and actual resolution every 30 frames
                            if (frameCount % 30 == 0) {
                                val elapsed = currentTime - lastLogTime
                                val fps = (30 * 1000f) / elapsed
                                Timber.tag(TAG_CAMERA).d(
                                    "Camera FPS: %.1f (frame #%d), actual resolution: %dx%d"
                                    .format(fps, frameCount, imageProxy.width, imageProxy.height)
                                )
                                lastLogTime = currentTime
                            }
                            onFrameAnalyzed(imageProxy)
                        }
                    }
                Timber.tag(TAG_CAMERA).d(
                    "ImageAnalysis use case configured: ${analysisWidth}x${analysisHeight} (RGBA_8888)"
                )

                // Use selected camera
                Timber.tag(TAG_CAMERA).d(
                    "Using ${if (currentCameraSelector == CameraSelector.DEFAULT_FRONT_CAMERA) "front" else "back"}"
                    + " camera"
                )

                // Unbind all and bind new use cases
                cameraProvider?.unbindAll()
                Timber.tag(TAG_CAMERA).d("Unbound all previous use cases")

                camera = cameraProvider?.bindToLifecycle(
                    lifecycleOwner,
                    currentCameraSelector,
                    previewUseCase,
                    imageAnalysis
                )

                isInitializing = false
                frameCount = 0
                lastLogTime = System.currentTimeMillis()

                // Log camera details and retrieve intrinsics for lens distortion correction
                camera?.let { cam ->
                    val cameraInfo = cam.cameraInfo
                    Timber.tag(TAG_CAMERA).i("✅ Camera started successfully")
                    Timber.tag(TAG_CAMERA).d("   Camera ID: ${cameraInfo.cameraSelector}")
                    Timber.tag(TAG_CAMERA).d("   Sensor rotation: ${cameraInfo.sensorRotationDegrees}")
                    try {
                        // Try to log zoom ratio if available (telephoto cameras typically have >1.0x zoom)
                        val zoomState = cameraInfo.zoomState.value
                        Timber.tag(TAG_CAMERA).d(
                            "   Zoom ratio: ${zoomState?.zoomRatio}, min: ${zoomState?.minZoomRatio}, " +
                            "max: ${zoomState?.maxZoomRatio}"
                        )
                    } catch (e: Exception) {
                        Timber.tag(TAG_CAMERA).d("   Could not read zoom state")
                    }

                    // Retrieve camera intrinsics for lens distortion correction
                    retrieveCameraIntrinsics(analysisWidth, analysisHeight)
                } ?: Timber.tag(TAG_CAMERA).w("Camera object is null after binding")
                Timber.d("✅ Camera started successfully")
            } catch (e: Exception) {
                isInitializing = false
                Timber.tag(TAG_CAMERA).e(e, "❌ Camera initialization failed")
                Timber.e(e, "Camera initialization failed")
            }
        }, ContextCompat.getMainExecutor(context))
    }

    /**
     * Updates the target rotation of the Preview and ImageAnalysis use cases.
     *
     * The Activity declares `configChanges="orientation|screenSize"`, so it is
     * not recreated on rotation and CameraX won't pick up the new display
     * rotation automatically. Call this from Compose whenever the device
     * orientation changes so that:
     *  - PreviewView renders the camera feed upright, and
     *  - `ImageProxy.imageInfo.rotationDegrees` matches the new upright frame
     *    (the PoseDetector rotates the bitmap using that value, so landmarks
     *    end up in the same coordinate space as the preview).
     *
     * @param displayRotation One of [android.view.Surface.ROTATION_0],
     *   [android.view.Surface.ROTATION_90], [android.view.Surface.ROTATION_180],
     *   [android.view.Surface.ROTATION_270].
     */
    fun updateTargetRotation(displayRotation: Int) {
        Timber.tag(TAG_CAMERA).d("updateTargetRotation($displayRotation)")
        preview?.targetRotation = displayRotation
        imageAnalysis?.targetRotation = displayRotation
        videoCapture?.targetRotation = displayRotation
    }

    fun switchCamera() {
        Timber.tag(TAG_CAMERA).d("switchCamera() called")
        val newCameraSelector = if (currentCameraSelector == CameraSelector.DEFAULT_BACK_CAMERA) {
            CameraSelector.DEFAULT_FRONT_CAMERA
        } else {
            CameraSelector.DEFAULT_BACK_CAMERA
        }

        // Restart camera with new selector, preserving the binding mode and
        // resolution setting. stopCamera() resets currentMode, so read it first.
        val mode = currentMode
        stopCamera()
        val recordingManager = currentVideoRecordingManager
        if (mode != CameraMode.ANALYSIS_ONLY && recordingManager != null) {
            val lifecycleOwner = currentLifecycleOwner ?: return
            val previewView = currentPreviewView ?: return
            val withRepCounter = mode == CameraMode.RECORDING_WITH_COUNTER
            startCameraForRecording(
                lifecycleOwner = lifecycleOwner,
                previewView = previewView,
                videoRecordingManager = recordingManager,
                withRepCounter = withRepCounter,
                onFrameAnalyzed = if (withRepCounter) currentOnFrameAnalyzed else null,
                useFrontCamera = newCameraSelector == CameraSelector.DEFAULT_FRONT_CAMERA,
                preferHighSpeed = currentPreferHighSpeed
            )
            return
        }
        currentLifecycleOwner?.let { lifecycleOwner ->
            currentPreviewView?.let { previewView ->
                currentOnFrameAnalyzed?.let { onFrameAnalyzed ->
                    startCamera(
                        lifecycleOwner = lifecycleOwner,
                        previewView = previewView,
                        onFrameAnalyzed = onFrameAnalyzed,
                        useFrontCamera = newCameraSelector == CameraSelector.DEFAULT_FRONT_CAMERA,
                        useHighResolution = currentUseHighResolution
                    )
                }
            }
        }
    }

    /**
     * Check if currently using front camera
     */
    fun isFrontCamera(): Boolean {
        return currentCameraSelector == CameraSelector.DEFAULT_FRONT_CAMERA
    }

    /**
     * Retrieve camera intrinsics for lens distortion correction.
     *
     * This method attempts to get device-specific camera calibration parameters
     * to correct for lens distortion (barrel/pincushion effects).
     */
    private fun retrieveCameraIntrinsics(imageWidth: Int, imageHeight: Int) {
        try {
            val systemCameraManager = context.getSystemService(Context.CAMERA_SERVICE) as? SystemCameraManager
            if (systemCameraManager == null) {
                Timber.tag(TAG_CAMERA).w("Could not get system camera manager for intrinsics")
                return
            }

            // Get the physical camera ID
            val cameraIdList = systemCameraManager.cameraIdList
            if (cameraIdList.isEmpty()) {
                Timber.tag(TAG_CAMERA).w("No camera IDs available")
                return
            }

            // Find the camera ID matching our current selector (front/back)
            val isFrontCamera = currentCameraSelector == CameraSelector.DEFAULT_FRONT_CAMERA
            val cameraId = cameraIdList.firstOrNull { id ->
                val characteristics = systemCameraManager.getCameraCharacteristics(id)
                val lensFacing = characteristics.get(CameraCharacteristics.LENS_FACING)
                lensFacing == if (isFrontCamera) {
                    CameraCharacteristics.LENS_FACING_FRONT
                } else {
                    CameraCharacteristics.LENS_FACING_BACK
                }
            }

            if (cameraId == null) {
                Timber.tag(TAG_CAMERA).w("Could not find matching camera ID")
                return
            }

            Timber.tag(TAG_CAMERA).d("Retrieving intrinsics for camera: $cameraId")

            // Clear previous intrinsics when camera changes
            lensDistortionCorrector.clearCache()

            // Retrieve intrinsics
            val intrinsics = lensDistortionCorrector.retrieveIntrinsics(
                systemCameraManager,
                cameraId,
                imageWidth,
                imageHeight
            )

            if (intrinsics != null) {
                Timber.tag(TAG_CAMERA).i("✅ Camera intrinsics loaded for lens distortion correction")
            } else {
                Timber.tag(TAG_CAMERA).i("ℹ️ Camera intrinsics not available, using empirical correction model")
            }
        } catch (e: Exception) {
            Timber.tag(TAG_CAMERA).w("Failed to retrieve camera intrinsics: ${e.message}")
        }
    }

    /**
     * Start camera in recording mode for post-exercise analysis (Feature 17).
     *
     * Binds Preview + VideoCapture, plus an optional low-res ImageAnalysis when
     * [withRepCounter] is true (for an approximate live rep counter). The plain
     * [startCamera] continues to drive ANALYSIS_ONLY mode (real-time, calibration).
     *
     * @param lifecycleOwner Lifecycle to bind the camera to
     * @param previewView Preview surface
     * @param videoRecordingManager Manager that creates the VideoCapture use case
     * @param withRepCounter If true, also bind ImageAnalysis at 320x240 throttled to ~5fps
     * @param onFrameAnalyzed Frame callback (only used if [withRepCounter] is true)
     * @param useFrontCamera Whether to use the front camera
     */
    @OptIn(androidx.camera.core.ExperimentalSessionConfig::class, androidx.camera.video.ExperimentalHighSpeedVideo::class)
    fun startCameraForRecording(
        lifecycleOwner: LifecycleOwner,
        previewView: PreviewView,
        videoRecordingManager: VideoRecordingManager,
        withRepCounter: Boolean = false,
        onFrameAnalyzed: ((ImageProxy) -> Unit)? = null,
        useFrontCamera: Boolean = false,
        preferHighSpeed: Boolean = false
    ) {
        currentMode = if (withRepCounter) CameraMode.RECORDING_WITH_COUNTER else CameraMode.RECORDING
        currentVideoRecordingManager = videoRecordingManager
        currentPreferHighSpeed = preferHighSpeed
        currentCameraSelector = if (useFrontCamera) {
            CameraSelector.DEFAULT_FRONT_CAMERA
        } else {
            CameraSelector.DEFAULT_BACK_CAMERA
        }
        currentLifecycleOwner = lifecycleOwner
        currentPreviewView = previewView
        currentOnFrameAnalyzed = onFrameAnalyzed

        if (camera != null || isInitializing) {
            Timber.tag(TAG_CAMERA).w("Camera already started or initializing, skipping (recording mode)")
            return
        }
        isInitializing = true
        val bindToken = ++bindGeneration
        recordingFps = null

        val cameraProviderFuture = ProcessCameraProvider.getInstance(context)
        cameraProviderFuture.addListener({
            try {
                if (bindToken != bindGeneration) {
                    Timber.tag(TAG_CAMERA).w("Camera was stopped while initializing, skipping bind (recording mode)")
                    return@addListener
                }
                cameraProvider = cameraProviderFuture.get()

                val displayRotation = (context as? android.app.Activity)?.windowManager?.defaultDisplay?.rotation
                    ?: previewView.display?.rotation
                    ?: android.view.Surface.ROTATION_0

                val previewUseCase = Preview.Builder()
                    .setTargetAspectRatio(androidx.camera.core.AspectRatio.RATIO_16_9)
                    .setTargetRotation(displayRotation)
                    .build()
                    .also { it.setSurfaceProvider(previewView.surfaceProvider) }
                preview = previewUseCase

                val cameraInfo = cameraProvider?.availableCameraInfos
                    ?.let { currentCameraSelector.filter(it).firstOrNull() }

                // Fast movements: try a high-speed (120/240 fps) session first.
                // It binds preview + video only, so not with the rep counter.
                if (preferHighSpeed && !withRepCounter && cameraInfo != null) {
                    runCatching {
                        videoRecordingManager.createHighSpeedSession(cameraInfo, previewUseCase)?.let { session ->
                            cameraProvider?.unbindAll()
                            camera = cameraProvider?.bindToLifecycle(lifecycleOwner, currentCameraSelector, session.config)
                            videoCapture = session.videoCapture
                            recordingFps = session.fps
                        }
                    }.onFailure { e ->
                        Timber.tag(TAG_CAMERA).w(e, "High-speed session failed, using normal recording")
                        camera = null
                        videoCapture = null
                        recordingFps = null
                    }
                }
                if (camera != null) {
                    isInitializing = false
                    frameCount = 0
                    lastLogTime = System.currentTimeMillis()
                    Timber.tag(TAG_CAMERA).i("✅ Camera started in ${currentMode.name} mode (high speed)")
                    retrieveCameraIntrinsics(Constants.CAMERA_CALIBRATION_WIDTH, Constants.CAMERA_CALIBRATION_HEIGHT)
                    return@addListener
                }

                val newVideoCapture = videoRecordingManager.createVideoCaptureUseCase(cameraInfo)
                videoCapture = newVideoCapture

                val useCases = mutableListOf<UseCase>(previewUseCase, newVideoCapture)

                if (withRepCounter && onFrameAnalyzed != null) {
                    val repCounterAnalysis = ImageAnalysis.Builder()
                        .setTargetResolution(Size(320, 240))
                        .setTargetRotation(displayRotation)
                        .setBackpressureStrategy(ImageAnalysis.STRATEGY_KEEP_ONLY_LATEST)
                        .setOutputImageFormat(ImageAnalysis.OUTPUT_IMAGE_FORMAT_RGBA_8888)
                        .build()
                        .also { analysis ->
                            var lastRepCounterFrame = 0L
                            analysis.setAnalyzer(cameraExecutor) { imageProxy ->
                                val now = System.currentTimeMillis()
                                // Throttle to ~5 FPS (200ms interval) so video capture keeps priority.
                                if (now - lastRepCounterFrame >= 200L) {
                                    lastRepCounterFrame = now
                                    onFrameAnalyzed(imageProxy)
                                } else {
                                    imageProxy.close()
                                }
                            }
                        }
                    imageAnalysis = repCounterAnalysis
                    useCases.add(repCounterAnalysis)
                }

                cameraProvider?.unbindAll()
                camera = cameraProvider?.bindToLifecycle(
                    lifecycleOwner,
                    currentCameraSelector,
                    *useCases.toTypedArray()
                )

                isInitializing = false
                frameCount = 0
                lastLogTime = System.currentTimeMillis()

                camera?.let {
                    Timber.tag(TAG_CAMERA).i("✅ Camera started in ${currentMode.name} mode")
                    retrieveCameraIntrinsics(
                        if (withRepCounter) 320 else Constants.CAMERA_CALIBRATION_WIDTH,
                        if (withRepCounter) 240 else Constants.CAMERA_CALIBRATION_HEIGHT
                    )
                } ?: Timber.tag(TAG_CAMERA).w("Camera object null after binding (recording mode)")
            } catch (e: Exception) {
                isInitializing = false
                Timber.tag(TAG_CAMERA).e(e, "❌ Camera initialization failed in recording mode")
                Timber.e(e, "Camera initialization failed in recording mode")
            }
        }, ContextCompat.getMainExecutor(context))
    }

    /** Get the VideoCapture use case for starting/stopping recordings. */
    fun getVideoCapture(): VideoCapture<Recorder>? = videoCapture

    /** True when a VideoCapture is bound and the camera can record video. */
    fun isReadyForRecording(): Boolean = videoCapture != null

    /**
     * Ensure the camera is bound in a recording mode (Preview + VideoCapture).
     *
     * Navigation/timing races can occasionally leave the shared camera bound in
     * ANALYSIS_ONLY mode, so [getVideoCapture] returns null and post-exercise
     * recording can't start. This self-heals by forcing a rebind into recording
     * mode using the cached lifecycle owner and preview view.
     *
     * Binding is asynchronous — callers should poll [isReadyForRecording] /
     * [getVideoCapture] after invoking this.
     *
     * @return true if a rebind was initiated (or already ready); false if it
     *   couldn't be attempted because no preview/lifecycle has been bound yet.
     */
    fun ensureRecordingBinding(
        videoRecordingManager: VideoRecordingManager,
        withRepCounter: Boolean
    ): Boolean {
        if (videoCapture != null) return true
        val owner = currentLifecycleOwner
        val view = currentPreviewView
        if (owner == null || view == null) {
            Timber.tag(TAG_CAMERA).w("Cannot rebind for recording: no cached lifecycle/preview view")
            return false
        }
        Timber.tag(TAG_CAMERA).i("VideoCapture missing — rebinding camera into recording mode (self-heal)")
        stopCamera()
        startCameraForRecording(
            lifecycleOwner = owner,
            previewView = view,
            videoRecordingManager = videoRecordingManager,
            withRepCounter = withRepCounter,
            onFrameAnalyzed = if (withRepCounter) currentOnFrameAnalyzed else null,
            useFrontCamera = currentCameraSelector == CameraSelector.DEFAULT_FRONT_CAMERA,
            preferHighSpeed = currentPreferHighSpeed
        )
        return true
    }

    fun stopCamera() {
        try {
            Timber.tag(TAG_CAMERA).d("stopCamera() called - camera=$camera, isInitializing=$isInitializing")

            // Only stop if camera is actually running
            if (camera == null && !isInitializing) {
                Timber.tag(TAG_CAMERA).d("Camera not running, skipping stop")
                Timber.d("Camera not running, skipping stop")
                return
            }

            isInitializing = false
            // Invalidate any provider-future listener still queued from a start
            // that hasn't resolved yet, so it can't bind after we tear down.
            bindGeneration++
            imageAnalysis?.clearAnalyzer()
            Timber.tag(TAG_CAMERA).d("Cleared image analyzer")

            cameraProvider?.unbindAll()
            Timber.tag(TAG_CAMERA).d("Unbound all camera use cases")

            camera = null
            imageAnalysis = null
            preview = null
            videoCapture = null
            recordingFps = null
            currentMode = CameraMode.ANALYSIS_ONLY

            // Clear lens distortion intrinsics cache
            lensDistortionCorrector.clearCache()

            Timber.tag(TAG_CAMERA).i("✅ Camera stopped (total frames processed: $frameCount)")
            Timber.d("✅ Camera stopped")
        } catch (e: Exception) {
            Timber.tag(TAG_CAMERA).e(e, "❌ Error stopping camera")
            Timber.e(e, "Error stopping camera")
        }
    }
}
