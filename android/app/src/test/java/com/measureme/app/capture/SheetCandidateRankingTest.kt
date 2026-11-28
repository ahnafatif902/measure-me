package com.measureme.app.capture

import com.measureme.app.pipeline.ReferenceObject
import kotlin.math.abs
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * The rule that has to keep the sheet ahead of the background.
 *
 * Every ratio/area pair below is measured from the two real field photos in
 * `sample-measurements/` at the app's analysis resolution (750 x 1000), so
 * these are the shapes the detector actually had to choose between — not
 * invented ones.
 */
class SheetCandidateRankingTest {

    /** sister_2: the A4 sheet (129 x 179) against a 539 x 144 band of background. */
    @Test
    fun `a4 quad beats a larger background quad`() {
        val sheetError = abs(179.0 / 129.0 - A4_LONG_SHORT_RATIO)
        val bandError = abs(539.0 / 144.0 - A4_LONG_SHORT_RATIO)

        assertTrue(isBetterSheetCandidate(sheetError, 18_396.0, bandError, 15_430.0))
        assertFalse(isBetterSheetCandidate(bandError, 15_430.0, sheetError, 18_396.0))
    }

    /**
     * The adaptive mask's only quad is the whole frame. It is 30x the sheet's
     * area, so "largest wins" picked it; on ratio it loses.
     */
    @Test
    fun `a4 quad beats the whole-frame quad`() {
        val frameError = abs(1000.0 / 750.0 - A4_LONG_SHORT_RATIO)
        val sheetError = abs(197.0 / 141.0 - A4_LONG_SHORT_RATIO)

        assertTrue(isBetterSheetCandidate(sheetError, 21_924.0, frameError, 652_762.0))
        assertFalse(isBetterSheetCandidate(frameError, 652_762.0, sheetError, 21_924.0))
    }

    /** Inside [SHEET_RATIO_TIE] the ratio says nothing, so size decides. */
    @Test
    fun `within the tie band the larger quad wins`() {
        assertTrue(isBetterSheetCandidate(0.005, 5_000.0, 0.010, 4_000.0))
        assertFalse(isBetterSheetCandidate(0.005, 3_000.0, 0.010, 4_000.0))
    }

    /** The first candidate always beats an empty incumbent. */
    @Test
    fun `first candidate replaces an empty incumbent`() {
        assertTrue(isBetterSheetCandidate(0.2, 4_000.0, Double.MAX_VALUE, 0.0))
    }

    /** A `minAreaRect` can degenerate; a non-finite ratio must never win. */
    @Test
    fun `non-finite ratio is rejected`() {
        assertFalse(isBetterSheetCandidate(Double.NaN, 99_999.0, 0.5, 1_000.0))
        assertFalse(isBetterSheetCandidate(Double.POSITIVE_INFINITY, 99_999.0, 0.5, 1_000.0))
    }

    @Test
    fun `ranking follows the selected wallet shape rather than A4`() {
        val walletError = sheetRatioError(1.20, ReferenceObject.WALLET.expectedLongShortRatio)
        val a4Error = sheetRatioError(1.414, ReferenceObject.WALLET.expectedLongShortRatio)

        assertTrue(isBetterSheetCandidate(walletError, 10_000.0, a4Error, 20_000.0))
        assertEquals(0.05, walletError, 1e-9)
    }

    @Test
    fun `A4 and A5 ranking use their shared paper ratio`() {
        val expectedRatio = ReferenceObject.A4_SHEET.expectedLongShortRatio
        assertEquals(expectedRatio, ReferenceObject.NOTEBOOK_A5.expectedLongShortRatio, 1e-12)
        assertEquals(0.0, sheetRatioError(expectedRatio, expectedRatio), 0.0)
    }
}
