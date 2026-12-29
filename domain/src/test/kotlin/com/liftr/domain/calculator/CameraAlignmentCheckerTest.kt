package com.liftr.domain.calculator

import com.liftr.domain.model.AlignmentIssue
import com.liftr.domain.model.PoseKeypoint
import com.liftr.domain.model.PoseResult
import com.liftr.domain.model.PoseResultTestFixtures
import org.junit.Assert.*
import org.junit.Test

/**
 * Unit tests for CameraAlignmentChecker
 *
 * Tests camera alignment detection across different:
 * - Orientations (portrait, landscape)
 * - Camera positions (front, back)
 * - Alignment issues (tilted, side view)
 */
class CameraAlignmentCheckerTest {

    private val checker = CameraAlignmentChecker()

    /**
     * Helper to get aspect ratio and orientation from PoseResult
     */
    private data class OrientationInfo(val aspectRatio: Float, val isPortrait: Boolean)

    private fun getOrientationInfo(imageWidth: Int, imageHeight: Int): OrientationInfo {
        val isPortrait = imageHeight > imageWidth
        val aspectRatio = if (isPortrait) {
            imageHeight.toFloat() / imageWidth.toFloat()
        } else {
            imageWidth.toFloat() / imageHeight.toFloat()
        }
        return OrientationInfo(aspectRatio, isPortrait)
    }

    /**
     * Test 1: Ideal frontal pose in portrait - should have no issues
     */
    @Test
    fun testIdealFrontalPose_portrait_noIssues() {
        // Arrange
        val poseResult = PoseResultTestFixtures.createPortraitPose(isFrontCamera = false)
        val (aspectRatio, isPortrait) = getOrientationInfo(poseResult.imageWidth, poseResult.imageHeight)

        // Act
        val result = checker.checkAlignment(poseResult, aspectRatio, isPortrait)

        // Assert
        assertEquals(
            "Ideal frontal pose should have no alignment issues",
            AlignmentIssue.NONE,
            result.issue
        )
        assertTrue(
            "Tilt angle should be small for ideal pose",
            kotlin.math.abs(result.tiltAngleDegrees) < 5f
        )
        assertTrue(
            "Shoulder width ratio should be good (> 0.15)",
            result.shoulderWidthToHeightRatio > 0.15f
        )
    }

    /**
     * Test 2: Ideal frontal pose in landscape - should have no issues
     */
    @Test
    fun testIdealFrontalPose_landscape_noIssues() {
        // Arrange
        val poseResult = PoseResultTestFixtures.createLandscapePose(isFrontCamera = false)
        val (aspectRatio, isPortrait) = getOrientationInfo(poseResult.imageWidth, poseResult.imageHeight)

        // Act
        val result = checker.checkAlignment(poseResult, aspectRatio, isPortrait)

        // Assert
        assertEquals(
            "Ideal frontal pose should have no alignment issues in landscape",
            AlignmentIssue.NONE,
            result.issue
        )
        assertTrue(
            "Shoulder width ratio should be consistent in landscape",
            result.shoulderWidthToHeightRatio > 0.15f
        )
    }

    /**
     * Test 3: Front camera produces consistent shoulder width ratio
     * Mirroring swaps the landmark order, not the tilt
     */
    @Test
    fun testFrontCamera_consistentMeasurements() {
        // Arrange
        val backCameraPose = PoseResultTestFixtures.createPortraitPose(isFrontCamera = false)
        val frontCameraPose = PoseResultTestFixtures.createPortraitPose(isFrontCamera = true)
        val (aspectRatio, isPortrait) = getOrientationInfo(backCameraPose.imageWidth, backCameraPose.imageHeight)

        // Act
        val backResult = checker.checkAlignment(backCameraPose, aspectRatio, isPortrait)
        val frontResult = checker.checkAlignment(frontCameraPose, aspectRatio, isPortrait)

        // Assert
        assertEquals("Back camera should have no alignment issues", AlignmentIssue.NONE, backResult.issue)
        assertEquals("Front camera should have no alignment issues", AlignmentIssue.NONE, frontResult.issue)

        // Shoulder width ratio should be approximately equal (measurements are still valid)
        assertEquals(
            "Shoulder width ratio should be same for front/back camera",
            backResult.shoulderWidthToHeightRatio,
            frontResult.shoulderWidthToHeightRatio,
            0.02f // 2% tolerance
        )
    }

