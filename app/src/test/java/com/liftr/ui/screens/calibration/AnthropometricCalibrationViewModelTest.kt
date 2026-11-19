package com.liftr.ui.screens.calibration

import androidx.camera.core.ImageProxy
import com.liftr.domain.builder.AnthropometricDataBuilder
import com.liftr.domain.calculator.CameraAlignmentChecker
import com.liftr.domain.calculator.CoordinateCalculator
import com.liftr.domain.model.PoseKeypoint
import com.liftr.domain.model.PoseResult
import com.liftr.domain.repository.CalibrationRepository
import com.liftr.vision.adapter.ImageProxyAdapter
import com.liftr.vision.calculator.PositionCalculator
import com.liftr.vision.pose.PoseDetector
import io.mockk.every
import io.mockk.mockk
import io.mockk.mockkObject
import io.mockk.unmockkObject
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.setMain
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Before
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class AnthropometricCalibrationViewModelTest {

    private val poseDetector = mockk<PoseDetector>(relaxed = true)
    private val repo = mockk<CalibrationRepository>(relaxed = true)

    @Before
    fun setUp() {
        Dispatchers.setMain(UnconfinedTestDispatcher())
        mockkObject(ImageProxyAdapter)
        every { ImageProxyAdapter.toCameraFrame(any()) } returns mockk(relaxed = true)
        every { repo.getCalibrationData() } returns flowOf(null)
    }

    @After
    fun tearDown() {
        unmockkObject(ImageProxyAdapter)
        Dispatchers.resetMain()
    }

    private fun vm() = AnthropometricCalibrationViewModel(
        poseDetector,
        mockk<PositionCalculator>(relaxed = true),
        repo,
        mockk(relaxed = true),
        mockk<AnthropometricDataBuilder>(relaxed = true),
        CoordinateCalculator(),
        CameraAlignmentChecker()
    )

    private fun frameWith(landmarks: List<PoseKeypoint>): ImageProxy {
        every { poseDetector.detectPose(any()) } returns PoseResult(landmarks, 0L)
        return mockk(relaxed = true)
    }

    @Test
    fun `insufficient landmarks do not report the body as centered`() {
        val model = vm()
        model.processFrame(frameWith(emptyList()))
        assertNull(model.uiState.value.bodyCenterX)
        assertNotNull(model.uiState.value.alignmentMessage)
    }

    @Test
    fun `a measured frame reports its body center`() {
        val kp = MutableList(33) { PoseKeypoint(0.5f, 0.5f, 0f, 0.9f) }
        kp[0] = PoseKeypoint(0.5f, 0f, 0f, 0.9f)
        kp[11] = PoseKeypoint(0.4f, 0.3f, 0f, 0.9f)
        kp[12] = PoseKeypoint(0.6f, 0.3f, 0f, 0.9f)
        kp[23] = PoseKeypoint(0.45f, 0.3f, 0f, 0.9f)
        kp[24] = PoseKeypoint(0.55f, 0.3f, 0f, 0.9f)
        kp[27] = PoseKeypoint(0.5f, 0.9f, 0f, 0.9f)
        val model = vm()
        model.processFrame(frameWith(kp))
        assertEquals(0.5f, model.uiState.value.bodyCenterX!!, 1e-6f)
    }
}
