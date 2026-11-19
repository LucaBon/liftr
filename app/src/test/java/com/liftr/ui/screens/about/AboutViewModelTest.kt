package com.liftr.ui.screens.about

import app.cash.turbine.test
import com.liftr.data.export.FileExporter
import com.liftr.domain.model.ExportResult
import com.liftr.infrastructure.crash.CrashLog
import com.liftr.infrastructure.crash.DeviceInfo
import com.liftr.ui.screens.workout.RealTimeModeGate
import io.mockk.coEvery
import io.mockk.coVerify
import io.mockk.mockk
import io.mockk.slot
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import java.io.File
import java.nio.file.Files

@OptIn(ExperimentalCoroutinesApi::class)
class AboutViewModelTest {

    private lateinit var root: File
    private lateinit var crashLog: CrashLog
    private val exporter = mockk<FileExporter>()
    private val testDispatcher = UnconfinedTestDispatcher()

    @Before
    fun setUp() {
        Dispatchers.setMain(testDispatcher)
        root = Files.createTempDirectory("about").toFile()
        crashLog = CrashLog(File(root, "crash"), DeviceInfo("1.0", "14", "phone"))
    }

    @After
    fun tearDown() {
        Dispatchers.resetMain()
        root.deleteRecursively()
    }

    private fun viewModel(gate: RealTimeModeGate = RealTimeModeGate()) =
        AboutViewModel(crashLog, exporter, gate, testDispatcher)

    @Test
    fun theEntryCountIsLoadedAndClearEmptiesIt() = runTest {
        crashLog.recordCrash("main", RuntimeException("x"))
        val vm = viewModel()
        vm.entryCount.test {
            if (awaitItem() == 0) assertEquals(1, awaitItem())
            vm.clear()
            assertEquals(0, awaitItem())
        }
    }

    @Test
    fun sharingWithoutEntriesDoesNothing() = runTest {
        viewModel().share("title")
        coVerify(exactly = 0) { exporter.exportAndShare(any(), any()) }
    }

    @Test
    fun sharingBundlesTheEntriesIntoOneTextFile() = runTest {
        crashLog.recordAnalysisFailure("DEADLIFT", "summary", IllegalStateException("bad"))
        val sent = slot<ExportResult>()
        coEvery { exporter.exportAndShare(capture(sent), "title") } returns Unit

        viewModel().share("title")

        assertTrue(sent.isCaptured)
        assertEquals("text/plain", sent.captured.mimeType)
        assertTrue(sent.captured.content.contains("exercise: DEADLIFT"))
    }

    @Test
    fun theNativeCrashEntryFollowsTheGate() {
        val off = object : RealTimeModeGate() {
            override val nativeCrashAllowed = false
        }
        val on = object : RealTimeModeGate() {
            override val nativeCrashAllowed = true
        }
        assertFalse(viewModel(off).nativeCrashAllowed)
        assertTrue(viewModel(on).nativeCrashAllowed)
    }
}
