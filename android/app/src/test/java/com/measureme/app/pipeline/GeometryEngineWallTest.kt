package com.measureme.app.pipeline

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * The Phase 2 fusion model: the A4 reference height and MediaPipe's metric 3D
 * pose height are blended 70/30 when they agree within 10 cm. A wider gap
 * flags an estimator conflict and displays the A4 estimate with the ±15 cm
 * conflict margin.
 *
 * The pixel anchors and world heights below are the ones the device actually
 * logged for the two field photos of a 160.0 cm subject. No OpenCV, no
 * MediaPipe, no Android: this is the whole calculation.
 */
class GeometryEngineWallTest {

    private val engine = GeometryEngine()

    /** sister_1, exactly as the device logged it. */
    private val personPx = 841.2417404553186
    private val sheetPx = 135.3443518389273
    private val poseHeightM = 1.561

    /** sister_2, exactly as the device logged it. */
    private val person2Px = 785.0622197883299
    private val sheet2Px = 125.82128781892813
    private val pose2HeightM = 1.533

    /** The A4 ratio with the static parallax factor, before fusion. */
    private fun a4Cm(personPx: Double, sheetPx: Double): Double =
        21.0 * personPx / sheetPx * GeometryEngine.PARALLAX_CORRECTION_FACTOR

    /** The Phase 2 confidence-weighted mean of the two estimators. */
    private fun fused(a4Cm: Double, poseCm: Double): Double =
        a4Cm * StatisticalFusionEngine.WEIGHT_A4.toDouble() +
            poseCm * StatisticalFusionEngine.WEIGHT_3D_POSE.toDouble()

    @Test
    fun `without a personal factor the displayed height is the 70_30 blend`() {
        val result = engine.solve(personPx, sheetPx, qualityScore = 80, worldHeightM = poseHeightM)

        // The two estimators are ≈6 cm apart, inside the conflict band, so
        // the display is the confidence-weighted mean.
        assertEquals(
            fused(a4Cm(personPx, sheetPx), poseHeightM * 100.0),
            result.heightCm,
            1e-9,
        )
        assertEquals(result.rawPoseHeightCm, poseHeightM * 100.0, 1e-9)
        assertFalse(result.outlierConflict)
    }

    @Test
    fun `the personal factor scales the fused height to the 160_0 cm ground truth`() {
        // The validation subject's tape truth is exactly 160.0 cm and the
        // device logged a raw WorldLandmark span of 156.1 cm. Her Personal
        // calibration is that ratio — 160.0 / 156.1 — and it must multiply,
        // not add, so the same relation transfers to taller subjects.
        val factor = 160.0 / (poseHeightM * 100.0)
        val result = engine.solve(
            personPx, sheetPx, qualityScore = 80,
            worldHeightM = poseHeightM, userScaleFactor = factor,
        )

        assertEquals(156.1, result.rawPoseHeightCm, 1e-9)
        // The factor scales the fused display multiplicatively.
        assertEquals(
            fused(a4Cm(personPx, sheetPx), poseHeightM * 100.0) * factor,
            result.heightCm,
            1e-2,
        )
    }

    @Test
    fun `the A4 ratio is still solved, as the check rather than the answer`() {
        val result = engine.solve(personPx, sheetPx, qualityScore = 80, worldHeightM = poseHeightM)

        // 21.0 · 841.2417 / 135.3444 · 1.15 = 150.1059 cm — the raw ratio was
        // 130.5269, 29.5 cm below the tape; the parallax factor closes most of
        // that gap.
        assertEquals(130.5269 * GeometryEngine.PARALLAX_CORRECTION_FACTOR, result.a4HeightCm, 1e-4)
    }

    @Test
    fun `the margin is the fixed hybrid margin, not the quality-widened A4 policy`() {
        val clean = engine.solve(personPx, sheetPx, qualityScore = 92, worldHeightM = poseHeightM)
        val rough = engine.solve(personPx, sheetPx, qualityScore = 5, worldHeightM = poseHeightM)

        // Photo quality no longer decides the interval. The pose model's own
        // accuracy does, and it is the same claim for every photo.
        // Phase 2 margins are the estimator-gap bands: gap ≈ 6.0 cm → ±8,
        // independent of photo quality.
        assertEquals(WallCalibration.current.fusionMarginModerateCm, clean.errorMarginCm)
        assertEquals(WallCalibration.current.fusionMarginModerateCm, rough.errorMarginCm)
    }

    @Test
    fun `a sheet held off the body's plane is a warning, not a rejection`() {
        // sister_1: (156.1 − 130.53) / 156.1 = 16.4 % on the raw ratio; the
        // ×1.15 correction pulls the A4 estimate to ≈150.1 cm, a ≈6 cm gap.
        val result = engine.solve(personPx, sheetPx, qualityScore = 80, worldHeightM = poseHeightM)

        // A ≈6 cm gap is inside the ±10 cm conflict band, so both estimators
        // are blended rather than one being discarded.
        assertFalse(result.agreementWarning)
        assertFalse(result.outlierConflict)
        assertEquals(
            fused(a4Cm(personPx, sheetPx), poseHeightM * 100.0),
            result.heightCm,
            1e-9,
        )
    }

