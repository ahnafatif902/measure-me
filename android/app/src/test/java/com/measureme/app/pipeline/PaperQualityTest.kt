package com.measureme.app.pipeline

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * The soft/hard paper check: tier boundaries, the 0..100 score, and the
 * 1.5× margin the SOFT tier buys.
 */
class PaperQualityTest {

    private val engine = GeometryEngine()

    /** The field-photo anchors from GeometryEngineWallTest. */
    private val personPx = 841.2417404553186
    private val sheetPx = 135.3443518389273
    private val poseHeightM = 1.561

    // ------------------------------------------------------------------
    // Tier thresholds
    // ------------------------------------------------------------------

    @Test
    fun `a flat A4 is good at both ends of the band`() {
        assertEquals(PaperQuality.GOOD, PaperCheck.tier(1.40))
        assertEquals(PaperQuality.GOOD, PaperCheck.tier(1.41421356))
        assertEquals(PaperQuality.GOOD, PaperCheck.tier(1.43))
    }

    @Test
    fun `a slightly bent sheet is soft from 1_35 up to but not including 1_40`() {
        assertEquals(PaperQuality.SOFT, PaperCheck.tier(1.35))
        assertEquals(PaperQuality.SOFT, PaperCheck.tier(1.395))
        assertEquals(PaperQuality.SOFT, PaperCheck.tier(1.3999))
    }

    @Test
    fun `anything outside 1_35 to 1_43 is a hard fail`() {
        listOf(1.349, 1.30, 1.20, 1.431, 1.45, 1.65).forEach { ratio ->
            assertEquals("ratio $ratio", PaperQuality.HARD, PaperCheck.tier(ratio))
        }
        assertTrue(PaperCheck.tier(Double.NaN).blocksMeasurement)
        assertTrue(PaperCheck.tier(Double.POSITIVE_INFINITY).blocksMeasurement)
    }

    @Test
    fun `a wallet-shaped ratio is not treated as a curled sheet`() {
        // 1.25 is a wallet: outside the A4 band by design, not a bent A4.
        assertEquals(PaperQuality.GOOD, PaperCheck.forDetectedSheet(1.25))
        assertEquals(PaperQuality.SOFT, PaperCheck.forDetectedSheet(1.36))
        assertEquals(PaperQuality.HARD, PaperCheck.forDetectedSheet(1.50))
    }

    // ------------------------------------------------------------------
    // The 0..100 score
    // ------------------------------------------------------------------

    @Test
    fun `the score peaks on a flat A4 and stays inside its tier band`() {
        assertEquals(100, PaperCheck.score(PaperCheck.A4_LONG_SHORT_RATIO))

        assertTrue(PaperCheck.score(1.40) in 86..100)
        assertTrue(PaperCheck.score(1.43) in 86..100)
        assertTrue(PaperCheck.score(1.35) in 55..85)
        assertTrue(PaperCheck.score(1.395) in 55..85)
        assertTrue(PaperCheck.score(1.30) in 0..54)
        assertTrue(PaperCheck.score(1.60) in 0..54)
    }

    @Test
    fun `a flatter sheet always scores higher`() {
        val scores = listOf(1.35, 1.36, 1.37, 1.38, 1.39, 1.40, 1.41, 1.414)
            .map { PaperCheck.score(it) }

        assertEquals(scores.sorted(), scores)
    }

    @Test
    fun `the soft tier warns with the exact copy and only the soft tier does`() {
        assertNotNull(PaperQuality.SOFT.warning)
        assertEquals(1.5, PaperQuality.SOFT.marginMultiplier, 0.0)
        assertNull(PaperQuality.GOOD.warning)
        assertNull(PaperQuality.HARD.warning)
    }

    // ------------------------------------------------------------------
    // Margin multiplication
    // ------------------------------------------------------------------

    @Test
    fun `the soft tier multiplies the margin by one and a half`() {
        assertEquals(12, PaperCheck.widenedMargin(8, PaperQuality.SOFT))
        assertEquals(15, PaperCheck.widenedMargin(10, PaperQuality.SOFT))
        assertEquals(8, PaperCheck.widenedMargin(8, PaperQuality.GOOD))
    }

    @Test
    fun `a soft sheet widens the displayed margin and shows the warning`() {
        val good = engine.solve(personPx, sheetPx, qualityScore = 80, worldHeightM = poseHeightM)
        val soft = engine.solve(
            personPx, sheetPx, qualityScore = 80, worldHeightM = poseHeightM,
            paperQuality = PaperQuality.SOFT,
        )

        assertEquals(WallCalibration.current.fusionMarginModerateCm, good.errorMarginCm)
        assertEquals(
            PaperCheck.widenedMargin(good.errorMarginCm, PaperQuality.SOFT),
            soft.errorMarginCm,
        )
        assertEquals(PaperQuality.SOFT, soft.paperQuality)
        assertEquals(PaperQuality.SOFT.warning, soft.warning)
        // The height itself is untouched: the sheet is still measured.
        assertEquals(good.heightCm, soft.heightCm, 1e-9)
    }

    @Test
    fun `a hard fail refuses the photo with the curl copy`() {
        val thrown = runCatching {
            engine.solve(
                personPx, sheetPx, qualityScore = 80, worldHeightM = poseHeightM,
                paperQuality = PaperQuality.HARD,
            )
        }.exceptionOrNull()

        assertTrue(thrown is MeasureMeException.WallCheckRejected)
        assertEquals(
            WallReject.PAPER_CURLED,
            (thrown as MeasureMeException.WallCheckRejected).rejection,
        )
    }

    @Test
    fun `a good sheet is unchanged by the paper check`() {
        val result = engine.solve(
            personPx, sheetPx, qualityScore = 80, worldHeightM = poseHeightM,
            paperQuality = PaperQuality.GOOD,
        )

        assertEquals(PaperQuality.GOOD, result.paperQuality)
        assertNull(result.warning)
    }
}
