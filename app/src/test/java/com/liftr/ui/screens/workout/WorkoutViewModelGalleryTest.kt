package com.liftr.ui.screens.workout

import com.liftr.R
import io.mockk.every
import kotlinx.coroutines.ExperimentalCoroutinesApi
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNotNull
import org.junit.Test

/** Copying the annotated video into the gallery. */
@OptIn(ExperimentalCoroutinesApi::class)
class WorkoutViewModelGalleryTest : WorkoutViewModelTestBase() {

    private val savedText = "saved"
    private val failedText = "save failed"

    private fun openSummaryWithVideo() {
        every { context.getString(R.string.video_saved_to_gallery) } returns savedText
        every { context.getString(R.string.video_save_failed) } returns failedText
        val video = temp.newFile("annotated.mp4").also { it.writeBytes(ByteArray(8)) }
        finishAnalysis(summary(weight = 100f), recordedVideoPath = video.absolutePath)
        assertNotNull(state.annotatedVideo)
    }

    @Test
    fun `saving to the gallery does not run on the main dispatcher`() {
        openSummaryWithVideo()
        val mainThread = Thread.currentThread()
        var copiedOn: Thread? = null
        every { videoShareManager.saveToGallery(any()) } answers {
            copiedOn = Thread.currentThread()
            true
        }

        viewModel.saveAnnotatedVideoToGallery()
        awaitIo { state.videoMessage != null }

        assertNotNull("the copy ran", copiedOn)
        assertNotEquals("the copy left the main thread", mainThread, copiedOn)
        assertEquals("the message is set back on main", savedText, state.videoMessage)
    }

    @Test
    fun `two taps while the first copy runs copy once`() {
        openSummaryWithVideo()
        val release = java.util.concurrent.CountDownLatch(1)
        val copies = java.util.concurrent.atomic.AtomicInteger()
        every { videoShareManager.saveToGallery(any()) } answers {
            copies.incrementAndGet()
            release.await(5, java.util.concurrent.TimeUnit.SECONDS)
            true
        }

        viewModel.saveAnnotatedVideoToGallery()
        awaitIo { copies.get() > 0 }
        viewModel.saveAnnotatedVideoToGallery()
        settle()
        release.countDown()
        awaitIo { state.videoMessage != null }
        assertEquals(1, copies.get())

        // Once it is done the athlete can save again.
        viewModel.saveAnnotatedVideoToGallery()
        awaitIo { copies.get() > 1 }
        assertEquals(2, copies.get())
    }

    @Test
    fun `a failed gallery copy still shows its message`() {
        openSummaryWithVideo()
        every { videoShareManager.saveToGallery(any()) } throws java.io.IOException("disk full")

        viewModel.saveAnnotatedVideoToGallery()
        awaitIo { state.videoMessage != null }

        assertEquals(failedText, state.videoMessage)
    }
}
