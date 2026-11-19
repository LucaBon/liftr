package com.liftr.service

import app.cash.turbine.test
import com.liftr.service.VideoAnalysisService.AnalysisState
import kotlinx.coroutines.test.runTest
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import java.io.File

class AnalysisTicketTest {

    @Before
    fun setUp() = AnalysisResultBus.reset()

    @After
    fun tearDown() = AnalysisResultBus.reset()

    private fun ticket(owner: String, path: String) = AnalysisTicket(owner, File(path))

    @Test
    fun `onTimeout reports an error for every queued analysis`() = runTest {
        val queued = listOf(ticket("A", "/v/a1.mp4"), ticket("B", "/v/b1.mp4"), ticket("A", "/v/a2.mp4"))
        failOpenTickets(queued, "Analysis stopped.")

        AnalysisResultBus.results("A").test {
            val first = awaitItem() as AnalysisState.Error
            val second = awaitItem() as AnalysisState.Error
            assertEquals(File("/v/a1.mp4").absolutePath, first.recordingPath)
            assertEquals(File("/v/a2.mp4").absolutePath, second.recordingPath)
            assertEquals("Analysis stopped.", first.message)
            expectNoEvents()
            cancel()
        }
        AnalysisResultBus.results("B").test {
            assertEquals(File("/v/b1.mp4").absolutePath, (awaitItem() as AnalysisState.Error).recordingPath)
            cancel()
        }
    }

    @Test
    fun `a request ends with exactly one result however many paths try to end it`() = runTest {
        val ticket = ticket("A", "/v/a.mp4")
        val first = AnalysisState.Error("first")
        assertTrue(ticket.finish(first))
        // Destroy or timeout arriving after the analysis already published.
        assertFalse(ticket.finish(AnalysisState.Error("second")))
        failOpenTickets(listOf(ticket), "late")

        AnalysisResultBus.results("A").test {
            assertEquals(first, awaitItem())
            expectNoEvents()
            cancel()
        }
    }
}
