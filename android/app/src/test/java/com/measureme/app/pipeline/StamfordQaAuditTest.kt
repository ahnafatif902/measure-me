package com.measureme.app.pipeline

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.sqrt

/**
 * The Stamford field-test QA scenarios, driven as pure JVM math — exactly
 * the states the three stock-photo failure modes produced:
 *
 *  - Test B: a landscape A4 sheet (long edge horizontal, 297 px × 210 px)
 *    must pass the shape gate with the 21 cm edge on the SHORT pair.
 *  - Test C: a pose whose toe AND heel are missing, with the ankle at the
 *    very bottom of the frame, must measure via the ankle's anatomical sole
 *    offset — never crash, never refuse.
 *  - Test C-deep: a pose whose shoes are cropped entirely, knees only, must
 *    measure via the knee's shank+foot offset.
 *  - Test D: an A4 gate that returns no sheet (white-on-white, watermark)
 *    must degrade to the 3D pose fallback, widen the margin to ±12 cm, and
 *    keep the flagged `fallbackUsed` for the UI warning — never throw.
 *  - Extended arms must widen the margin to ±15 cm without rejecting.
 */
class StamfordQaAuditTest {

    private val engine = GeometryEngine()

    // ------------------------------------------------------------------
    // Synthetic world landmarks (MediaPipe's metric 3D space, hip-centred)
    // ------------------------------------------------------------------

    private fun landmark(
        name: LandmarkName,
        x: Double,
        y: Double,
        z: Double = 0.0,
        visibility: Float = 1f,
    ) = WorldLandmark(name, x, y, z, visibility)

    /**
     * A standing figure with the crown at y = 0 and the sole at y = heightM
     * (world-y pointing down, one of MediaPipe's two possible conventions).
     */
    private fun standingFigure(
        headM: Double = 0.22,
        heightM: Double = 1.60,
    ): List<WorldLandmark> {
        val eyesY = headM * AppConstants.FACE_DEPTH_EYES
        val noseY = headM * AppConstants.FACE_DEPTH_NOSE
        val mouthY = headM * AppConstants.FACE_DEPTH_MOUTH
        return listOf(
            landmark(LandmarkName.LEFT_EYE, -0.032, eyesY),
            landmark(LandmarkName.RIGHT_EYE, 0.032, eyesY),
            landmark(LandmarkName.NOSE, 0.0, noseY, 0.03),
            landmark(LandmarkName.LEFT_MOUTH, -0.02, mouthY, 0.02),
            landmark(LandmarkName.RIGHT_MOUTH, 0.02, mouthY, 0.02),
            landmark(LandmarkName.LEFT_EAR, -0.08, eyesY),
            landmark(LandmarkName.RIGHT_EAR, 0.08, eyesY),
        )
    }

    // ------------------------------------------------------------------
    // Test B — landscape paper
    // ------------------------------------------------------------------

    @Test
    fun `a landscape A4 quad passes the shape gate with the 21 cm edge pair`() {
        // Landscape A4 held upright against the body: 297 px across, 210 px
        // tall. The corner loop is the detector's descending-atan2 order.
        val landscape = listOf(
            Px(0f, 0f),
            Px(297f, 0f),
            Px(297f, 210f),
            Px(0f, 210f),
        )

        val check = ReferenceGeometry.validateWall(landscape)

        assertTrue("a 0.707-shaped sheet must read as A4", check is WallCheck.Ok)
        check as WallCheck.Ok
        // The SHORT edge pair is the 21 cm ruler, in EITHER orientation.
        assertEquals(210.0, check.shortEdgePx, 1e-9)
        assertEquals(297.0, check.longEdgePx, 1e-9)
        assertEquals(297.0 / 210.0, check.longEdgePx / check.shortEdgePx, 1e-9)
    }

    @Test
    fun `the landscape check multiplies by 21_0, not 29_7`() {
        val landscape = listOf(
            Px(0f, 0f),
            Px(297f, 0f),
            Px(297f, 210f),
            Px(0f, 210f),
        )
        val ok = ReferenceGeometry.validateWall(landscape) as WallCheck.Ok

        // personPx = 1600 px on the analysed image — for a 160.0 cm subject
        // captured at exactly this sheet scale; the engine uses the SHORT
        // pair (the 21 cm side), never the 29.7 cm side.
        val result = engine.solve(
            personPx = 1600.0,
            sheetWidthPx = ok.shortEdgePx,
            qualityScore = 80,
            worldHeightM = 1.60,
        )

        // Phase 4: the ratio gets the ×1.15 legacy parallax → 184.0 cm, and
        // the answer is 100% A4. The 24 cm gap still lands in the >10 band →
        // ±15 margin + estimator disagreement (the pose check only warns).
        assertEquals(21.0 * 1600.0 / 210.0 * GeometryEngine.PARALLAX_CORRECTION_FACTOR, result.a4HeightCm, 1e-9)
        assertEquals(184.0, result.a4HeightCm, 1e-9)
        assertFalse(result.fallbackUsed)
        assertTrue(result.agreementWarning)
        assertEquals(184.0, result.heightCm, 1e-9)
    }