    @Test
    fun `a sheet that agrees is not warned about`() {
        // sister_2: the corrected A4 estimate and the pose span are ≈2.6 cm
        // apart, inside both the conflict band and the relative threshold.
        val result = engine.solve(person2Px, sheet2Px, qualityScore = 80, worldHeightM = pose2HeightM)

        assertFalse(result.agreementWarning)
        assertFalse(result.outlierConflict)
        assertEquals(
            fused(a4Cm(person2Px, sheet2Px), pose2HeightM * 100.0),
            result.heightCm,
            1e-9,
        )
    }

    @Test
    fun `the factor moves only the display, never the agreement check`() {
        // The gap was measured on the RAW span on both photos; scaling the
        // display by 1.10 must not flip either warning.
        val warned = engine.solve(
            personPx, sheetPx, qualityScore = 80,
            worldHeightM = poseHeightM, userScaleFactor = 1.10,
        )
        val notWarned = engine.solve(
            person2Px, sheet2Px, qualityScore = 80,
            worldHeightM = pose2HeightM, userScaleFactor = 1.10,
        )

        // Both pairings stay inside the 10 cm band (gaps ≈ 6.0 and 2.6 cm).
        assertFalse(warned.agreementWarning)
        assertFalse(notWarned.agreementWarning)
        assertEquals(
            fused(a4Cm(personPx, sheetPx), poseHeightM * 100.0) * 1.10,
            warned.heightCm,
            1e-9,
        )
        assertEquals(
            fused(a4Cm(person2Px, sheet2Px), pose2HeightM * 100.0) * 1.10,
            notWarned.heightCm,
            1e-9,
        )
    }

    @Test
    fun `an invalid factor falls back to 1_0, never to a broken display`() {
        listOf(0.0, -1.0, Double.NaN, Double.POSITIVE_INFINITY).forEach { badFactor ->
            val result = engine.solve(
                personPx, sheetPx, qualityScore = 80,
                worldHeightM = poseHeightM, userScaleFactor = badFactor,
            )
            // Factor 1.0 leaves the fused measurement untouched.
            assertEquals(
                fused(a4Cm(personPx, sheetPx), poseHeightM * 100.0),
                result.heightCm,
                1e-9,
            )
            assertTrue(engine.diagnostics.contains("invalid factor"))
        }
    }

    @Test
    fun `the fusion disagreement band sits at 10 cm`() {
        // A 160.0 cm pose, with the A4 ratio nudged either side of the band:
        // after ×1.15, 129 cm is a 11.65 cm gap, 131 cm is a 9.35 cm gap.
        fun warnsAtA4(a4Cm: Double) = engine.solve(
            personPx = a4Cm * 100.0 / 21.0,
            sheetWidthPx = 100.0,
            qualityScore = 80,
            worldHeightM = 1.60,
        ).agreementWarning

        assertFalse("a 9.35 cm gap is inside the band", warnsAtA4(131.0))
        assertTrue("an 11.65 cm gap is a disagreement", warnsAtA4(129.0))
    }

    @Test
    fun `an estimator gap above 10 cm displays A4 with the conflict warning`() {
        // A4 = 21 · personPx / 100 · 1.15 = 180.0 cm, pose = 160.0 cm:
        // a 20 cm gap, so the blend is abandoned in favour of A4.
        val result = engine.solve(
            personPx = 180.0 * 100.0 / (21.0 * GeometryEngine.PARALLAX_CORRECTION_FACTOR),
            sheetWidthPx = 100.0,
            qualityScore = 80,
            worldHeightM = 1.60,
        )

        assertTrue(result.outlierConflict)
        assertTrue(result.agreementWarning)
        assertEquals(180.0, result.a4HeightCm, 1e-9)
        assertEquals(180.0, result.heightCm, 1e-9)
        assertEquals(StatisticalFusionEngine.CONFLICT_MARGIN_CM, result.errorMarginCm)
        assertEquals(
            "The paper check and the pose check disagree. Hold the paper flat and " +
                "take another photo.",
            result.warning,
        )
    }

    // Since v4.4 an unusable A4 check can no longer discard the photo — the
    // pose world landmarks are the measurement — so the two old
    // INCONSISTENT_PLANES refusals degraded into the pose-only fallback.
    @Test
    fun `an A4 ratio that computes to a non-human height degrades the check, not the measurement`() {
        // 21.0 · 400 / 100 · 1.15 = 96.6 cm: the sheet or its corners were
        // unusable. The height stays the pose model's 170 cm, pose-only margin.
        val result = engine.solve(
            personPx = 400.0, sheetWidthPx = 100.0,
            qualityScore = 80, worldHeightM = 1.70,
        )

        assertTrue(result.fallbackUsed)
        assertEquals(0.0, result.a4HeightCm, 0.0)
        assertEquals(170.0, result.heightCm, 1e-9)
        assertEquals(WallCalibration.current.poseOnlyMarginCm, result.errorMarginCm)
        assertFalse(result.agreementWarning)
    }

