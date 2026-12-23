package com.liftr.vision.recording

import com.liftr.domain.logging.Logger
import com.liftr.domain.model.FrameAnnotation
import com.liftr.vision.video.VideoFrameExtractor
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File
import javax.inject.Inject
import javax.inject.Singleton

/**
 * Produces the shareable annotated workout video (Feature 09).
 *
 * Runs a second pass over the raw recording from Feature 17: it re-decodes each
 * frame ([VideoFrameExtractor]), burns the skeleton + HUD onto it
 * ([FrameCompositor]) using the per-frame [FrameAnnotation]s captured during
 * analysis, and re-encodes to a new MP4 ([AnnotatedVideoEncoder]).
 *
 * Frames are matched to annotations by exact presentation timestamp (both
 * passes decode the same file deterministically). Frames with no matching
 * annotation reuse the last known HUD values so rep count / velocity stay
 * continuous, but draw no (stale) skeleton.
 */
@Singleton
class AnnotatedVideoGenerator @Inject constructor(
    private val logger: Logger
) {

    data class Params(
        val sourceVideo: File,
        val outputFile: File,
        val annotations: List<FrameAnnotation>,
        val header: FrameCompositor.Header
    )

    /**
     * Re-encodes the recording with the skeleton and HUD burned in. Returns the
     * output file on success, or null if decoding/encoding failed or [abortIf]
     * returned true before a frame (the partial output is cleaned up). Never
     * throws — the caller's analysis result must not be lost over a video error.
     *
     * Pinned to [Dispatchers.Default] for the same reason as
     * [com.liftr.domain.usecase.AnalyzeVideoUseCase]: frame decode, bitmap
     * compositing and MediaCodec encoding must never run on the caller's thread,
     * which for the analysis service is the process main thread.
     */
    suspend fun generate(
        params: Params,
        abortIf: () -> Boolean = { false }
    ): File? = withContext(Dispatchers.Default) {
        val timeline = AnnotationTimeline(params.annotations)
        val extractor = VideoFrameExtractor(params.sourceVideo, logger)

        var compositor: FrameCompositor? = null
        var encoder: AnnotatedVideoEncoder? = null
        val pacer = OutputFramePacer()
        var frameCount = 0

        try {
            extractor.extractFrames().collect { frame ->
                val bitmap = frame.bitmap ?: return@collect
                if (abortIf()) {
                    bitmap.recycle()
                    throw Aborted()
                }
                if (encoder == null) {
                    val w = (extractor.width.coerceAtLeast(2)) and 1.inv()
                    val h = (extractor.height.coerceAtLeast(2)) and 1.inv()
                    val fps = OutputFramePacer.outputFps(extractor.timeBase.captureFps)
                    compositor = FrameCompositor(w, h)
                    encoder = AnnotatedVideoEncoder(
                        outputFile = params.outputFile,
                        width = w,
                        height = h,
                        frameRate = fps,
                        bitRate = bitRateFor(w, h),
                        logger = logger
                    ).also { it.start() }
                }

                val ptsUs = pacer.ptsFor(frame.timestampUs)
                if (ptsUs == null) {
                    bitmap.recycle()
                    return@collect
                }
                val annotation = timeline.annotationFor(frame.timestampMs)
                val composited = compositor!!.composite(bitmap, annotation, params.header)
                encoder!!.encodeFrame(composited, ptsUs)
                composited.recycle()
                bitmap.recycle()
                frameCount++
            }

            if (encoder == null) {
                logger.w(TAG, "No frames decoded; annotated video not produced")
                return@withContext null
            }
            encoder!!.finish()
            logger.i(TAG, "Annotated video written: ${params.outputFile.name} " +
                "($frameCount frames, ${params.outputFile.length()} bytes)")
            params.outputFile.takeIf { it.exists() && it.length() > 0 }
        } catch (e: Aborted) {
            logger.i(TAG, "Annotated video generation aborted after $frameCount frames")
            runCatching { params.outputFile.delete() }
            null
        } catch (e: Exception) {
            logger.e(TAG, "Annotated video generation failed", e)
            runCatching { params.outputFile.delete() }
            null
        } finally {
            runCatching { encoder?.release() }
            runCatching { extractor.close() }
        }
    }

    private fun bitRateFor(width: Int, height: Int): Int =
        (width * height * 4).coerceIn(2_000_000, 8_000_000)

    /** Thrown out of the frame loop when [generate]'s abortIf asks it to stop. */
    private class Aborted : Exception()

    companion object {
        private const val TAG = "AnnotatedVideoGenerator"
    }
}