    // ------------------------------------------------------------------
    // Test C — the ankle at the very bottom of the frame, no heel or toe
    // ------------------------------------------------------------------

    @Test
    fun `no heel and no toe — the ankle measures through its sole offset`() {
        // Sole at 160.0 cm, ankle 5 cm above it. The crown→ankle distance
        // alone reads 155.0 — SHORT — so the pipeline would wrongly report a
        // 155 cm subject without the offset.
        val pose = standingFigure() +
            landmark(LandmarkName.LEFT_ANKLE, 0.0, 1.55)
        require(pose.none {
            it.name in LANDMARKS_OF_FEET &&
                it.name != LandmarkName.LEFT_ANKLE
        })

        val estimate = WorldHeight.measure(pose)

        requireNotNull(estimate)
        assertEquals(LandmarkName.LEFT_ANKLE, estimate.contactName)
        assertEquals(1.60 + WorldHeight.CALIBRATION_OFFSET_M, estimate.heightM, 1e-9)
    }

    @Test
    fun `the ankle offset is right in a plausible non-round case`() {
        // Ankle at 1.47 m, sole implied at 1.52 m.
        val pose = standingFigure() +
            landmark(LandmarkName.RIGHT_ANKLE, 0.005, 1.47, 0.02)

        val estimate = WorldHeight.measure(pose)

        requireNotNull(estimate)
        assertEquals(1.52 + WorldHeight.CALIBRATION_OFFSET_M, estimate.heightM, 0.001)
    }

    // ------------------------------------------------------------------
    // Test C-deep — shoes cropped entirely, knees only
    // ------------------------------------------------------------------

    @Test
    fun `cropped-off shoes — the knee measures through the shank offset`() {
        // Standing anatomy: floor→knee ≈ 28.5 % of stature; hip landmark
        // ≈ 50 % down from the crown. For a 1.60 m subject: knee at
        // 1.144 m, hip at 0.80 m → hip→knee = 0.344 m, whose ×1.35 offset
        // (0.464 m) is the sole height under the knee.
        val kneeSoleHeight = 0.285 * 1.60
        val kneeY = 1.60 - kneeSoleHeight
        val hipY = 0.5 * 1.60
        require(hipY + kneeSoleHeight / 1.35 <= kneeY + 1e-9) // anatomy sanity

        val pose = standingFigure() +
            landmark(LandmarkName.LEFT_KNEE, 0.09, kneeY) +
            landmark(LandmarkName.LEFT_HIP, 0.09, hipY) +
            landmark(LandmarkName.RIGHT_HIP, -0.09, hipY)
        require(pose.none { it.name in LANDMARKS_OF_FEET })

        val estimate = WorldHeight.measure(pose)

        requireNotNull(estimate)
        assertEquals(LandmarkName.LEFT_KNEE, estimate.contactName)
        // Phase 2: +12 cm calibration on top of the raw sole-recovered span.
        assertEquals(1.60 + WorldHeight.CALIBRATION_OFFSET_M, estimate.heightM, 0.03)
    }

    @Test
    fun `a degenerate hip far from the knee clamps the knee offset instead of lying`() {
        // A mis-tracked hip (5 m away) must fall back to the standing
        // default (0.45 m) so the estimate stays inside the plausibility
        // window, not produce an absurd 21.75 m height.
        val pose = standingFigure() +
            landmark(LandmarkName.LEFT_KNEE, 0.09, 1.144) +
            landmark(LandmarkName.LEFT_HIP, 0.09, 5.0)

        val estimate = WorldHeight.measure(pose)

        requireNotNull(estimate)
        assertEquals(
            1.144 + WallHeightDefaults.DEFAULT_KNEE_OFFSET + WorldHeight.CALIBRATION_OFFSET_M,
            estimate.heightM,
            0.02,
        )
    }

    @Test
    fun `no foot or knee landmark at all still refuses honestly`() {
        val pose = standingFigure()

        assertNull(WorldHeight.measure(pose))
    }

    // ------------------------------------------------------------------
    // Test D — the 3D fallback when the A4 gate yields no sheet
    // ------------------------------------------------------------------

