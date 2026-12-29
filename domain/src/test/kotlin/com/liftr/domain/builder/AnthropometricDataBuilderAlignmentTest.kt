package com.liftr.domain.builder

import com.liftr.domain.calculator.AlignmentCheckResult
import com.liftr.domain.calculator.CameraAlignmentChecker
import com.liftr.domain.calculator.CoordinateCalculator
import com.liftr.domain.extractor.BodySegmentExtractor
import com.liftr.domain.logging.Logger
import com.liftr.domain.model.AlignmentIssue
import com.liftr.domain.model.CalibrationQuality
import com.liftr.domain.model.PoseResultTestFixtures
import com.liftr.domain.validation.MeasurementValidator
import com.liftr.domain.validation.PoseValidator
import io.mockk.every
import io.mockk.mockk
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Test

/** What the builder does with each alignment verdict. */
class AnthropometricDataBuilderAlignmentTest {

    private val coordinateCalculator = CoordinateCalculator()
    private val checker = mockk<CameraAlignmentChecker>()
    private val builder = AnthropometricDataBuilder(
        poseValidator = PoseValidator(),
        coordinateCalculator = coordinateCalculator,
        segmentExtractor = BodySegmentExtractor(coordinateCalculator),
        measurementValidator = MeasurementValidator(),
        alignmentChecker = checker,
        logger = mockk<Logger>(relaxed = true)
    )

    private fun build(issue: AlignmentIssue, message: String) =
        PoseResultTestFixtures.createIdealFrontalPose(1080, 1920).let { pose ->
            every { checker.checkAlignment(any(), any(), any()) } returns AlignmentCheckResult(issue, message = message)
            builder.build(pose, userHeight = 1.80f).getOrThrow()
        }

    @Test
    fun `a frame whose alignment could not be checked is never treated as aligned`() {
        val data = build(AlignmentIssue.INSUFFICIENT_LANDMARKS, "Insufficient landmarks visible for alignment check")
        assertNotEquals(CalibrationQuality.OPTIMAL, data.captureQuality)
        assertEquals("Insufficient landmarks visible for alignment check", data.alignmentMessage)
        assertEquals(AlignmentIssue.INSUFFICIENT_LANDMARKS, data.alignmentIssue)
    }

    @Test
    fun `an aligned frame keeps optimal quality and stores no message`() {
        val data = build(AlignmentIssue.NONE, "Camera alignment is good")
        assertEquals(CalibrationQuality.OPTIMAL, data.captureQuality)
        assertNull(data.alignmentMessage)
        assertNull(data.alignmentIssue)
    }
}
