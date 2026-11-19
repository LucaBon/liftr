package com.liftr.service

import com.liftr.infrastructure.crash.CrashLog
import com.liftr.infrastructure.crash.DeviceInfo
import kotlinx.coroutines.CancellationException
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import java.io.File
import java.io.IOException
import java.nio.file.Files

class AnalysisJournalTest {

    private lateinit var root: File
    private lateinit var crashLog: CrashLog
    private lateinit var journal: AnalysisJournal

    @Before
    fun setUp() {
        root = Files.createTempDirectory("journal").toFile()
        crashLog = CrashLog(File(root, "crash"), DeviceInfo("1.0", "14", "phone"))
        journal = AnalysisJournal(crashLog)
    }

    @After
    fun tearDown() {
        root.deleteRecursively()
    }

    private fun ticket(exercise: String) = AnalysisTicket("owner", File("v.mp4"), exercise)

    @Test
    fun aFailureIsWrittenWithTheStageItReached() {
        val run = journal.run("BACK_SQUAT")
        run.checkingPoseModel()
        run.decoding(63)
        run.failed(IOException("cannot decode"), jobActive = true)

        val text = crashLog.bundle()!!
        assertEquals(1, crashLog.entryCount())
        assertTrue(text.contains("exercise: BACK_SQUAT"))
        assertTrue(text.contains("stage: decode and pose, 63%"))
        assertTrue(text.contains("exception: java.io.IOException"))
        assertTrue(text.contains("message: cannot decode"))
    }

    @Test
    fun theStageNamesWhatHappenedAfterTheFrames() {
        val run = journal.run("DEADLIFT")
        run.decoding(100)
        assertEquals("decode and pose, 100%", run.stage)
        run.finishing()
        assertEquals("finishing", run.stage)
        run.renderingAnnotatedVideo()
        assertEquals("annotated video", run.stage)
    }

    @Test
    fun aCancellationWhileTheJobIsCancelledWritesNothing() {
        journal.run("DEADLIFT").failed(CancellationException("job cancelled"), jobActive = false)
        assertEquals(0, crashLog.entryCount())
    }

    @Test
    fun aStrayCancellationWhileTheJobIsActiveIsAFailure() {
        journal.run("DEADLIFT").failed(CancellationException("stray"), jobActive = true)
        assertEquals(1, crashLog.entryCount())
    }

    @Test
    fun aFailureWithoutAnExceptionWritesItsStageAndReason() {
        journal.run("SNATCH").failed(AnalysisJournal.STAGE_POSE_MODEL, "model missing")

        val text = crashLog.bundle()!!
        assertTrue(text.contains("stage: pose model check"))
        assertTrue(text.contains("exception: none"))
        assertTrue(text.contains("message: model missing"))
    }

    @Test
    fun aRefusalWritesItsReason() {
        journal.refused(null, AnalysisJournal.STAGE_REFUSED_FOREGROUND)

        val text = crashLog.bundle()!!
        assertTrue(text.contains("stage: start refused (foreground)"))
        assertTrue(text.contains("exercise: unknown"))
    }

    @Test
    fun aDestroyWithNothingOpenWritesNothing() {
        journal.ended(emptyList(), AnalysisJournal.STAGE_DESTROYED)
        assertEquals(0, crashLog.entryCount())
    }

    @Test
    fun everyTicketEndedByTheServiceGetsOneEntry() {
        journal.ended(listOf(ticket("BACK_SQUAT"), ticket("BENCH_PRESS")), AnalysisJournal.STAGE_TIMED_OUT)

        val text = crashLog.bundle()!!
        assertEquals(2, crashLog.entryCount())
        assertTrue(text.contains("exercise: BACK_SQUAT"))
        assertTrue(text.contains("exercise: BENCH_PRESS"))
        assertTrue(text.contains("stage: timed out"))
    }

    @Test
    fun failAllReturnsOnlyTheTicketsItEnded() {
        val queue = AnalysisQueue()
        val running = ticket("BACK_SQUAT")
        val queued = ticket("DEADLIFT")
        val already = ticket("SNATCH")
        queue.accept(1, running)
        queue.accept(2, queued)
        queue.accept(3, already)
        queue.begin(running)
        already.finish(VideoAnalysisService.AnalysisState.Error("done"))

        val ended = queue.failAll("stopped")

        assertEquals(setOf(running, queued), ended.toSet())
        assertNull(queue.failAll("again").firstOrNull())
    }
}