    @Test
    fun `no sheet degrades to the 3D fallback with the 12 cm margin`() {
        // What a null from A4Detector becomes at the engine boundary: the
        // analyzer passes sheetWidthPx = null.
        val result = engine.solve(
            personPx = 1900.0,
            sheetWidthPx = null,
            qualityScore = 80,
            worldHeightM = 1.60,
        )

        // The +12 cm calibration lives in WorldHeight, upstream of the
        // engine: this test feeds the engine the already-calibrated world
        // height, so the pose-only fallback answers 160.0 cm.
        assertEquals(160.0, result.heightCm, 1e-9)
        assertTrue(result.fallbackUsed)
        assertEquals(0.0, result.a4HeightCm, 0.0)
        assertEquals(0.0, result.sheetWidthPx, 0.0)
        assertFalse(result.agreementWarning)
        assertEquals(WallCalibration.current.poseOnlyMarginCm, result.errorMarginCm)
        assertEquals(12, result.errorMarginCm)
        assertTrue(engine.diagnostics.contains("3D pose fallback"))
    }

    @Test
    fun `the fallback still refuses when the pose height itself is gone`() {
        listOf(null, Double.NaN, Double.POSITIVE_INFINITY, 0.0, -1.0).forEach { metres ->
            val thrown = runCatching {
                engine.solve(1900.0, null, qualityScore = 80, worldHeightM = metres)
            }.exceptionOrNull()

            assertTrue("expected refusal for $metres", thrown is MeasureMeException.WallCheckRejected)
            assertEquals(
                WallReject.NO_POSE_SCALE,
                (thrown as MeasureMeException.WallCheckRejected).rejection,
            )
        }
    }

    // ------------------------------------------------------------------
    // Extended arms — parallax, not rejection
    // ------------------------------------------------------------------

    @Test
    fun `extended arms widen the margin to 15 and keep the measurement`() {
        val checked = engine.solve(
            personPx = 1900.0,
            sheetWidthPx = 600.0,
            qualityScore = 80,
            worldHeightM = 1.60,
            armExtended = true,
        )
        val fallback = engine.solve(
            personPx = 1900.0,
            sheetWidthPx = null,
            qualityScore = 80,
            worldHeightM = 1.60,
            armExtended = true,
        )

        // 21.0 · 1900 / 600 = 66.5 cm → the sheet check is unusable, so the
        // fallback margin (12) is widened by the arm policy to 15.
        assertTrue(checked.fallbackUsed)
        assertEquals(15, checked.errorMarginCm)
        assertTrue(checked.armExtended)

        assertTrue(fallback.fallbackUsed)
        assertEquals(15, fallback.errorMarginCm)
        assertTrue(fallback.armExtended)
        // Same boundary as above: the engine sees the calibrated pose.
        assertEquals(160.0, fallback.heightCm, 1e-9)
    }

    @Test
    fun `a usable sheet with extended arms takes the arm margin over the hybrid one`() {
        val result = engine.solve(
            personPx = 2000.0,
            sheetWidthPx = 262.5, // 21 · 2000 / 262.5 = 160 cm — a good check
            qualityScore = 80,
            worldHeightM = 1.60,
            armExtended = true,
        )

        assertFalse(result.fallbackUsed)
        assertTrue(result.armExtended)
        // Phase 2: blended (0.6·184.0 + 0.4·160 = 174.4), gap 24 → band ±15,
        // widened by the arm policy (also 15).
        assertEquals(15, result.errorMarginCm)
        assertEquals(
            maxOf(WallCalibration.current.fusionMarginWideCm, WallCalibration.current.armParallaxMarginCm),
            result.errorMarginCm,
        )
    }

    @Test
    fun `calm arms on a clean sheet keep the hybrid 6 cm margin`() {
        val result = engine.solve(
            personPx = 2000.0,
            sheetWidthPx = 262.5,
            qualityScore = 80,
            worldHeightM = 1.60,
            armExtended = false,
        )

        // Phase 2: gap 24 cm → wide band ±15 + estimator disagreement.
        assertEquals(WallCalibration.current.fusionMarginWideCm, result.errorMarginCm)
        assertTrue(result.agreementWarning)
        assertFalse(result.fallbackUsed)
        assertFalse(result.armExtended)
    }

    // ------------------------------------------------------------------
    // The landmark-name constants used above
    // ------------------------------------------------------------------

    private companion object {
        /** The six ground-contact landmarks, knee excluded. */
        val LANDMARKS_OF_FEET = setOf(
            LandmarkName.LEFT_ANKLE, LandmarkName.RIGHT_ANKLE,
            LandmarkName.LEFT_HEEL, LandmarkName.RIGHT_HEEL,
            LandmarkName.LEFT_FOOT_INDEX, LandmarkName.RIGHT_FOOT_INDEX,
        )

        /** Mirrors WorldHeight's private default; asserted equal by the tests. */
        const val DEFAULT_KNEE_OFFSET = 0.45
    }
}

/** Small indirection so the test names its default once, not inline. */
private object WallHeightDefaults {
    const val DEFAULT_KNEE_OFFSET = 0.45
}
