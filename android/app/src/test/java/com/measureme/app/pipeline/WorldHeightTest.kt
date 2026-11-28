package com.measureme.app.pipeline

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.sqrt

/**
 * The world-landmark investigation, tested without MediaPipe or Android:
 * a crown fit in metric space, a heel contact, and the A4 correction factor.
 */
class WorldHeightTest {

    // ------------------------------------------------------------------
    // Synthetic metric poses
    // ------------------------------------------------------------------

    private fun landmark(
        name: LandmarkName,
        x: Double,
        y: Double,
        z: Double = 0.0,
        visibility: Float = 1f,
    ) = WorldLandmark(name, x, y, z, visibility)

    /**
     * A standing figure with the crown at y = 0 and the heel at
     * y = ±[heightM]. [ySign] = +1 means world-y points down, -1 up.
     * Face features sit at the canonical [AppConstants] depths.
     */
    private fun standingFigure(
        headM: Double = 0.23,
        heightM: Double = 1.75,
        ySign: Double = 1.0,
    ): List<WorldLandmark> {
        val eyesY = ySign * headM * AppConstants.FACE_DEPTH_EYES
        val noseY = ySign * headM * AppConstants.FACE_DEPTH_NOSE
        val mouthY = ySign * headM * AppConstants.FACE_DEPTH_MOUTH
        val heelY = ySign * heightM
        return listOf(
            landmark(LandmarkName.LEFT_EYE, -0.032, eyesY),
            landmark(LandmarkName.RIGHT_EYE, 0.032, eyesY),
            landmark(LandmarkName.NOSE, 0.0, noseY, 0.03),
            landmark(LandmarkName.LEFT_MOUTH, -0.02, mouthY, 0.02),
            landmark(LandmarkName.RIGHT_MOUTH, 0.02, mouthY, 0.02),
            landmark(LandmarkName.LEFT_EAR, -0.08, eyesY),
            landmark(LandmarkName.RIGHT_EAR, 0.08, eyesY),
            landmark(LandmarkName.LEFT_HEEL, 0.0, heelY),
            landmark(LandmarkName.RIGHT_HEEL, 0.0, heelY),
        )
    }

    // ------------------------------------------------------------------
    // The 3D measurement
    // ------------------------------------------------------------------

    @Test
    fun `fits the crown and returns a metric crown-to-heel height`() {
        val estimate = WorldHeight.measure(standingFigure())

        requireNotNull(estimate)
        assertEquals(1.75 + WorldHeight.CALIBRATION_OFFSET_M, estimate.heightM, 1e-9)
        assertEquals(0.23, estimate.headM, 1e-9)
        assertEquals(0.0, estimate.crown.y, 1e-9)
        assertEquals(1.75, estimate.contact.y, 1e-9)
        assertTrue(
            estimate.contactName == LandmarkName.LEFT_HEEL ||
                estimate.contactName == LandmarkName.RIGHT_HEEL,
        )
    }

    @Test
    fun `the validation subject's 160_0 cm stature anchors heel to crown`() {
        // The anatomy check behind the Friday study: with the crown at the top
        // of a 160.0 cm figure and the heel on the floor, the metric span
        // reproduces the tape truth — the model's shortfall comes from its
        // scale, not from where the anchors are placed.
        val estimate = WorldHeight.measure(standingFigure(heightM = 1.60))

        requireNotNull(estimate)
        assertEquals(1.60 + WorldHeight.CALIBRATION_OFFSET_M, estimate.heightM, 1e-9)
        assertTrue(
            estimate.contactName == LandmarkName.LEFT_HEEL ||
                estimate.contactName == LandmarkName.RIGHT_HEEL,
        )
    }

    @Test
    fun `the same pose works when world-y points up`() {
        val estimate = WorldHeight.measure(standingFigure(ySign = -1.0))

        requireNotNull(estimate)
        assertEquals(1.75 + WorldHeight.CALIBRATION_OFFSET_M, estimate.heightM, 1e-9)
        assertEquals(0.23, estimate.headM, 1e-9)
        assertEquals(0.0, estimate.crown.y, 1e-9)
        assertEquals(-1.75, estimate.contact.y, 1e-9)
    }

    @Test
    fun `height is the full 3D distance, not just the vertical delta`() {
        val base = standingFigure().filter {
            it.name != LandmarkName.LEFT_HEEL && it.name != LandmarkName.RIGHT_HEEL
        }
        val offsetHeels = listOf(
            landmark(LandmarkName.LEFT_HEEL, 0.10, 1.75, 0.20),
            landmark(LandmarkName.RIGHT_HEEL, 0.10, 1.75, 0.20),
        )

        val estimate = WorldHeight.measure(base + offsetHeels)

        requireNotNull(estimate)
        val expected = sqrt(0.10 * 0.10 + 1.75 * 1.75 + 0.20 * 0.20)
        assertEquals(expected + WorldHeight.CALIBRATION_OFFSET_M, estimate.heightM, 1e-9)
        assertTrue(estimate.heightM > 1.75)
    }

