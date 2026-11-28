package com.measureme.app.pipeline

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Phase 2 fusion contract: a 70/30 confidence-weighted mean while the two
 * estimators agree within 10 cm, and an explicit OutlierConflict fallback to
 * the A4 estimate (with a ±15 cm margin) when they do not.
 */
class StatisticalFusionEngineTest {

    private val engine = StatisticalFusionEngine()

    private fun fused(a4Cm: Double, poseCm: Double) =
        engine.fuse(a4Cm = a4Cm, poseCm = poseCm)

    @Test
    fun `the provisional confidence weights are 70 and 30 percent`() {
        assertEquals(0.70f, StatisticalFusionEngine.WEIGHT_A4)
        assertEquals(0.30f, StatisticalFusionEngine.WEIGHT_3D_POSE)
        assertEquals(
            1.0f,
            StatisticalFusionEngine.WEIGHT_A4 + StatisticalFusionEngine.WEIGHT_3D_POSE,
            1e-7f,
        )
    }

    @Test
    fun `agreeing estimators are blended 70_30`() {
        // 160 × 0.7 + 150 × 0.3 = 112 + 45 = 157.
        val fusion = fused(a4Cm = 160.0, poseCm = 150.0)

        assertEquals(StatisticalFusionEngine.Method.WEIGHTED_MEAN, fusion.method)
        // WEIGHT_A4 / WEIGHT_3D_POSE are floats, so allow their 1e-7
        // representation error through the blend.
        assertEquals(157.0, fusion.heightCm, 1e-5)
        assertEquals(10.0, fusion.gapCm, 1e-9)
        // Exactly 10 cm is the edge of the band, not a conflict; the gap is
        // wider than the 2 cm tight band, so the moderate ±8 margin applies.
        assertEquals(StatisticalFusionEngine.MARGIN_MODERATE_CM, fusion.marginCm)
        assertFalse(fusion.disagreement)
        assertFalse(fusion.outlierConflict)
        assertNull(fusion.warning)
    }

    @Test
    fun `a gap inside the 2 cm tight band keeps the tight margin`() {
        val fusion = fused(a4Cm = 160.0, poseCm = 159.0)

        assertEquals(159.7, fusion.heightCm, 1e-5)
        assertEquals(StatisticalFusionEngine.MARGIN_TIGHT_CM, fusion.marginCm)
        assertFalse(fusion.outlierConflict)
    }

    @Test
    fun `a gap above 10 cm flags OutlierConflict and defaults to A4`() {
        val fusion = fused(a4Cm = 180.0, poseCm = 160.0)

        assertEquals(StatisticalFusionEngine.Method.OUTLIER_CONFLICT, fusion.method)
        assertEquals(180.0, fusion.heightCm, 1e-9)
        assertEquals(StatisticalFusionEngine.CONFLICT_MARGIN_CM, fusion.marginCm)
        assertEquals(15, fusion.marginCm)
        assertEquals(20.0, fusion.gapCm, 1e-9)
        assertTrue(fusion.disagreement)
        assertTrue(fusion.outlierConflict)
        assertEquals(
            "The paper check and the pose check disagree. Hold the paper flat and " +
                "take another photo.",
            fusion.warning,
        )
        assertEquals(StatisticalFusionEngine.OUTLIER_CONFLICT_WARNING, fusion.warning)
    }

    @Test
    fun `an A4-only measurement carries the A4-only margin`() {
        val fusion = engine.fuse(a4Cm = 170.0, poseCm = null)

        assertEquals(StatisticalFusionEngine.Method.A4_ONLY, fusion.method)
        assertEquals(170.0, fusion.heightCm, 1e-9)
        assertEquals(StatisticalFusionEngine.MARGIN_A4_ONLY_CM, fusion.marginCm)
        assertFalse(fusion.outlierConflict)
    }

    @Test
    fun `an unusable A4 reference leaves the pose estimate alone`() {
        val fusion = engine.fuse(a4Cm = 170.0, poseCm = 150.0, a4Usable = false)

        assertEquals(StatisticalFusionEngine.Method.POSE_ONLY, fusion.method)
        assertEquals(150.0, fusion.heightCm, 1e-9)
        assertEquals(StatisticalFusionEngine.MARGIN_POSE_ONLY_CM, fusion.marginCm)
        assertFalse(fusion.outlierConflict)
    }

    @Test
    fun `no estimator produces no measurement and no conflict`() {
        val fusion = engine.fuse(a4Cm = null, poseCm = null)

        assertEquals(StatisticalFusionEngine.Method.NONE, fusion.method)
        assertTrue(fusion.heightCm.isNaN())
        assertFalse(fusion.outlierConflict)
    }

    @Test
    fun `non-finite or non-positive estimates are ignored`() {
        val nanA4 = engine.fuse(a4Cm = Double.NaN, poseCm = 160.0)
        assertEquals(StatisticalFusionEngine.Method.POSE_ONLY, nanA4.method)
        assertEquals(160.0, nanA4.heightCm, 1e-9)

        val zeroPose = engine.fuse(a4Cm = 160.0, poseCm = 0.0)
        assertEquals(StatisticalFusionEngine.Method.A4_ONLY, zeroPose.method)
        assertEquals(160.0, zeroPose.heightCm, 1e-9)

        val negative = engine.fuse(a4Cm = -10.0, poseCm = -20.0)
        assertEquals(StatisticalFusionEngine.Method.NONE, negative.method)
    }

    @Test
    fun `custom weights are normalised rather than trusted blindly`() {
        val equal = StatisticalFusionEngine(weightA4 = 1.0, weightPose = 1.0)
            .fuse(a4Cm = 160.0, poseCm = 150.0)

        assertEquals(155.0, equal.heightCm, 1e-9)
    }
}