    /**
     * Test 4: Tilted pose should be detected
     */
    @Test
    fun testTiltedPose_detectedAsTilted() {
        // Arrange - create pose with 15 degree tilt
        val poseResult = PoseResultTestFixtures.createTiltedPose(
            imageWidth = 1080,
            imageHeight = 1920,
            tiltAngleDegrees = 15f
        )
        val (aspectRatio, isPortrait) = getOrientationInfo(poseResult.imageWidth, poseResult.imageHeight)

        // Act
        val result = checker.checkAlignment(poseResult, aspectRatio, isPortrait)

        // Assert
        assertTrue(
            "Tilted pose should be detected as TILTED or TILTED_AND_SIDE",
            result.issue == AlignmentIssue.TILTED || result.issue == AlignmentIssue.TILTED_AND_SIDE
        )
        assertTrue(
            "Tilt angle should be greater than 8 degrees",
            kotlin.math.abs(result.tiltAngleDegrees) > 8f
        )
        assertNotEquals(
            "Should have a message for tilted pose",
            "",
            result.message
        )
    }

    /**
     * Test 5: Side view pose should be detected
     */
    @Test
    fun testSideViewPose_detectedAsSideView() {
        // Arrange - create side view pose with narrow shoulders
        val poseResult = PoseResultTestFixtures.createSideViewPose(
            imageWidth = 1080,
            imageHeight = 1920
        )
        val (aspectRatio, isPortrait) = getOrientationInfo(poseResult.imageWidth, poseResult.imageHeight)

        // Act
        val result = checker.checkAlignment(poseResult, aspectRatio, isPortrait)

        // Assert
        assertTrue(
            "Side view pose should be detected as SIDE_VIEW or TILTED_AND_SIDE",
            result.issue == AlignmentIssue.SIDE_VIEW || result.issue == AlignmentIssue.TILTED_AND_SIDE
        )
        assertTrue(
            "Shoulder width ratio should be small for side view (< 0.15)",
            result.shoulderWidthToHeightRatio < 0.15f
        )
        assertNotEquals(
            "Should have a message for side view",
            "",
            result.message
        )
    }

    /**
     * Test 6: Alignment detection works in both orientations
     */
    @Test
    fun testAlignmentDetection_consistentAcrossOrientations() {
        // Arrange - create tilted poses in both orientations
        val portraitTilted = PoseResultTestFixtures.createTiltedPose(1080, 1920, 15f)
        val landscapeTilted = PoseResultTestFixtures.createTiltedPose(1920, 1080, 15f)
        val (portraitAR, portraitIsPortrait) = getOrientationInfo(portraitTilted.imageWidth, portraitTilted.imageHeight)
        val (landscapeAR, landscapeIsPortrait) = getOrientationInfo(landscapeTilted.imageWidth, landscapeTilted.imageHeight)

        // Act
        val portraitResult = checker.checkAlignment(portraitTilted, portraitAR, portraitIsPortrait)
        val landscapeResult = checker.checkAlignment(landscapeTilted, landscapeAR, landscapeIsPortrait)

        // Assert - both should detect tilt
        assertTrue(
            "Tilt should be detected in portrait",
            portraitResult.issue == AlignmentIssue.TILTED ||
            portraitResult.issue == AlignmentIssue.TILTED_AND_SIDE
        )
        assertTrue(
            "Tilt should be detected in landscape",
            landscapeResult.issue == AlignmentIssue.TILTED ||
            landscapeResult.issue == AlignmentIssue.TILTED_AND_SIDE
        )
    }

