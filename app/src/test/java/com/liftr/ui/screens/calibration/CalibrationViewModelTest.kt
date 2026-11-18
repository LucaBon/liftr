package com.liftr.ui.screens.calibration

import com.liftr.domain.model.CalibrationData
import com.liftr.domain.repository.CalibrationRepository
import com.liftr.domain.repository.SettingsKeys
import com.liftr.domain.repository.SettingsRepository
import io.mockk.coEvery
import io.mockk.coVerify
import io.mockk.every
import io.mockk.mockk
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.setMain
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class CalibrationViewModelTest {

    private val calibrationRepo = mockk<CalibrationRepository>()
    private val settingsRepo = mockk<SettingsRepository>()

    @Before
    fun setUp() {
        Dispatchers.setMain(UnconfinedTestDispatcher())
        coEvery { calibrationRepo.saveCalibration(any()) } returns Result.success(Unit)
        coEvery { settingsRepo.saveBooleanSetting(any(), any()) } returns Result.success(Unit)
    }

    @After
    fun tearDown() {
        Dispatchers.resetMain()
    }

    private fun vm(existing: CalibrationData? = null): CalibrationViewModel {
        every { calibrationRepo.getCalibrationData() } returns flowOf(existing)
        return CalibrationViewModel(calibrationRepo, settingsRepo)
    }

    @Test
    fun `skip marks the calibration as default and continue clears it`() {
        var done = false
        vm().onSkip { done = true }
        assertTrue(done)
        coVerify { calibrationRepo.saveCalibration(match { it.userHeight == 1.70f }) }
        coVerify { settingsRepo.saveBooleanSetting(SettingsKeys.CALIBRATION_IS_DEFAULT, true) }

        val continueVm = vm()
        continueVm.onHeightChanged("182")
        continueVm.onContinue { }
        coVerify { settingsRepo.saveBooleanSetting(SettingsKeys.CALIBRATION_IS_DEFAULT, false) }
    }

    @Test
    fun `skip while recalibrating keeps the flag as it was`() {
        vm(CalibrationData.fromUserInput(heightCm = 182f)).onSkip { }
        coVerify(exactly = 0) { settingsRepo.saveBooleanSetting(any(), any()) }
        coVerify(exactly = 0) { calibrationRepo.saveCalibration(any()) }
    }

    @Test
    fun `existing height is prefilled without truncation`() {
        assertEquals("175.5", vm(CalibrationData.fromUserInput(heightCm = 175.5f)).uiState.value.height)
        assertEquals("180", vm(CalibrationData.fromUserInput(heightCm = 180f)).uiState.value.height)
        assertEquals("179", vm(CalibrationData.fromUserInput(heightCm = 179f)).uiState.value.height)
        val withShoulders = CalibrationData.fromUserInput(heightCm = 180f, shoulderWidthCm = 41f)
        assertEquals("41", vm(withShoulders).uiState.value.shoulderWidth)
    }
}
