package com.liftr.service

import app.cash.turbine.test
import com.liftr.service.VideoAnalysisService.AnalysisState
import io.mockk.mockk
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.runTest
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import java.io.File
import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicInteger

@OptIn(ExperimentalCoroutinesApi::class)
class AnalysisQueueTest {

    private val queue = AnalysisQueue()

    @Before
    fun setUp() = AnalysisResultBus.reset()

    @After
    fun tearDown() = AnalysisResultBus.reset()

    private fun ticket(owner: String, name: String) = AnalysisTicket(owner, File("/v/$name.mp4"))

    @Test
    fun `each request that begins gets the next run index`() {
        val first = ticket("A", "a1")
        val second = ticket("A", "a2")
        assertEquals(0L, queue.runIndex)
        queue.accept(1, first)
        queue.accept(2, second)
        queue.begin(first)
        assertEquals(1L, queue.runIndex)
        queue.finishRunning()
        queue.begin(second)
        assertEquals(2L, queue.runIndex)
    }

    @Test
    fun `a start accepted while the last request finishes does not get the service stopped`() {
        val first = ticket("A", "a1")
        val second = ticket("A", "a2")
        queue.accept(1, first)
        queue.begin(first)
        // Start 2 is recorded by the system but only reaches onStartCommand after the worker ends.
        queue.accept(2, second)
        assertNull(queue.finishRunning())
        queue.begin(second)
        assertEquals(2, queue.finishRunning())
        assertEquals(0, queue.pending)
    }

    @Test
    fun `when the queue drains the stop id is the newest start seen, refused or not`() {
        val first = ticket("A", "a1")
        queue.accept(1, first)
        queue.begin(first)
        // A refused start carries the newest id while one analysis runs: no stop yet.
        assertNull(queue.refuse(2))
        assertEquals(2, queue.finishRunning())
    }

    @Test
    fun `a refused start when idle returns its own id to stop with`() {
        assertEquals(1, queue.refuse(1))
    }

    @Test
    fun `a start id never moves backwards`() {
        queue.noteStart(5)
        queue.noteStart(3)
        assertEquals(5, queue.refuse(4))
    }

    @Test
    fun `failAll ends the running and every queued request once and leaves nothing pending`() = runTest {
        val running = ticket("A", "a1")
        val queuedB = ticket("B", "b1")
        val queuedA = ticket("A", "a2")
        queue.accept(1, running)
        queue.accept(2, queuedB)
        queue.accept(3, queuedA)
        queue.begin(running)

        queue.failAll("stopped")
        assertEquals(0, queue.pending)
        // A second call (destroy after timeout) adds nothing.
        queue.failAll("again")

        AnalysisResultBus.results("A").test {
            val first = awaitItem() as AnalysisState.Error
            val second = awaitItem() as AnalysisState.Error
            assertEquals("stopped", first.message)
            assertEquals(File("/v/a1.mp4").absolutePath, first.recordingPath)
            assertEquals(File("/v/a2.mp4").absolutePath, second.recordingPath)
            expectNoEvents()
            cancel()
        }
        AnalysisResultBus.results("B").test {
            assertEquals("stopped", (awaitItem() as AnalysisState.Error).message)
            expectNoEvents()
            cancel()
        }
    }

    @Test
    fun `the worker finishing after failAll neither goes negative nor asks to stop`() {
        val running = ticket("A", "a1")
        queue.accept(1, running)
        queue.begin(running)
        queue.failAll("stopped")
        assertNull(queue.finishRunning())
        assertEquals(0, queue.pending)
        assertFalse(queue.isRunning(running))
    }

    @Test
    fun `only the running request may publish progress`() {
        val running = ticket("A", "a1")
        queue.accept(1, running)
        assertFalse(queue.isRunning(running))
        queue.begin(running)
        assertTrue(queue.isRunning(running))
    }

    @Test
    fun `a request that could not be queued is withdrawn`() {
        val first = ticket("A", "a1")
        queue.accept(1, first)
        assertEquals(1, queue.withdraw(first))
        assertEquals(0, queue.pending)
    }

    @Test
    fun `two threads finishing one ticket have one winner`() {
        val ticket = ticket("A", "a1")
        val winners = AtomicInteger()
        val start = CountDownLatch(1)
        val pool = Executors.newFixedThreadPool(2)
        repeat(2) { n ->
            pool.execute {
                start.await()
                if (ticket.finish(AnalysisState.Error("path $n"))) winners.incrementAndGet()
            }
        }
        start.countDown()
        pool.shutdown()
        assertTrue(pool.awaitTermination(5, java.util.concurrent.TimeUnit.SECONDS))
        assertEquals(1, winners.get())
    }

    @Test
    fun `a superseded complete result deletes only the annotated file and keeps the raw one`() {
        val raw = File("/v/raw.mp4")
        val deleted = recordingsToDelete(AnalysisEnd.Superseded("/v/annotated.mp4"), raw)
        assertEquals(listOf(File("/v/annotated.mp4")), deleted)
        assertTrue(recordingsToDelete(AnalysisEnd.Superseded(null), raw).isEmpty())
    }

    @Test
    fun `no notification may be posted once failAll ended the running request`() {
        val running = ticket("A", "a1")
        queue.accept(1, running)
        assertFalse(queue.hasRunning)
        queue.begin(running)
        assertTrue(queue.hasRunning)
        queue.failAll("stopped")
        assertFalse(queue.hasRunning)
    }

    @Test
    fun `failAll can be called again from a result callback without double delivery`() = runTest {
        val a = ticket("A", "a1")
        val b = ticket("A", "a2")
        queue.accept(1, a)
        queue.accept(2, b)
        val seen = mutableListOf<AnalysisState>()
        val job = launch(UnconfinedTestDispatcher(testScheduler)) {
            AnalysisResultBus.results("A").collect {
                seen += it
                queue.failAll("again")
            }
        }
        queue.failAll("stopped")
        job.cancel()
        assertEquals(listOf("stopped", "stopped"), seen.map { (it as AnalysisState.Error).message })
        assertEquals(0, queue.pending)
    }

    @Test
    fun `the winner of the ticket gets the normal files and the loser only the annotated export`() {
        val raw = File("/v/a1.mp4")
        val complete = AnalysisState.Complete(summary = mockk(relaxed = true), recordedVideoPath = "/v/ann.mp4")
        val winner = ticket("A", "a1")
        val won = claimComplete(winner, complete, "/v/ann.mp4", keepForTap = false)
        assertEquals(AnalysisEnd.Finished("/v/ann.mp4", false), won)
        assertEquals(listOf(raw), recordingsToDelete(won, raw))

        val loser = ticket("A", "a1")
        loser.finish(AnalysisState.Error("timed out"))
        val lost = claimComplete(loser, complete, "/v/ann.mp4", keepForTap = false)
        assertEquals(AnalysisEnd.Superseded("/v/ann.mp4"), lost)
        assertEquals(listOf(File("/v/ann.mp4")), recordingsToDelete(lost, raw))
    }
}