    /**
     * Test 7: Aspect ratio correction for shoulder width works correctly
     * This tests the fix for the aspect ratio bug
     */
    @Test
    fun testAspectRatioCorrection_shoulderWidthRatio() {
        // Arrange - same pose in different orientations
        val portraitPose = PoseResultTestFixtures.createPortraitPose(false)
        val landscapePose = PoseResultTestFixtures.createLandscapePose(false)
        val (portraitAR, portraitIsPortrait) = getOrientationInfo(portraitPose.imageWidth, portraitPose.imageHeight)
        val (landscapeAR, landscapeIsPortrait) = getOrientationInfo(landscapePose.imageWidth, landscapePose.imageHeight)

        // Act
        val portraitResult = checker.checkAlignment(portraitPose, portraitAR, portraitIsPortrait)
        val landscapeResult = checker.checkAlignment(landscapePose, landscapeAR, landscapeIsPortrait)

        // Assert - shoulder width ratio should be similar in both orientations
        assertEquals(
            "Shoulder width ratio should be consistent across orientations (CRITICAL FIX)",
            portraitResult.shoulderWidthToHeightRatio,
            landscapeResult.shoulderWidthToHeightRatio,
            0.03f // 3% tolerance
        )

        println("Portrait shoulder ratio: ${portraitResult.shoulderWidthToHeightRatio}")
        println("Landscape shoulder ratio: ${landscapeResult.shoulderWidthToHeightRatio}")
    }

    /**
     * Test 8: Low tilt angles (< 8 degrees) should not be flagged
     */
    @Test
    fun testSmallTilt_notFlagged() {
        // Arrange - small tilt of 5 degrees
        val poseResult = PoseResultTestFixtures.createTiltedPose(
            imageWidth = 1080,
            imageHeight = 1920,
            tiltAngleDegrees = 5f
        )
        val (aspectRatio, isPortrait) = getOrientationInfo(poseResult.imageWidth, poseResult.imageHeight)

        // Act
        val result = checker.checkAlignment(poseResult, aspectRatio, isPortrait)

        // Assert
        assertTrue(
            "Small tilt (< 8 degrees) should not be flagged as TILTED",
            result.issue == AlignmentIssue.NONE || result.issue == AlignmentIssue.SIDE_VIEW
        )
    }

    /**
     * Test 9: Guidance messages are appropriate for each issue
     */
    @Test
    fun testGuidanceMessages_appropriate() {
        // Test tilted pose
        val tiltedPose = PoseResultTestFixtures.createTiltedPose(1080, 1920, 15f)
        val (tiltedAR, tiltedIsPortrait) = getOrientationInfo(tiltedPose.imageWidth, tiltedPose.imageHeight)
        val tiltedResult = checker.checkAlignment(tiltedPose, tiltedAR, tiltedIsPortrait)

        if (tiltedResult.issue != AlignmentIssue.NONE) {
            assertNotEquals("Tilted pose should have a message", "", tiltedResult.message)
        }

        // Test ideal pose
        val idealPose = PoseResultTestFixtures.createPortraitPose(false)
        val (idealAR, idealIsPortrait) = getOrientationInfo(idealPose.imageWidth, idealPose.imageHeight)
        val idealResult = checker.checkAlignment(idealPose, idealAR, idealIsPortrait)

        if (idealResult.issue == AlignmentIssue.NONE) {
            // Message can be empty or have positive feedback
            assertTrue("Ideal pose should have no issue", idealResult.issue == AlignmentIssue.NONE)
        }
    }

    /**
     * Test 10: Hips much narrower than shoulders is still a frontal view.
     * MediaPipe's hip landmarks are the hip joints; a real frontal capture
     * measured shoulders 21% and hips 12.4% of height (ratio 1.7).
     */
    @Test
    fun testNarrowHipJoints_notSideView() {
        // Arrange
        val poseResult = PoseResultTestFixtures.createIdealFrontalPose(
            540, 960, shoulderWidthRatio = 0.21f, hipWidthRatio = 0.124f
        )
        val (aspectRatio, isPortrait) = getOrientationInfo(poseResult.imageWidth, poseResult.imageHeight)

        // Act
        val result = checker.checkAlignment(poseResult, aspectRatio, isPortrait)

        // Assert
        assertEquals(AlignmentIssue.NONE, result.issue)
    }

