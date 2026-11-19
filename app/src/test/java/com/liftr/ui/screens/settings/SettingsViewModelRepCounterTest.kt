package com.liftr.ui.screens.settings

import com.liftr.data.export.FileExporter
import com.liftr.domain.repository.SettingsRepository
import com.liftr.ui.screens.workout.RealTimeModeGate
import io.mockk.coVerify
import io.mockk.every
import io.mockk.mockk
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.setMain
import org.junit.After
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class SettingsViewModelRepCounterTest {

    private val testDispatcher = StandardTestDispatcher()
    private val settings = mockk<SettingsRepository>(relaxed = true)

    @Before
    fun setUp() = Dispatchers.setMain(testDispatcher)

    @After
    fun tearDown() = Dispatchers.resetMain()

    private fun viewModel(allowed: Boolean, stored: Boolean): SettingsViewModel {
        every { settings.getBooleanSetting(any(), any()) } answers { flowOf(secondArg<Boolean>()) }
        every { settings.getBooleanSetting("lightweight_rep_counter", any()) } returns flowOf(stored)
        every { settings.getFloatSetting(any(), any()) } answers { flowOf(secondArg<Float>()) }
        every { settings.getStringSetting(any(), any()) } answers { flowOf(secondArg<String>()) }
        val gate = object : RealTimeModeGate() {
            override val repCounterAllowed = allowed
        }
        return SettingsViewModel(
            settings, mockk(relaxed = true), mockk(relaxed = true), mockk<FileExporter>(relaxed = true), gate
        ).also { testDispatcher.scheduler.advanceUntilIdle() }
    }

    @Test
    fun `settings does not offer the rep counter when the gate is closed`() {
        val vm = viewModel(allowed = false, stored = true)

        assertFalse(vm.repCounterSwitchVisible)
        assertFalse("a stored true is not shown as on", vm.repCounterDuringRecording.value)
    }

    @Test
    fun `settings cannot turn the rep counter on when the gate is closed`() {
        val vm = viewModel(allowed = false, stored = false)

        vm.updateRepCounterDuringRecording(true)
        testDispatcher.scheduler.advanceUntilIdle()

        coVerify(exactly = 0) { settings.saveBooleanSetting("lightweight_rep_counter", any()) }
        assertFalse(vm.repCounterDuringRecording.value)
    }

    @Test
    fun `debug offers the rep counter switch and keeps its stored value`() {
        val vm = viewModel(allowed = true, stored = true)

        assertTrue(vm.repCounterSwitchVisible)
        assertTrue(vm.repCounterDuringRecording.value)
    }
}
