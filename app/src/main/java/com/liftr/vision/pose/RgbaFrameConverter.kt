package com.liftr.vision.pose

import android.graphics.Bitmap
import androidx.camera.core.ImageProxy
import com.liftr.domain.logging.Logger
import java.nio.ByteBuffer

/**
 * Copies CameraX RGBA_8888 frames into new bitmaps. Used only on the pose thread, so the
 * scratch buffer needs no lock.
 *
 * A padded plane whose last row is cut short is copied through one reusable direct buffer
 * that is reallocated only when a frame needs more room (a direct buffer's native memory is
 * freed only by the GC, so one per frame, about 3.7 MB at 1280x720, would pile up).
 */
internal class RgbaFrameConverter(private val logger: Logger) {

    private var scratch: ByteBuffer? = null
    private var warnedRowStride = false

    /** How often a bigger scratch buffer had to be allocated. */
    internal var scratchAllocations = 0
        private set

    /**
     * Returns a new bitmap, or null (logging why) when the conversion fails: a blank bitmap
     * would run detection on nothing. The caller skips the frame and still closes the ImageProxy.
     */
    @Suppress("TooGenericExceptionCaught") // any failure here means: skip this frame
    fun convert(imageProxy: ImageProxy): Bitmap? {
        var bitmap: Bitmap? = null
        return try {
            val plane = imageProxy.planes[0]
            if (plane.pixelStride != BYTES_PER_PIXEL || plane.rowStride % BYTES_PER_PIXEL != 0) {
                warnOnce("Unsupported frame layout: pixel stride ${plane.pixelStride}, row stride ${plane.rowStride}")
                return null
            }
            // Rows may be padded: copy the padded width, then crop it away.
            val paddedWidth = plane.rowStride / BYTES_PER_PIXEL
            val needed = plane.rowStride * imageProxy.height
            val buffer = plane.buffer
            buffer.rewind()
            val source = if (buffer.remaining() >= needed) buffer else padOut(buffer, needed)
            val padded = Bitmap.createBitmap(paddedWidth, imageProxy.height, Bitmap.Config.ARGB_8888)
            bitmap = padded
            padded.copyPixelsFromBuffer(source)
            if (paddedWidth == imageProxy.width) {
                padded
            } else {
                Bitmap.createBitmap(padded, 0, 0, imageProxy.width, imageProxy.height).also { padded.recycle() }
            }
        } catch (e: Exception) {
            logger.e(TAG, "Error converting ImageProxy to Bitmap, skipping frame", e)
            bitmap?.recycle()
            null
        }
    }

    // The last row of a padded plane may be cut short: the missing bytes are padding.
    private fun padOut(buffer: ByteBuffer, needed: Int): ByteBuffer {
        val target = scratch?.takeIf { it.capacity() >= needed }
            ?: ByteBuffer.allocateDirect(needed).also {
                scratch = it
                scratchAllocations++
            }
        target.clear()
        target.put(buffer)
        target.position(0)
        target.limit(needed)
        return target
    }

    private fun warnOnce(message: String) {
        if (warnedRowStride) return
        warnedRowStride = true
        logger.w(TAG, "$message; skipping frames")
    }

    private companion object {
        const val TAG = "RgbaFrameConverter"
        const val BYTES_PER_PIXEL = 4
    }
}