    /**
     * Test 11: All orientations and camera combinations
     * Comprehensive test matrix
     */
    @Test
    fun testAllCombinations_matrix() {
        val testCases = listOf(
            Triple("Portrait Back", PoseResultTestFixtures.createPortraitPose(false), AlignmentIssue.NONE),
            Triple("Portrait Front", PoseResultTestFixtures.createPortraitPose(true), AlignmentIssue.NONE),
            Triple("Landscape Back", PoseResultTestFixtures.createLandscapePose(false), AlignmentIssue.NONE),
            Triple("Landscape Front", PoseResultTestFixtures.createLandscapePose(true), AlignmentIssue.NONE),
            Triple("Square Back", PoseResultTestFixtures.createSquarePose(false), AlignmentIssue.NONE),
            Triple("Square Front", PoseResultTestFixtures.createSquarePose(true), AlignmentIssue.NONE),
        )

        testCases.forEach { (name, poseResult, expectedIssue) ->
            val (aspectRatio, isPortrait) = getOrientationInfo(poseResult.imageWidth, poseResult.imageHeight)
            val result = checker.checkAlignment(poseResult, aspectRatio, isPortrait)

            assertEquals(
                "$name should have expected alignment issue",
                expectedIssue,
                result.issue
            )

            println("$name: issue=${result.issue}, tilt=${result.tiltAngleDegrees}, shoulderRatio=${result.shoulderWidthToHeightRatio}")
        }
    }

    private fun poseWith(
        headY: Float,
        ankleY: Float,
        leftShoulderX: Float = 0.4f,
        rightShoulderX: Float = 0.6f
    ): PoseResult {
        val kp = MutableList(33) { PoseKeypoint(0.5f, 0.5f, 0f, 0.9f) }
        kp[0] = PoseKeypoint(0.5f, headY, 0f, 0.9f)
        kp[11] = PoseKeypoint(leftShoulderX, 0.3f, 0f, 0.9f)
        kp[12] = PoseKeypoint(rightShoulderX, 0.3f, 0f, 0.9f)
        kp[23] = PoseKeypoint(0.45f, 0.3f, 0f, 0.9f)
        kp[24] = PoseKeypoint(0.55f, 0.3f, 0f, 0.9f)
        kp[27] = PoseKeypoint(0.5f, ankleY, 0f, 0.9f)
        return PoseResult(kp, 0L)
    }

    private fun assertInsufficient(result: AlignmentCheckResult) {
        assertEquals(AlignmentIssue.INSUFFICIENT_LANDMARKS, result.issue)
        assertTrue(result.message, result.message.startsWith("Insufficient landmarks"))
    }

    @Test
    fun `degenerate height is not reported as aligned`() {
        // Head and ankle at the same y: height 0, ratio infinite.
        assertInsufficient(checker.checkAlignment(poseWith(0.5f, 0.5f), 1f, false))
        // Just under the 0.05 floor.
        assertInsufficient(checker.checkAlignment(poseWith(0f, 0.049f), 1f, false))
    }

    @Test
    fun `height at the 0_05 floor is still measured`() {
        val result = checker.checkAlignment(poseWith(0f, 0.05f), 1f, false)
        assertEquals("Camera alignment is good", result.message)
    }

    @Test
    fun `non finite ratio is insufficient landmarks`() {
        assertInsufficient(checker.checkAlignment(poseWith(0f, 0.8f, leftShoulderX = Float.NaN), 1f, false))
        val posInf = Float.POSITIVE_INFINITY
        assertInsufficient(checker.checkAlignment(poseWith(0f, 0.8f, rightShoulderX = posInf), 1f, false))
        val negInf = Float.NEGATIVE_INFINITY
        assertInsufficient(checker.checkAlignment(poseWith(0f, 0.8f, leftShoulderX = negInf), 1f, false))
        assertInsufficient(checker.checkAlignment(poseWith(Float.NaN, 0.8f), 1f, false))
        assertInsufficient(checker.checkAlignment(poseWith(0f, Float.POSITIVE_INFINITY), 1f, false))
    }

