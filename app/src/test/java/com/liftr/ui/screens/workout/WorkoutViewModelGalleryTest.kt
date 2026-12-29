package com.liftr.ui.screens.workout

import com.liftr.R
import com.liftr.service.VideoAnalysisService.AnalysisState
import io.mockk.every
import kotlinx.coroutines.ExperimentalCoroutinesApi
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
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

    private fun openSummaryWithAnnotatedVideo(): java.io.File {
        every { context.getString(R.string.video_saved_to_gallery) } returns savedText
        every { context.getString(R.string.video_save_failed) } returns failedText
        val video = temp.newFile("export.mp4").also { it.writeBytes(ByteArray(8)) }
        publish(AnalysisState.Complete(summary(weight = 100f), video.absolutePath, video.absolutePath, null))
        assertTrue(state.playbackIsAnnotated)
        return video
    }

    @Test
    fun `an annotated video is at risk until it is in the gallery`() {
        openSummaryWithAnnotatedVideo()
        every { videoShareManager.saveToGallery(any()) } returns true
        assertTrue(state.unsavedAnnotatedVideo)

        viewModel.saveAnnotatedVideoToGallery()
        awaitIo { state.videoMessage != null }

        assertFalse(state.unsavedAnnotatedVideo)
        assertTrue("saving alone keeps the summary open", state.isSummaryOpen)
    }

    @Test
    fun `the plain recording every set has is not asked about`() {
        openSummaryWithVideo()
        assertFalse(state.unsavedAnnotatedVideo)
    }

    @Test
    fun `save and close closes the summary once the copy is done`() {
        val video = openSummaryWithAnnotatedVideo()
        var existedDuringCopy = false
        every { videoShareManager.saveToGallery(any()) } answers {
            existedDuringCopy = video.exists()
            true
        }

        viewModel.saveVideoAndDismissSummary()
        awaitIo { !state.isSummaryOpen }

        assertTrue(existedDuringCopy)
        assertFalse(video.exists())
        assertEquals(savedText, state.videoMessage)
    }

    @Test
    fun `save and close keeps the summary and the video when the copy fails`() {
        val video = openSummaryWithAnnotatedVideo()
        every { videoShareManager.saveToGallery(any()) } returns false

        viewModel.saveVideoAndDismissSummary()
        awaitIo { state.videoMessage != null }

        assertEquals(failedText, state.videoMessage)
        assertTrue(state.isSummaryOpen)
        assertTrue(state.unsavedAnnotatedVideo)
        assertTrue(video.exists())

        // The failed attempt is over: a later plain save does not close the summary.
        every { videoShareManager.saveToGallery(any()) } returns true
        viewModel.clearVideoMessage()
        viewModel.saveAnnotatedVideoToGallery()
        awaitIo { state.videoMessage != null }
        assertTrue(state.isSummaryOpen)
    }
}
