package com.measureme.app.capture

import kotlin.math.abs

/**
 * Pure ranking rules for choosing the selected reference quadrilateral.
 *
 * The detector used to keep the largest quad it could find. That worked only
 * while the corner test rejected most things; once the hull pass (see
 * [A4Detector.quadFrom]) lets a finger-contaminated outline through, it also
 * lets whole-window quads through, and the biggest one is usually the
 * background, not the sheet (measured on the real field photos: a 539 x 144
 * band across the top of the frame beat the sheet on area).
 *
 * A sheet is recognised by its *shape*, not its size: candidate ratio error is
 * measured against the currently selected reference, with area only breaking
 * a near-tie. This keeps an A4, A5, or wallet quad ahead of the background.
 *
 * Pure Kotlin, no OpenCV types, so the rule is JVM-testable.
 */

/** A4 long/short: 297 mm / 210 mm. */
internal const val A4_LONG_SHORT_RATIO = 1.41421356

/** Absolute distance from the candidate's projected ratio to the selected reference's ratio. */
internal fun sheetRatioError(actualRatio: Double, expectedRatio: Double): Double =
    abs(actualRatio - expectedRatio)

/**
 * Two ratio errors this close count as a tie, and the larger quad wins.
 * Without it, detector noise of a fraction of a percent would flip the choice
 * between two genuinely sheet-like quads from frame to frame.
 */
internal const val SHEET_RATIO_TIE = 0.01

/**
 * @param ratioError `|longSide / shortSide - expectedReferenceRatio|` for the candidate, from its
 *   min-area rect.
 * @param area the candidate's contour area in pixels.
 * @return true when the candidate should replace the incumbent
 *   ([bestRatioError], [bestArea]). A non-finite [ratioError] never wins.
 */
internal fun isBetterSheetCandidate(
    ratioError: Double,
    area: Double,
    bestRatioError: Double,
    bestArea: Double,
): Boolean {
    if (!ratioError.isFinite()) return false
    if (ratioError < bestRatioError - SHEET_RATIO_TIE) return true
    return abs(ratioError - bestRatioError) <= SHEET_RATIO_TIE && area > bestArea
}
