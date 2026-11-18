package com.liftr.ui.screens.settings

import com.liftr.data.export.FileExporter
import com.liftr.domain.repository.SettingsRepository
import com.liftr.ui.screens.workout.RealTimeModeGate
import io.mockk.every
import io.mockk.mockk
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.setMain
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class SettingsViewModelRealTimeTest {

    private val testDispatcher = StandardTestDispatcher()

    @Before
    fun setUp() = Dispatchers.setMain(testDispatcher)

    @After
    fun tearDown() = Dispatchers.resetMain()

    private fun viewModel(allowed: Boolean, storedMode: String): SettingsViewModel {
        val settings = mockk<SettingsRepository>(relaxed = true)
        every { settings.getBooleanSetting(any(), any()) } answers { flowOf(secondArg<Boolean>()) }
        every { settings.getFloatSetting(any(), any()) } answers { flowOf(secondArg<Float>()) }
        every { settings.getStringSetting(any(), any()) } answers { flowOf(secondArg<String>()) }
        every { settings.getStringSetting("analysis_mode", any()) } returns flowOf(storedMode)
        val gate = object : RealTimeModeGate() {
            override val allowed = allowed
        }
        return SettingsViewModel(
            settings, mockk(relaxed = true), mockk(relaxed = true), mockk<FileExporter>(relaxed = true), gate
        )
            .also { testDispatcher.scheduler.advanceUntilIdle() }
    }

    @Test
    fun `release shows no real-time switch and reads a stored real-time mode as post-exercise`() {
        val vm = viewModel(allowed = false, storedMode = "real_time")

        assertFalse(vm.realTimeSwitchVisible)
        assertTrue(vm.postExerciseAnalysisEnabled.value)
    }

    @Test
    fun `debug shows the real-time switch and keeps the stored mode`() {
        val vm = viewModel(allowed = true, storedMode = "real_time")

        assertTrue(vm.realTimeSwitchVisible)
        assertEquals(false, vm.postExerciseAnalysisEnabled.value)
    }
}