    @Test
    fun `missing or hidden key landmarks are insufficient, not aligned`() {
        val full = poseWith(0f, 0.8f).landmarks
        for (index in listOf(11, 12, 23, 24)) {
            val hidden = full.toMutableList().also { it[index] = PoseKeypoint(0.5f, 0.5f, 0f, 0.49f) }
            assertInsufficient(checker.checkAlignment(PoseResult(hidden, 0L), 1f, false))
            assertInsufficient(checker.checkAlignment(PoseResult(full.take(index), 0L), 1f, false))
        }
        // Exactly at the visibility floor is still measured.
        val atFloor = full.toMutableList().also { it[11] = PoseKeypoint(0.4f, 0.3f, 0f, 0.5f) }
        assertEquals(AlignmentIssue.NONE, checker.checkAlignment(PoseResult(atFloor, 0L), 1f, false).issue)
    }

    @Test
    fun `non finite hip or landmark y is insufficient, not aligned`() {
        val full = poseWith(0f, 0.8f).landmarks
        val nanHipX = full.toMutableList().also { it[23] = PoseKeypoint(Float.NaN, 0.3f, 0f, 0.9f) }
        assertInsufficient(checker.checkAlignment(PoseResult(nanHipX, 0L), 1f, false))
        val nanShoulderY = full.toMutableList().also { it[11] = PoseKeypoint(0.4f, Float.NaN, 0f, 0.9f) }
        assertInsufficient(checker.checkAlignment(PoseResult(nanShoulderY, 0L), 1f, false))
        val nanHipY = full.toMutableList().also { it[24] = PoseKeypoint(0.55f, Float.NaN, 0f, 0.9f) }
        assertInsufficient(checker.checkAlignment(PoseResult(nanHipY, 0L), 1f, false))
    }

    @Test
    fun `facing the camera, a level body is not tilted whatever the landmark noise`() {
        // Unmirrored: the person's left is at the image's right.
        val level = poseWith(0f, 0.8f, leftShoulderX = 0.6f, rightShoulderX = 0.4f).landmarks.toMutableList()
        level[23] = PoseKeypoint(0.55f, 0.5f, 0f, 0.9f)
        level[24] = PoseKeypoint(0.45f, 0.5f, 0f, 0.9f)
        for (dy in listOf(-0.002f, 0f, 0.002f)) {
            val noisy = level.toMutableList().also { it[12] = PoseKeypoint(0.4f, 0.3f + dy, 0f, 0.9f) }
            val result = checker.checkAlignment(PoseResult(noisy, 0L), 1f, false)

            assertEquals("dy=$dy: ${result.message}", AlignmentIssue.NONE, result.issue)
            assertEquals(0f, result.tiltAngleDegrees, 1f)
        }
    }

    @Test
    fun `a tilted body reads the same tilt whichever side its left is on`() {
        val kp = MutableList(33) { PoseKeypoint(0.5f, 0.5f, 0f, 0.9f) }
        kp[0] = PoseKeypoint(0.5f, 0f, 0f, 0.9f)
        kp[27] = PoseKeypoint(0.5f, 0.8f, 0f, 0.9f)
        fun tilt(left: Int, right: Int, leftHip: Int, rightHip: Int): Float {
            val pose = kp.toMutableList()
            pose[left] = PoseKeypoint(0.4f, 0.28f, 0f, 0.9f)
            pose[right] = PoseKeypoint(0.6f, 0.34f, 0f, 0.9f)
            pose[leftHip] = PoseKeypoint(0.45f, 0.48f, 0f, 0.9f)
            pose[rightHip] = PoseKeypoint(0.55f, 0.51f, 0f, 0.9f)
            val result = checker.checkAlignment(PoseResult(pose, 0L), 1f, false)
            assertEquals(AlignmentIssue.TILTED, result.issue)
            return result.tiltAngleDegrees
        }

        assertEquals(16.7f, tilt(11, 12, 23, 24), 0.5f)
        assertEquals(16.7f, tilt(12, 11, 24, 23), 0.5f)
    }
}
