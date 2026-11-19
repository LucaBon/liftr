package com.liftr.ui.screens.settings

import com.liftr.data.export.FileExporter
import com.liftr.domain.repository.SettingsKeys
import com.liftr.domain.repository.SettingsRepository
import com.liftr.feedback.FakeFeedbackEmitter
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
import org.junit.Before
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class SettingsViewModelVoiceTestTest {

    private val testDispatcher = StandardTestDispatcher()
    private val settings = mockk<SettingsRepository>(relaxed = true)
    private val emitter = FakeFeedbackEmitter()

    @Before
    fun setUp() = Dispatchers.setMain(testDispatcher)

    @After
    fun tearDown() = Dispatchers.resetMain()

    private fun viewModel(audioOn: Boolean = true): SettingsViewModel {
        every { settings.getBooleanSetting(any(), any()) } answers { flowOf(secondArg<Boolean>()) }
        every { settings.getBooleanSetting(SettingsKeys.AUDIO_FEEDBACK_ENABLED, any()) } returns flowOf(audioOn)
        every { settings.getFloatSetting(any(), any()) } answers { flowOf(secondArg<Float>()) }
        every { settings.getStringSetting(any(), any()) } answers { flowOf(secondArg<String>()) }
        return SettingsViewModel(
            settings, emitter, mockk(relaxed = true), mockk<FileExporter>(relaxed = true), RealTimeModeGate()
        ).also { testDispatcher.scheduler.advanceUntilIdle() }
    }

    @Test
    fun `voice test starts idle and speaks nothing`() {
        val vm = viewModel()

        assertEquals(VoiceTestState.IDLE, vm.voiceTest.value)
        assertEquals(0, emitter.samplesSpoken)
    }

    @Test
    fun `voice test speaks one sample when a voice is available`() {
        val vm = viewModel()

        vm.testVoice()

        assertEquals(VoiceTestState.SPOKEN, vm.voiceTest.value)
        assertEquals(1, emitter.samplesSpoken)
    }

    @Test
    fun `voice test reports missing voice data and speaks nothing`() {
        emitter.voiceAvailableFlow.value = false
        val vm = viewModel()

        vm.testVoice()

        assertEquals(VoiceTestState.VOICE_MISSING, vm.voiceTest.value)
        assertEquals(0, emitter.samplesSpoken)
    }

    @Test
    fun `voice test says audio feedback is off instead of staying silent`() {
        val vm = viewModel(audioOn = false)

        vm.testVoice()

        assertEquals(VoiceTestState.AUDIO_OFF, vm.voiceTest.value)
        assertEquals(0, emitter.samplesSpoken)
    }

    @Test
    fun `voice test recovers once the voice becomes available`() {
        emitter.voiceAvailableFlow.value = false
        val vm = viewModel()
        vm.testVoice()

        emitter.voiceAvailableFlow.value = true
        vm.testVoice()

        assertEquals(VoiceTestState.SPOKEN, vm.voiceTest.value)
    }
}
