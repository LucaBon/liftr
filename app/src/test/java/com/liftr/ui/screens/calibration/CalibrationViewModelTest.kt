package com.liftr.ui.screens.calibration

import com.liftr.domain.model.CalibrationData
import com.liftr.domain.repository.CalibrationRepository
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
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class CalibrationViewModelTest {

    private val calibrationRepo = mockk<CalibrationRepository>()

    @Before
    fun setUp() {
        Dispatchers.setMain(UnconfinedTestDispatcher())
        coEvery { calibrationRepo.saveCalibration(any(), any()) } returns Result.success(Unit)
    }

    @After
    fun tearDown() {
        Dispatchers.resetMain()
    }

    private fun vm(existing: CalibrationData? = null): CalibrationViewModel {
        every { calibrationRepo.getCalibrationData() } returns flowOf(existing)
        return CalibrationViewModel(calibrationRepo)
    }

    @Test
    fun `skip marks the calibration as default and continue clears it`() {
        var done = false
        vm().onSkip { done = true }
        assertTrue(done)
        coVerify(exactly = 1) { calibrationRepo.saveCalibration(match { it.userHeight == 1.70f }, true) }

        val continueVm = vm()
        continueVm.onHeightChanged("182")
        continueVm.onContinue { }
        coVerify(exactly = 1) { calibrationRepo.saveCalibration(match { it.userHeight == 1.82f }, false) }
    }

    @Test
    fun `recalibrating with continue clears the default flag`() {
        val recalibrate = vm(CalibrationData.fromUserInput(heightCm = 170f))
        recalibrate.onHeightChanged("185.5")
        recalibrate.onContinue { }
        coVerify(exactly = 1) { calibrationRepo.saveCalibration(match { it.userHeight == 1.855f }, false) }
    }

    @Test
    fun `skip while recalibrating saves nothing and leaves the flag as it was`() {
        var done = false
        vm(CalibrationData.fromUserInput(heightCm = 182f)).onSkip { done = true }
        assertTrue(done)
        coVerify(exactly = 0) { calibrationRepo.saveCalibration(any(), any()) }
    }

    @Test
    fun `a non finite height is rejected`() {
        for (text in listOf("NaN", "Infinity", "-Infinity")) {
            val model = vm()
            model.onHeightChanged(text)
            var done = false
            model.onContinue { done = true }
            assertEquals(false, done)
            assertNotNull(text, model.uiState.value.heightError)
        }
        coVerify(exactly = 0) { calibrationRepo.saveCalibration(any(), any()) }
    }

    @Test
    fun `existing height is prefilled without truncation`() {
        assertEquals("175.5", vm(CalibrationData.fromUserInput(heightCm = 175.5f)).uiState.value.height)
        assertEquals("180", vm(CalibrationData.fromUserInput(heightCm = 180f)).uiState.value.height)
        assertEquals("179", vm(CalibrationData.fromUserInput(heightCm = 179f)).uiState.value.height)
        val withShoulders = CalibrationData.fromUserInput(heightCm = 180f, shoulderWidthCm = 41f)
        assertEquals("41", vm(withShoulders).uiState.value.shoulderWidth)
    }

    @Test
    fun `a decimal comma is accepted in both fields`() {
        val model = vm()
        model.onHeightChanged("175,5")
        model.onShoulderWidthChanged("45,5")
        model.onContinue { }
        coVerify(exactly = 1) {
            calibrationRepo.saveCalibration(match { it.userHeight == 1.755f && it.shoulderWidth == 0.455f }, false)
        }
    }

    @Test
    fun `an unreadable shoulder width is an error and a blank one is not`() {
        val model = vm()
        model.onHeightChanged("175")
        model.onShoulderWidthChanged("abc")
        model.onContinue { }
        assertNotNull(model.uiState.value.shoulderWidthError)
        coVerify(exactly = 0) { calibrationRepo.saveCalibration(any(), any()) }

        model.onShoulderWidthChanged("")
        model.onContinue { }
        coVerify(exactly = 1) { calibrationRepo.saveCalibration(any(), false) }
    }
}
