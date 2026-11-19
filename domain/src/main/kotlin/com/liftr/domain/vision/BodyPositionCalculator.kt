package com.liftr.domain.vision

import com.liftr.domain.calculator.CoordinateCalculator
import com.liftr.domain.logging.Logger
import com.liftr.domain.model.AnthropometricData
import com.liftr.domain.model.BodyPartPositions
import com.liftr.domain.model.CalibrationData
import com.liftr.domain.model.CalibrationQuality
import com.liftr.domain.model.PoseKeypoint
import com.liftr.domain.model.PoseResult
import kotlin.math.abs
import kotlin.math.hypot

/**
 * Body part positions and the pixel-to-meter scale, from pose landmarks alone.
 * Pure Kotlin so the app and the replay tests run the same math.
 *
 * Frames are upright (larger y = lower): a pose with the ankles above the head
 * is a broken detection, not a flipped camera, so y is never inverted.
 *
 * The scale is locked per set ([resetScale]) to the person's tallest recent
 * pixel height, so it does not shrink while they squat and inflate every distance.
 * A lifter lying down (bench) is measured along the body instead, see [isLyingDown].
 */
open class BodyPositionCalculator(
    private val logger: Logger
) : IPositionCalculator {

    /** Result of pixels-per-meter calibration with quality indicator. */
    data class CalibrationResult(
        val pixelsPerMeter: Float,
        val quality: CalibrationQuality
    )

    /**
     * Last pixels-per-meter value that passed validation, used when a frame
     * produces a degenerate one. Seeded with the same default the no-calibration
     * path returns.
     */
    @Volatile
    private var lastGoodPixelsPerMeter = DEFAULT_PIXELS_PER_METER

    /** The set's scale, null until enough frames measured it. */
    private var lockedScale: Float? = null

    /** The latest per-frame measurements, for the median. */
    private val recentScales = ArrayDeque<Float>()

    /** Median measurements (time in µs, px/m) of the last [STANDING_MEMORY_US], for the tallest span. */
    private val recentPeaks = ArrayDeque<Pair<Long, Float>>()

    /** The whole set's scale, when it was measured up front; beats [lockedScale]. */
    private var standingScale: Float? = null

    override fun newSession(): IPositionCalculator = BodyPositionCalculator(logger)

    @Synchronized
    override fun lockScaleToStanding(poses: List<PoseResult>, calibrationData: CalibrationData?) {
        val samples = poses.filter { PoseSanity.isPlausible(it) }.mapNotNull { pose ->
            calculatePixelsPerMeter(pose, calibrationData)
                .takeIf { it.quality == CalibrationQuality.OPTIMAL }
                ?.let { StandingScale.Sample(pose.timestampUs, it.pixelsPerMeter) }
        }
        val estimate = StandingScale.estimate(samples)
        standingScale = estimate?.pixelsPerMeter
        if (estimate != null) {
            logger.i(TAG, "Scale held for the set: ${estimate.pixelsPerMeter} px/m, from ${estimate.frames} standing frames")
        } else {
            logger.w(TAG, "No still standing frames, the scale follows the frames")
        }
    }

    @Synchronized
    override fun lockedScale(): Float? = standingScale ?: lockedScale

    @Synchronized
    override fun resetScale() {
        standingScale = null
        lockedScale = null
        recentScales.clear()
        recentPeaks.clear()
    }

    /**
     * Y positions of the body parts (larger Y = lower), averaging left and right
     * where both are visible; X values in image-height units.
     *
     * @return null if none of hips, shoulders, head or knees is visible
     */
    override fun getBodyPartPositions(poseResult: PoseResult): BodyPartPositions? {
        val landmarks = poseResult.landmarks

        fun pair(left: Int, right: Int, axis: (PoseKeypoint) -> Float): Float? =
            visible(landmarks, left, right).takeIf { it.isNotEmpty() }?.map(axis)?.average()?.toFloat()
        fun y(left: Int, right: Int) = pair(left, right) { it.y }
        fun x(left: Int, right: Int) = pair(left, right) { it.x }?.times(poseResult.aspectScaleX)

        val hipsY = y(PoseResult.LEFT_HIP, PoseResult.RIGHT_HIP)
        val shouldersY = y(PoseResult.LEFT_SHOULDER, PoseResult.RIGHT_SHOULDER)
        val headY = visible(landmarks, *HEAD).takeIf { it.isNotEmpty() }
            ?.map { it.y }?.average()?.toFloat()
        val kneesY = y(PoseResult.LEFT_KNEE, PoseResult.RIGHT_KNEE)

        if (hipsY == null && shouldersY == null && headY == null && kneesY == null) return null
        // X values go out in image-height units so they share Y's unit
        // (see PoseResult.aspectScaleX); consumers combine them with Y in
        // angles and convert them to meters with the Y-derived scale.
        return BodyPartPositions(
            hipsY = hipsY,
            shouldersY = shouldersY,
            headY = headY,
            kneesY = kneesY,
            hipsX = x(PoseResult.LEFT_HIP, PoseResult.RIGHT_HIP),
            kneesX = x(PoseResult.LEFT_KNEE, PoseResult.RIGHT_KNEE),
            wristsY = y(PoseResult.LEFT_WRIST, PoseResult.RIGHT_WRIST),
            wristsX = x(PoseResult.LEFT_WRIST, PoseResult.RIGHT_WRIST),
            elbowsY = y(PoseResult.LEFT_ELBOW, PoseResult.RIGHT_ELBOW),
            elbowsX = x(PoseResult.LEFT_ELBOW, PoseResult.RIGHT_ELBOW),
            anklesY = y(PoseResult.LEFT_ANKLE, PoseResult.RIGHT_ANKLE),
            anklesX = x(PoseResult.LEFT_ANKLE, PoseResult.RIGHT_ANKLE),
            shouldersX = x(PoseResult.LEFT_SHOULDER, PoseResult.RIGHT_SHOULDER)
        )
    }

    /**
     * Converts normalized y to meters: scaled to pixels by the image height,
     * then divided by the set's locked pixels-per-meter scale.
     */
    override fun pixelsToMeters(
        pixelValue: Float,
        poseResult: PoseResult,
        calibrationData: CalibrationData?
    ): Float = pixelValue * poseResult.imageHeight / lockedPixelsPerMeter(poseResult, calibrationData)

    /**
     * The set's scale after offering it this frame's measurement: the tallest
     * span (largest px/m) seen in the last [STANDING_MEMORY_US]. Squatting only
     * shortens the span, so it never changes the scale, while walking to or
     * away from the camera before the set is forgotten. Only plausible poses
     * measure, and a measurement is the median of the last [SCALE_MEDIAN_WINDOW],
     * so one stray frame cannot set the scale.
     */
    @Synchronized
    fun lockedPixelsPerMeter(poseResult: PoseResult, calibrationData: CalibrationData?): Float {
        standingScale?.let { return it }
        val measured = calculatePixelsPerMeter(poseResult, calibrationData)
        val measures = measured.quality == CalibrationQuality.OPTIMAL || measured.quality == CalibrationQuality.ESTIMATED
        // The upright stacking check would reject a lying lifter (arched back,
        // feet up), whose segment-length measurement is sound.
        val plausible = isLyingDown(poseResult) || PoseSanity.isPlausible(poseResult)
        if (!measures || !plausible) return lockedScale ?: measured.pixelsPerMeter

        recentScales.addLast(measured.pixelsPerMeter)
        if (recentScales.size > SCALE_MEDIAN_WINDOW) recentScales.removeFirst()
        if (recentScales.size < SCALE_MEDIAN_WINDOW) return lockedScale ?: measured.pixelsPerMeter
        val ppm = recentScales.sorted()[SCALE_MEDIAN_WINDOW / 2]

        val nowUs = poseResult.timestampUs
        recentPeaks.addLast(nowUs to ppm)
        while (recentPeaks.first().first < nowUs - STANDING_MEMORY_US) recentPeaks.removeFirst()
        return recentPeaks.maxOf { it.second }.also { lockedScale = it }
    }

    override fun getCalibrationQuality(
        poseResult: PoseResult,
        calibrationData: CalibrationData?
    ): CalibrationQuality = calculatePixelsPerMeter(poseResult, calibrationData).quality

    /**
     * Pixels per meter from the detected person height, rejecting degenerate
     * values: every strategy divides a detected pixel height by the user's
     * height, and both can be zero. The resulting 0 / Infinity / NaN would
     * propagate through pixelsToMeters into the smoothing filters, where a
     * single NaN sticks and silently kills rep counting for the rest of the set.
     */
    fun calculatePixelsPerMeter(
        poseResult: PoseResult,
        calibrationData: CalibrationData?
    ): CalibrationResult {
        val result = calculatePixelsPerMeterUnchecked(poseResult, calibrationData)
        val ppm = result.pixelsPerMeter
        if (!ppm.isFinite() || ppm < MIN_PIXELS_PER_METER) {
            logger.w(TAG, "Rejecting implausible pixelsPerMeter=$ppm, using last known good")
            return CalibrationResult(lastGoodPixelsPerMeter, CalibrationQuality.FALLBACK)
        }
        lastGoodPixelsPerMeter = ppm
        return result
    }

    /**
     * Hierarchical fallback, after the lying-body measurement:
     * 1. Full body (head to ankles) - most accurate
     * 2. Torso (head to hips) - anthropometric ratio
     * 3. Legs (hips to ankles) - anthropometric ratio
     * 4. Stored calibration value
     */
    private fun calculatePixelsPerMeterUnchecked(
        poseResult: PoseResult,
        calibrationData: CalibrationData?
    ): CalibrationResult {
        val landmarks = poseResult.landmarks
        val head = visible(landmarks, *HEAD)
        val hips = visible(landmarks, PoseResult.LEFT_HIP, PoseResult.RIGHT_HIP)
        val ankles = visible(landmarks, PoseResult.LEFT_ANKLE, PoseResult.RIGHT_ANKLE)

        if (calibrationData == null) {
            logger.e(TAG, "No calibration data available")
            return CalibrationResult(DEFAULT_PIXELS_PER_METER, CalibrationQuality.NONE)
        }

        // Lying lifter (bench press): the body runs across the frame, so the
        // vertical spans below measure only the drop from bench to floor, a
        // fraction of the body that also wobbles with every landmark jitter.
        lyingBodyCalibration(poseResult, calibrationData)?.let { return it }

        // A bottom above the top (a broken pose) gives a negative span, rejected as implausible.
        fun span(top: List<PoseKeypoint>, bottom: List<PoseKeypoint>): Float =
            (bottom.map { it.y }.average() - top.map { it.y }.average()).toFloat() * poseResult.imageHeight

        if (head.isNotEmpty() && ankles.isNotEmpty()) {
            return CalibrationResult(
                span(head, ankles) / HEAD_TO_ANKLE_SHARE_OF_HEIGHT / calibrationData.userHeight, CalibrationQuality.OPTIMAL
            )
        }
        if (head.isNotEmpty() && hips.isNotEmpty()) {
            return CalibrationResult(
                span(head, hips) / headToHipShare(calibrationData) / calibrationData.userHeight, CalibrationQuality.ESTIMATED
            )
        }
        if (hips.isNotEmpty() && ankles.isNotEmpty()) {
            return CalibrationResult(
                span(hips, ankles) / hipToAnkleShare(calibrationData) / calibrationData.userHeight, CalibrationQuality.ESTIMATED
            )
        }
        return CalibrationResult(calibrationData.pixelsPerMeter, CalibrationQuality.FALLBACK)
    }

    /**
     * Scale for a lifter lying down, or null when the body is not horizontal.
     *
     * Body length is the pixel path head → hips → knees → ankles, which matches
     * the head-to-ankle span of a standing body however the knees are bent.
     * Without knees and ankles it falls back to the torso share of height.
     */
    private fun lyingBodyCalibration(poseResult: PoseResult, calibrationData: CalibrationData): CalibrationResult? {
        if (!isLyingDown(poseResult)) return null
        val landmarks = poseResult.landmarks
        val head = centre(landmarks, *HEAD) ?: return null
        val hips = centre(landmarks, PoseResult.LEFT_HIP, PoseResult.RIGHT_HIP) ?: return null
        val knees = centre(landmarks, PoseResult.LEFT_KNEE, PoseResult.RIGHT_KNEE)
        val ankles = centre(landmarks, PoseResult.LEFT_ANKLE, PoseResult.RIGHT_ANKLE)

        val torso = distancePx(head, hips, poseResult)
        return if (knees != null && ankles != null) {
            val body = torso + distancePx(hips, knees, poseResult) + distancePx(knees, ankles, poseResult)
            CalibrationResult(body / HEAD_TO_ANKLE_SHARE_OF_HEIGHT / calibrationData.userHeight, CalibrationQuality.OPTIMAL)
        } else {
            CalibrationResult(torso / headToHipShare(calibrationData) / calibrationData.userHeight, CalibrationQuality.ESTIMATED)
        }
    }

    /**
     * True when the torso (head to hips) lies within 30° of horizontal. The
     * margin keeps a squat's forward lean, which rarely gets that flat, on the
     * upright scale.
     */
    fun isLyingDown(poseResult: PoseResult): Boolean {
        val head = centre(poseResult.landmarks, *HEAD) ?: return false
        val hips = centre(poseResult.landmarks, PoseResult.LEFT_HIP, PoseResult.RIGHT_HIP) ?: return false
        val dx = abs(head.first - hips.first) * poseResult.imageWidth
        val dy = abs(head.second - hips.second) * poseResult.imageHeight
        return dx > 0f && dy < dx * LYING_MAX_TILT_TAN
    }

    private fun centre(landmarks: List<PoseKeypoint>, vararg ids: Int): Pair<Float, Float>? =
        visible(landmarks, *ids).takeIf { it.isNotEmpty() }
            ?.let { pts -> pts.map { it.x }.average().toFloat() to pts.map { it.y }.average().toFloat() }

    private fun distancePx(a: Pair<Float, Float>, b: Pair<Float, Float>, poseResult: PoseResult): Float =
        hypot((a.first - b.first) * poseResult.imageWidth, (a.second - b.second) * poseResult.imageHeight)

    /** The body capture, unless it failed and holds the average ratios. */
    private fun capture(calibrationData: CalibrationData): AnthropometricData? =
        calibrationData.anthropometricData?.takeIf {
            it.captureQuality == CalibrationQuality.OPTIMAL || it.captureQuality == CalibrationQuality.ESTIMATED
        }

    /** Head landmarks to hips as a share of stature: the person's, when captured and believable. */
    private fun headToHipShare(calibrationData: CalibrationData): Float =
        capture(calibrationData)
            ?.let { it.headHeightRatio + it.neckHeightRatio + it.torsoHeightRatio - CoordinateCalculator.FACE_TO_HEAD_TOP_RATIO }
            ?.takeIf { it in HEAD_TO_HIP_RANGE }
            ?: AVERAGE_HEAD_TO_HIP_SHARE

    /** Hips to ankles as a share of stature: the person's, when captured and believable. */
    private fun hipToAnkleShare(calibrationData: CalibrationData): Float =
        capture(calibrationData)
            ?.let { it.upperLegHeightRatio + it.lowerLegHeightRatio }
            ?.takeIf { it in HIP_TO_ANKLE_RANGE }
            ?: AVERAGE_HIP_TO_ANKLE_SHARE

    private fun visible(landmarks: List<PoseKeypoint>, vararg ids: Int): List<PoseKeypoint> =
        ids.map { landmarks.getOrNull(it) }.filterNotNull().filter { it.visibility >= PoseKeypoint.VISIBILITY_THRESHOLD }

    companion object {
        private const val TAG = "PositionCalculator"

        /** Fallback scale when nothing can be measured (1000 px/m). */
        const val DEFAULT_PIXELS_PER_METER = 1000f

        /**
         * Below this the value cannot describe a person in frame; treating it as
         * real would blow up every pixel-to-meter conversion that divides by it.
         */
        private const val MIN_PIXELS_PER_METER = 1f

        /** Measurements whose median is offered to the lock (odd). */
        const val SCALE_MEDIAN_WINDOW = 9

        /** How long the tallest standing span is remembered: longer than any squat rep. */
        const val STANDING_MEMORY_US = 8_000_000L

        /**
         * The head landmarks (nose, eyes, ears) to the ankle joint, as a share
         * of stature: below the crown and above the sole. The same for
         * everyone, because a body capture estimates the crown and the sole
         * from these very proportions.
         */
        private const val HEAD_TO_ANKLE_SHARE_OF_HEIGHT =
            1f - CoordinateCalculator.FACE_TO_HEAD_TOP_RATIO - CoordinateCalculator.ANKLE_HEIGHT_RATIO

        /** Average head landmarks to hips, as a share of stature, without a body capture. */
        private const val AVERAGE_HEAD_TO_HIP_SHARE = 0.415f

        /** Captured head-to-hip shares outside this are a bad capture. */
        private val HEAD_TO_HIP_RANGE = 0.30f..0.52f

        /** Captured hip-to-ankle shares outside this are a bad capture. */
        private val HIP_TO_ANKLE_RANGE = 0.40f..0.58f

        /** tan(30°): torso tilt below which the lifter counts as lying down. */
        private const val LYING_MAX_TILT_TAN = 0.577f

        /** Average hips to ankles, as a share of stature, without a body capture. */
        private const val AVERAGE_HIP_TO_ANKLE_SHARE = 0.48f

        private val HEAD = intArrayOf(
            PoseResult.NOSE, PoseResult.LEFT_EYE, PoseResult.RIGHT_EYE, PoseResult.LEFT_EAR, PoseResult.RIGHT_EAR
        )
    }
}
