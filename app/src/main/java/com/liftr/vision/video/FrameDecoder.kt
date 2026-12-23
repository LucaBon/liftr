package com.liftr.vision.video

import android.graphics.Bitmap
import com.liftr.domain.video.VideoTimeBase

/**
 * Steps through a video's frames in presentation order. Moving to a frame gives
 * its time; its pixels cost a render and a read-back, paid only by [readFrame].
 */
internal interface FrameDecoder : AutoCloseable {
    /** Size of the upright frames, known before any is read. */
    val uprightWidth: Int
    val uprightHeight: Int

    /**
     * Moves to the next frame and returns its presentation time, or null at the
     * end of the stream. The previous frame is dropped if it was not read.
     */
    fun nextFrameTimeUs(): Long?

    /** The current frame as an upright bitmap the caller must recycle; at most once per frame. */
    fun readFrame(): Bitmap
}

/**
 * Passes every frame left in this decoder to [emit] and returns how many there
 * were. [include] sees each frame's real time once, in order, before its pixels
 * are read; a frame it refuses is emitted without a bitmap. Refused frames still
 * count: slow motion takes a frame's time from its index.
 */
internal suspend fun FrameDecoder.forEachFrame(
    timeBase: VideoTimeBase.Result,
    include: (timestampUs: Long) -> Boolean,
    emit: suspend (VideoFrameExtractor.VideoFrame) -> Unit
): Int {
    var frameIndex = 0
    var startUs = 0L
    while (true) {
        val presentationUs = nextFrameTimeUs() ?: break
        if (frameIndex == 0) startUs = presentationUs
        val timestampUs = timeBase.frameRealTimeUs(frameIndex, presentationUs - startUs)
        val bitmap = if (include(timestampUs)) readFrame() else null
        emit(VideoFrameExtractor.VideoFrame(bitmap, timestampUs, frameIndex))
        frameIndex++
    }
    return frameIndex
}