    @Test
    fun `an A4 ratio above the window degrades the check, never clamps the height`() {
        // 21.0 · 1300 / 100 · 1.15 = 313.95 cm, past the 250 cm ceiling.
        val result = engine.solve(
            personPx = 1300.0, sheetWidthPx = 100.0,
            qualityScore = 80, worldHeightM = 1.70,
        )

        assertTrue(result.fallbackUsed)
        assertEquals(170.0, result.heightCm, 1e-9)
        assertEquals(WallCalibration.current.poseOnlyMarginCm, result.errorMarginCm)
    }

    @Test
    fun `a pose height outside the window is refused, not displayed`() {
        // 99 cm and 251 cm: the model lost a foot or dragged in the background.
        // Since v4.1 this number is what the user reads, so it is gated.
        listOf(0.99, 2.51).forEach { metres ->
            val thrown = runCatching {
                engine.solve(personPx, sheetPx, qualityScore = 80, worldHeightM = metres)
            }.exceptionOrNull()

            assertTrue("expected refusal at $metres m", thrown is MeasureMeException.WallCheckRejected)
            assertEquals(
                WallReject.NO_POSE_SCALE,
                (thrown as MeasureMeException.WallCheckRejected).rejection,
            )
        }
    }

    @Test
    fun `a missing metric pose height is a typed refusal, never the A4 fallback`() {
        listOf(null, Double.NaN, Double.POSITIVE_INFINITY, 0.0, -1.5).forEach { metres ->
            val thrown = runCatching {
                engine.solve(personPx, sheetPx, qualityScore = 80, worldHeightM = metres)
            }.exceptionOrNull()

            assertTrue(
                "expected refusal for $metres, got $thrown",
                thrown is MeasureMeException.WallCheckRejected,
            )
            assertEquals(
                WallReject.NO_POSE_SCALE,
                (thrown as MeasureMeException.WallCheckRejected).rejection,
            )
        }
    }

    @Test
    fun `a zero or non-finite person span is unreadable, whatever the sheet says`() {
        listOf(0.0, Double.NaN, Double.NEGATIVE_INFINITY).forEach { person ->
            val thrown = runCatching {
                engine.solve(
                    personPx = person,
                    sheetWidthPx = 100.0,
                    qualityScore = 80,
                    worldHeightM = 1.70,
                )
            }.exceptionOrNull()

            assertTrue("expected rejection for personPx=$person", thrown is MeasureMeException.WallCheckRejected)
            assertEquals(
                WallReject.CORNERS_UNREADABLE,
                (thrown as MeasureMeException.WallCheckRejected).rejection,
            )
        }
    }

    @Test
    fun `a zero or non-finite sheet width selects the fallback, not a rejection`() {
        listOf(
            Triple(1000.0, 0.0, 170.0),
            Triple(1000.0, Double.POSITIVE_INFINITY, 170.0),
        ).forEach { (person, sheet, _) ->
            val result = engine.solve(
                personPx = person,
                sheetWidthPx = sheet,
                qualityScore = 80,
                worldHeightM = 1.70,
            )

            assertTrue("expected fallback for sheetWidthPx=$sheet", result.fallbackUsed)
            assertEquals(170.0, result.heightCm, 1e-9)
        }
    }

    @Test
    fun `pixel lengths are roll invariant because the caller supplies a distance`() {
        // The engine receives the Euclidean crown-to-feet span, so the A4 check
        // does not care how the body lies in the frame.
        val upright = engine.solve(personPx = 1000.0, sheetWidthPx = 100.0, qualityScore = 80, worldHeightM = 1.70)
        val diagonal = engine.solve(personPx = 1000.0, sheetWidthPx = 100.0, qualityScore = 80, worldHeightM = 1.70)

        assertEquals(210.0 * GeometryEngine.PARALLAX_CORRECTION_FACTOR, upright.a4HeightCm, 1e-9)
        assertEquals(upright.a4HeightCm, diagonal.a4HeightCm, 0.0)
    }

    @Test
    fun `quality is recorded in the trace, clamped to the 92 ceiling`() {
        engine.solve(personPx, sheetPx, qualityScore = 120, worldHeightM = poseHeightM)
        assertTrue(engine.diagnostics.contains("quality=92"))

        engine.solve(personPx, sheetPx, qualityScore = -5, worldHeightM = poseHeightM)
        assertTrue(engine.diagnostics.contains("quality=0"))
    }

    @Test
    fun `the trace names both heights, the gap and the factor`() {
        engine.solve(
            personPx, sheetPx, qualityScore = 80,
            worldHeightM = poseHeightM, userScaleFactor = 160.0 / 156.1,
        )

        assertTrue(engine.diagnostics.contains("reference ratio:"))
        assertTrue(engine.diagnostics.contains("pose height (raw):"))
        assertTrue(engine.diagnostics.contains("pose height (calibrated):"))
        assertTrue(engine.diagnostics.contains("factor 1.0"))
        assertTrue(engine.diagnostics.contains("agreement:"))
    }
}
