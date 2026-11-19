package com.liftr.vision.pose

import androidx.camera.core.ImageProxy
import com.liftr.domain.logging.Logger
import io.mockk.every
import io.mockk.mockk
import io.mockk.verify
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import java.nio.ByteBuffer

@RunWith(RobolectricTestRunner::class)
class PoseFrameConversionTest {

    private val logger = mockk<Logger>(relaxed = true)

    private fun proxy(width: Int, height: Int, pixelStride: Int, rowStride: Int, data: ByteArray): ImageProxy {
        val plane = mockk<ImageProxy.PlaneProxy> {
            every { this@mockk.pixelStride } returns pixelStride
            every { this@mockk.rowStride } returns rowStride
            every { buffer } returns ByteBuffer.wrap(data)
        }
        return mockk {
            every { this@mockk.width } returns width
            every { this@mockk.height } returns height
            every { planes } returns arrayOf(plane)
        }
    }

    @Test
    fun `a failed bitmap conversion returns null and logs the throwable`() {
        val boom = IllegalStateException("no planes")
        val proxy = mockk<ImageProxy> {
            every { width } returns 4
            every { height } returns 4
            every { planes } throws boom
        }

        assertNull(RgbaFrameConverter(logger).convert(proxy))
        verify { logger.e(any(), any(), boom) }
    }

    @Test
    fun `a row stride that is not a whole number of pixels skips the frame and logs once`() {
        val converter = RgbaFrameConverter(logger)
        val frame = proxy(2, 2, pixelStride = 4, rowStride = 10, data = ByteArray(20))

        assertNull(converter.convert(frame))
        assertNull(converter.convert(frame))
        assertNull(converter.convert(frame))

        verify(exactly = 1) { logger.w(any(), any()) }
        verify(exactly = 0) { logger.e(any(), any(), any()) }
    }

    @Test
    fun `a tight frame converts without the scratch buffer`() {
        val converter = RgbaFrameConverter(logger)
        val bitmap = converter.convert(proxy(2, 1, 4, 8, row0))

        assertNotNull(bitmap)
        assertEquals(2, bitmap!!.width)
        assertEquals(1, bitmap.height)
        assertEquals(0, converter.scratchAllocations)
    }

    private val row0 = byteArrayOf(10, 20, 30, -1, 40, 50, 60, -1)
    private val row1 = byteArrayOf(70, 80, 90, -1, 100, 110, 120, -1)

    private fun assertRows(bitmap: android.graphics.Bitmap?) {
        assertNotNull(bitmap)
        assertEquals(2, bitmap!!.width)
        assertEquals(2, bitmap.height)
        // Relative to the tight path: the host graphics layer cannot show Android's channel order
        // (legacy mode reads big-endian ints, native mode uses BGRA), so absolute colours are not asserted.
        assertEquals(tightPixels(row0), listOf(bitmap.getPixel(0, 0), bitmap.getPixel(1, 0)))
        assertEquals(tightPixels(row1), listOf(bitmap.getPixel(0, 1), bitmap.getPixel(1, 1)))
    }

    private fun tightPixels(row: ByteArray): List<Int> {
        val bitmap = RgbaFrameConverter(logger).convert(proxy(2, 1, 4, 8, row))!!
        return listOf(bitmap.getPixel(0, 0), bitmap.getPixel(1, 0))
    }

    @Test
    fun `a padded frame with a full buffer converts without the scratch buffer`() {
        val converter = RgbaFrameConverter(logger)
        val data = row0 + byteArrayOf(0, 0, 0, 0) + row1 + byteArrayOf(0, 0, 0, 0)

        assertRows(converter.convert(proxy(2, 2, 4, 12, data)))
        assertEquals(0, converter.scratchAllocations)
    }

    @Test
    fun `a padded frame with a cut-short last row converts and reuses one scratch buffer`() {
        val converter = RgbaFrameConverter(logger)
        // 2x2 pixels, row stride 12 (one padding pixel), the last row cut short by its padding.
        val data = row0 + byteArrayOf(0, 0, 0, 0) + row1

        repeat(3) { assertRows(converter.convert(proxy(2, 2, 4, 12, data))) }
        assertEquals(1, converter.scratchAllocations)

        // A bigger frame grows the buffer once; a smaller one after it reuses it.
        converter.convert(proxy(2, 4, 4, 12, ByteArray(40)))
        converter.convert(proxy(2, 2, 4, 12, data))
        assertEquals(2, converter.scratchAllocations)
    }

    @Test
    fun `the preview snapshot is capped on its long side and keeps its aspect ratio`() {
        assertEquals(480 to 640, previewSampleSize(1080, 1440))
        assertEquals(640 to 360, previewSampleSize(1920, 1080))
        assertEquals(360 to 640, previewSampleSize(1080, 1920))
    }

    @Test
    fun `a small preview snapshot is not resized`() {
        assertEquals(640 to 480, previewSampleSize(640, 480))
        assertEquals(320 to 240, previewSampleSize(320, 240))
    }
}
