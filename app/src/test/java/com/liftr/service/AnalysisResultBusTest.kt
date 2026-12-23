package com.liftr.service

import app.cash.turbine.test
import com.liftr.service.VideoAnalysisService.AnalysisState
import io.mockk.mockk
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.runTest
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import java.io.File

class AnalysisResultBusTest {

    private val deleted = mutableListOf<String>()

    @Before
    fun setUp() {
        AnalysisResultBus.reset()
        AnalysisResultBus.fileDeleter = { deleted.add(it.path) }
    }

    @After
    fun tearDown() {
        AnalysisResultBus.reset()
    }

    private fun complete(playback: String, source: String?) = AnalysisState.Complete(
        summary = mockk(relaxed = true),
        recordedVideoPath = playback,
        sourceVideoPath = source
    )

    @Test
    fun `results go only to their owner, in order, exactly once`() = runTest {
        val a1 = AnalysisState.Error("a1")
        val b1 = AnalysisState.Error("b1")
        val a2 = AnalysisState.Error("a2")
        AnalysisResultBus.finish("A", a1)
        AnalysisResultBus.finish("B", b1)
        AnalysisResultBus.finish("A", a2)

        AnalysisResultBus.results("A").test {
            assertEquals(a1, awaitItem())
            assertEquals(a2, awaitItem())
            expectNoEvents()
            cancel()
        }
        // Already delivered: a second collector for A sees nothing, B still has its own.
        AnalysisResultBus.results("A").test {
            expectNoEvents()
            cancel()
        }
        AnalysisResultBus.results("B").test {
            assertEquals(b1, awaitItem())
            expectNoEvents()
            cancel()
        }
        // A result finished while a collector is already waiting is delivered to it.
        AnalysisResultBus.results("A").test {
            val late = AnalysisState.Error("late")
            AnalysisResultBus.finish("A", late)
            assertEquals(late, awaitItem())
            cancel()
        }
    }

    @Test
    fun `released owner's finished and later results delete their videos`() = runTest {
        AnalysisResultBus.finish("A", complete("/v/a_playback.mp4", "/v/a_source.mp4"))
        AnalysisResultBus.release("A")
        assertEquals(listOf("/v/a_playback.mp4", "/v/a_source.mp4"), deleted)

        deleted.clear()
        AnalysisResultBus.finish("A", complete("/v/a2_playback.mp4", null))
        AnalysisResultBus.finish("A", AnalysisState.Error("x"))
        assertEquals(listOf("/v/a2_playback.mp4"), deleted)

        // Neither the already-finished nor the later result is handed to a screen.
        AnalysisResultBus.results("A").test {
            expectNoEvents()
            cancel()
        }
    }

    @Test
    fun `release leaves other owners' results and videos alone`() = runTest {
        val b = complete("/v/b.mp4", "/v/b_src.mp4")
        AnalysisResultBus.finish("B", b)
        AnalysisResultBus.release("A")
        assertTrue(deleted.isEmpty())
        AnalysisResultBus.results("B").test {
            assertEquals(b, awaitItem())
            cancel()
        }
    }

    @Test
    fun `raw recording is kept when the plate was not found even with an annotated export`() {
        val video = File("raw.mp4")
        assertTrue(recordingsToDelete(AnalysisEnd.Finished("annotated.mp4", keepForTap = true), video).isEmpty())
        val dropRaw = AnalysisEnd.Finished("annotated.mp4", keepForTap = false)
        assertEquals(listOf(video), recordingsToDelete(dropRaw, video))
        assertTrue(recordingsToDelete(AnalysisEnd.Finished(null, keepForTap = false), video).isEmpty())
    }

    @Test
    fun `a failing analysis leaves the recording and reports its path`() = runTest {
        val video = File("/v/live_set.mp4")
        val failed = failedAnalysis(video, "Analysis failed", "fallback")
        assertEquals(video.absolutePath, failed.recordingPath)

        // The bus hands the error over without touching the file, and so does release.
        AnalysisResultBus.finish("A", failed)
        AnalysisResultBus.results("A").test {
            assertEquals(failed, awaitItem())
            cancel()
        }
        AnalysisResultBus.finish("B", failed)
        AnalysisResultBus.release("B")
        assertTrue(deleted.isEmpty())
    }

    @Test
    fun `a failure without a message still reads as one`() {
        assertEquals("fallback text", failedAnalysis(File("v.mp4"), null, "fallback text").message)
    }