    @Test
    fun `falls back to interpupillary distance when only the eyes are visible`() {
        val headM = 0.235
        val eyeHalf = AppConstants.EYE_SPACING_TO_HEAD_HEIGHT * headM / 2.0
        val eyesY = AppConstants.FACE_DEPTH_EYES * headM
        val pose = listOf(
            landmark(LandmarkName.LEFT_EYE, -eyeHalf, eyesY),
            landmark(LandmarkName.RIGHT_EYE, eyeHalf, eyesY),
            landmark(LandmarkName.LEFT_EAR, -0.08, eyesY),
            landmark(LandmarkName.RIGHT_EAR, 0.08, eyesY),
            landmark(LandmarkName.LEFT_HEEL, 0.0, 1.75),
            landmark(LandmarkName.RIGHT_HEEL, 0.0, 1.75),
        )

        val estimate = WorldHeight.measure(pose)

        requireNotNull(estimate)
        assertEquals(1.75 + WorldHeight.CALIBRATION_OFFSET_M, estimate.heightM, 0.01)
        assertEquals(headM, estimate.headM, 0.01)
    }

    @Test
    fun `a missing heel falls back to the toe and keeps the chosen anchor`() {
        val pose = standingFigure().filter {
            it.name != LandmarkName.LEFT_HEEL && it.name != LandmarkName.RIGHT_HEEL
        } + landmark(LandmarkName.LEFT_FOOT_INDEX, 0.0, 1.76, 0.0)

        val estimate = WorldHeight.measure(pose)

        requireNotNull(estimate)
        assertEquals(LandmarkName.LEFT_FOOT_INDEX, estimate.contactName)
        assertEquals(1.76 + WorldHeight.CALIBRATION_OFFSET_M, estimate.heightM, 1e-9)
    }

    @Test
    fun `no visible ground contact returns null`() {
        val pose = standingFigure().filter {
            it.name != LandmarkName.LEFT_HEEL && it.name != LandmarkName.RIGHT_HEEL
        }

        assertNull(WorldHeight.measure(pose))
    }

    @Test
    fun `a low-confidence heel does not become the ground contact`() {
        val pose = standingFigure().map {
            if (it.name == LandmarkName.LEFT_HEEL || it.name == LandmarkName.RIGHT_HEEL) {
                it.copy(likelihood = 0.1f)
            } else {
                it
            }
        }

        assertNull(WorldHeight.measure(pose))
    }

    @Test
    fun `a face without eyes or a fitted head cannot anchor the crown`() {
        val pose = standingFigure().filter {
            it.name != LandmarkName.LEFT_EYE &&
                it.name != LandmarkName.RIGHT_EYE &&
                it.name != LandmarkName.LEFT_MOUTH &&
                it.name != LandmarkName.RIGHT_MOUTH
        }

        assertNull(WorldHeight.measure(pose))
    }

    @Test
    fun `non-finite world coordinates are ignored`() {
        val pose = standingFigure().map {
            if (it.name == LandmarkName.NOSE) it.copy(x = Double.NaN) else it
        }

        // The four remaining face samples still fit the crown.
        val estimate = WorldHeight.measure(pose)
        requireNotNull(estimate)
        assertEquals(1.75 + WorldHeight.CALIBRATION_OFFSET_M, estimate.heightM, 1e-9)
    }

    // ------------------------------------------------------------------
    // Calibration against the A4 ground truth
    // ------------------------------------------------------------------

    @Test
    fun `correction factor is the A4 height divided by the world height`() {
        val calibration = WorldHeight.calibrate(worldHeightM = 1.70, a4HeightCm = 175.0)

        requireNotNull(calibration)
        assertEquals(1.70, calibration.worldHeightM, 1e-9)
        assertEquals(1.75, calibration.a4HeightM, 1e-9)
        assertEquals(1.75 / 1.70, calibration.correctionFactor, 1e-9)
        assertTrue(calibration.correctionFactor > 1.0)
    }

    @Test
    fun `a model over-estimate produces a factor below one`() {
        val calibration = WorldHeight.calibrate(worldHeightM = 1.80, a4HeightCm = 175.0)

        requireNotNull(calibration)
        assertEquals(175.0 / 180.0, calibration.correctionFactor, 1e-9)
        assertTrue(calibration.correctionFactor < 1.0)
    }

    @Test
    fun `non-finite or non-positive calibration inputs are refused`() {
        assertNull(WorldHeight.calibrate(Double.NaN, 175.0))
        assertNull(WorldHeight.calibrate(1.70, Double.NaN))
        assertNull(WorldHeight.calibrate(0.0, 175.0))
        assertNull(WorldHeight.calibrate(1.70, 0.0))
        assertNull(WorldHeight.calibrate(-1.70, 175.0))
    }

    // ------------------------------------------------------------------
    // The point primitive
    // ------------------------------------------------------------------

    @Test
    fun `world points use Euclidean distance`() {
        val a = WorldPoint(0.0, 0.0, 0.0)
        val b = WorldPoint(0.3, 0.4, 1.2)

        assertEquals(sqrt(0.09 + 0.16 + 1.44), a.distanceTo(b), 1e-12)
        assertEquals(0.0, a.distanceTo(a), 0.0)
    }
}
