package com.liftr.ui.screens.settings

import com.liftr.data.export.FileExporter
import com.liftr.domain.model.ExportConfig
import com.liftr.domain.model.ExportFormat
import com.liftr.domain.model.ExportResult
import com.liftr.domain.repository.SettingsRepository
import com.liftr.domain.usecase.GenerateExportUseCase
import com.liftr.ui.screens.workout.RealTimeModeGate
import io.mockk.coEvery
import io.mockk.every
import io.mockk.mockk
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import java.io.IOException

@OptIn(ExperimentalCoroutinesApi::class)
class SettingsViewModelExportTest {

    private val testDispatcher = StandardTestDispatcher()
    private val settings = mockk<SettingsRepository>(relaxed = true)
    private val generate = mockk<GenerateExportUseCase>()
    private val exporter = mockk<FileExporter>()

    @Before
    fun setUp() = Dispatchers.setMain(testDispatcher)

    @After
    fun tearDown() = Dispatchers.resetMain()

    private fun viewModel(): SettingsViewModel {
        every { settings.getBooleanSetting(any(), any()) } answers { flowOf(secondArg<Boolean>()) }
        every { settings.getFloatSetting(any(), any()) } answers { flowOf(secondArg<Float>()) }
        every { settings.getStringSetting(any(), any()) } answers { flowOf(secondArg<String>()) }
        return SettingsViewModel(settings, mockk(relaxed = true), generate, exporter, RealTimeModeGate())
    }

    private val result = ExportResult(
        content = "a", fileName = "f.csv", mimeType = "text/csv", workoutCount = 1, setCount = 2
    )

    @Test
    fun `export write failure becomes a Failure event`() = runTest(testDispatcher) {
        coEvery { generate(any()) } returns result
        coEvery { exporter.exportAndShare(any(), any()) } throws IOException("disk full")
        val vm = viewModel()
        val events = mutableListOf<ExportEvent>()
        backgroundScope.launch(UnconfinedTestDispatcher(testScheduler)) { vm.exportEvents.collect { events += it } }

        vm.exportWorkoutData(ExportConfig(format = ExportFormat.CSV_SETS), "Share")
        advanceUntilIdle()

        assertEquals(listOf<ExportEvent>(ExportEvent.Failure("disk full")), events)
        assertFalse("the button is enabled again", vm.isExporting.value)
    }

    @Test
    fun `the export is marked as running until it ends`() = runTest(testDispatcher) {
        coEvery { generate(any()) } returns result
        coEvery { exporter.exportAndShare(any(), any()) } returns Unit
        val vm = viewModel()

        vm.exportWorkoutData(ExportConfig(format = ExportFormat.CSV_SETS), "Share")
        assertTrue(vm.isExporting.value)
        advanceUntilIdle()

        assertFalse(vm.isExporting.value)
    }

    @Test
    fun `a cancelled export is not a Failure and frees the button`() = runTest(testDispatcher) {
        coEvery { generate(any()) } throws kotlinx.coroutines.CancellationException("left the screen")
        val vm = viewModel()
        val events = mutableListOf<ExportEvent>()
        backgroundScope.launch(UnconfinedTestDispatcher(testScheduler)) { vm.exportEvents.collect { events += it } }

        vm.exportWorkoutData(ExportConfig(format = ExportFormat.CSV_SETS), "Share")
        advanceUntilIdle()

        assertTrue(events.isEmpty())
        assertFalse(vm.isExporting.value)
    }
}