    @Test
    fun `recordingsToDelete is empty on failure`() {
        assertTrue(recordingsToDelete(AnalysisEnd.Failed, File("raw.mp4")).isEmpty())
    }

    @Test
    fun `the service deletes recordings in one place only, through recordingsToDelete`() {
        // runAnalysis ends every outcome in discardRecordings(); a second deleteRecording
        // call (say in a failure branch) would bypass recordingsToDelete.
        val source = File("src/main/java/com/liftr/service/VideoAnalysisService.kt").readText()
        assertEquals(1, Regex("deleteRecording\\(").findAll(source).count())
        assertTrue(source.contains("recordingsToDelete(ticket.owner, end, ticket.video)"))
        // The success end is chosen by claimComplete (it claims the ticket first), so its call
        // site is `discardRecordings(end, ...)`, not a literal Finished; four failure calls (pose
        // model unavailable, onFailure, stray cancellation, catch Throwable): this changes when
        // a failure branch is added.
        assertEquals(1, Regex("claimComplete\\(").findAll(source).count())
        assertEquals(0, Regex("discardRecordings\\(AnalysisEnd\\.Finished").findAll(source).count())
        assertEquals(4, Regex("discardRecordings\\(AnalysisEnd\\.Failed").findAll(source).count())
        // runAnalysis never deletes by itself (keepDebugRecording legitimately does).
        val body = source.substringAfter("private suspend fun runAnalysis(")
            .substringBefore("private fun startFailure(")
        assertTrue("runAnalysis not found, was it renamed?", body.isNotBlank())
        assertTrue(!body.contains(".delete(") && !body.contains("fileDeleter"))
    }

    @Test
    fun `an abandoned retry keeps its recording without an annotated video`() {
        val raw = File("/v/raw.mp4")
        AnalysisResultBus.release("A", keep = setOf(raw.path))

        val end = AnalysisEnd.Finished(null, keepForTap = false)
        assertTrue(recordingsToDelete("A", end, raw).isEmpty())
        // Without an annotated video the playback is the recording itself.
        AnalysisResultBus.finish("A", complete(raw.path, raw.path))
        assertTrue("$deleted", deleted.isEmpty())
    }

    @Test
    fun `an abandoned retry keeps its recording and drops its annotated video`() {
        val raw = File("/v/raw.mp4")
        val annotated = File("/v/annotated.mp4")
        AnalysisResultBus.release("A", keep = setOf(raw.path))

        val end = AnalysisEnd.Finished(annotated.path, keepForTap = false)
        assertTrue("the service", recordingsToDelete("A", end, raw).isEmpty())
        AnalysisResultBus.finish("A", complete(annotated.path, raw.path))
        assertEquals("the bus", listOf(annotated.path), deleted.map { File(it).path })
        // A later retry, under a new owner, disposes of the recording as usual.
        assertEquals(listOf(raw), recordingsToDelete("B", end, raw))
    }

    @Test
    fun `a result already waiting when its owner goes keeps the protected recording too`() {
        val raw = File("/v/raw.mp4")
        AnalysisResultBus.finish("A", complete("/v/annotated.mp4", raw.path))
        AnalysisResultBus.release("A", keep = setOf(raw.path))
        assertEquals(listOf(File("/v/annotated.mp4")), deleted.map(::File))
    }

    @Test
    fun `a recording is in use until every analysis of it is over`() {
        val raw = File("/v/raw.mp4")
        AnalysisResultBus.take(raw)
        AnalysisResultBus.take(raw)
        AnalysisResultBus.giveBack(raw)
        assertEquals(mapOf(raw.path to 1), AnalysisResultBus.recordingsInUse.value)
        AnalysisResultBus.giveBack(raw)
        AnalysisResultBus.giveBack(raw)
        assertTrue(AnalysisResultBus.recordingsInUse.value.isEmpty())
    }

    @Test
    fun `a collector another test left subscribed is not resumed after a reset`() = runTest {
        val seen = mutableListOf<Map<String, Int>>()
        backgroundScope.launch(UnconfinedTestDispatcher(testScheduler)) {
            AnalysisResultBus.recordingsInUse.collect { seen.add(it) }
        }
        assertEquals(listOf(emptyMap<String, Int>()), seen)

        AnalysisResultBus.reset()
        AnalysisResultBus.take(File("/v/raw.mp4"))
        assertEquals(listOf(emptyMap<String, Int>()), seen)
    }
}
