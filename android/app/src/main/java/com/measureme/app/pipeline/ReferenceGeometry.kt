package com.measureme.app.pipeline

import kotlin.math.abs
import kotlin.math.acos
import kotlin.math.atan2
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sqrt

/**
 * The result of the document plane check.
 *
 * [Ok] carries the two edge-pair lengths in pixels: [shortEdgePx] is the
 * 21 cm edge pair, the ratio divisor; [longEdgePx] is the 29.7 cm edge pair.
 * [Reject] reasons drive the cause-specific copy. Pure Kotlin so the live
 * analyzer and the JVM tests share one truth.
 */
sealed interface WallCheck {

    data class Ok(val shortEdgePx: Double, val longEdgePx: Double) : WallCheck

    enum class Reject : WallCheck {
        /** Edge-pair ratio outside the A4 window. */
        NOT_A4,
        /** Corners unreadable (too thin a sliver, zero-length edge). */
        DEGENERATE,
    }
}

/**
 * Scale-free out-of-plane tilt of a sheet, estimated from the opposite-edge
 * length ratios of its projected quad.
 *
 * When a sheet is yawed about its long axis, its two long edges sit at
 * different depths and the nearer one projects longer. Pitching the sheet
 * does the same to the short edges. The ratio of an opposite pair is
 * independent of how large the sheet is in the frame, so
 * `acos(min / max)` is a usable, scale-free proxy for the tilt angle:
 *
 *   yawDeg   = acos(shorter long edge / longer long edge)
 *   pitchDeg = acos(shorter short edge / longer short edge)
 *
 * 0° means the opposite edges project equally, i.e. the sheet is parallel to
 * the sensor plane. It is a proxy, not a calibrated pose solve: perspective
 * makes the same yaw read larger up close, and detector noise costs a few
 * degrees. The live gate compares [worstDeg] against
 * [WallCalibration.coplanarityMaxTiltDeg].
 */
data class SheetTilt(val yawDeg: Double, val pitchDeg: Double) {

    /** The larger of the two magnitudes: the one the gate cares about. */
    val worstDeg: Double get() = max(abs(yawDeg), abs(pitchDeg))
}

/**
 * Document Check geometry: an A4 sheet held flat against the person's body is
 * the ruler.
 *
 * Sheet and body are coplanar, so the height is exactly
 *
 *     h_cm = A4_SHORT_CM · personPx / shortEdgePx
 *
 * [validateWall] is the pure validator used by the live camera overlay.
 * [solveWall] is the still-photo gate: it throws a typed, friendly rejection
 * instead of returning a substitute estimate.
 *
 * Orientation is NOT part of this gate: the sheet is accepted however the
 * user holds it, portrait or landscape, because the shorter edge pair is
 * always the 21 cm ruler. Long side vertical is only an instruction if a
 * downstream listener asks for it.
 */
object ReferenceGeometry {

    const val A4_SHORT_CM = 21.0
    const val A4_LONG_CM = 29.7

    /** Keep the original A4 entry point for callers and tests that need a plain A4 gate. */
    fun validateWall(corners: List<Px>): WallCheck =
        validateReference(corners, ReferenceObject.A4_SHEET)

    /** Validate an automatically detected A4, A5, or wallet shape. */
    fun validateAutoReference(corners: List<Px>): WallCheck =
        validateRatioRange(corners, ReferenceObjectClassifier.MIN_LONG_SHORT_RATIO,
            ReferenceObjectClassifier.MAX_LONG_SHORT_RATIO)

    /** Validate one reference's orientation-independent long/short edge ratio. */
    fun validateReference(corners: List<Px>, reference: ReferenceObject): WallCheck =
        validateRatioRange(corners, reference.minimumLongShortRatio, reference.maximumLongShortRatio)

    private fun validateRatioRange(
        corners: List<Px>,
        minimumRatio: Double,
        maximumRatio: Double,
    ): WallCheck {
        val edges = orderedEdgeLengths(corners) ?: return WallCheck.Reject.DEGENERATE

        val pairA = (edges[0] + edges[2]) / 2.0
        val pairB = (edges[1] + edges[3]) / 2.0
        val shortEdgePx = min(pairA, pairB)
        val longEdgePx = max(pairA, pairB)
        if (shortEdgePx <= 0.0) return WallCheck.Reject.DEGENERATE

        val ratio = longEdgePx / shortEdgePx
        if (ratio < minimumRatio || ratio > maximumRatio) {
            return WallCheck.Reject.NOT_A4
        }
        return WallCheck.Ok(shortEdgePx = shortEdgePx, longEdgePx = longEdgePx)
    }

    /**
     * Estimates the sheet's out-of-plane yaw and pitch from opposite-edge
     * foreshortening, no pixel scale, no focal length, no distance.
     *
     * The pair of edges with the larger average projected length is the sheet's
     * long axis; its left/right length difference drives yaw, and the short
     * pair's difference drives pitch. Returns null for a degenerate quad.
     */
    fun measureTilt(corners: List<Px>): SheetTilt? {
        val edges = orderedEdgeLengths(corners) ?: return null

        val pairA = (edges[0] + edges[2]) / 2.0
        val pairB = (edges[1] + edges[3]) / 2.0
        val longPairIsA = pairA >= pairB

        val yawDeg = if (longPairIsA) {
            foreshorteningDeg(edges[0], edges[2])
        } else {
            foreshorteningDeg(edges[1], edges[3])
        }
        val pitchDeg = if (longPairIsA) {
            foreshorteningDeg(edges[1], edges[3])
        } else {
            foreshorteningDeg(edges[0], edges[2])
        }
        return SheetTilt(yawDeg = yawDeg, pitchDeg = pitchDeg)
    }

    /**
     * Strict still-photo gate. Never returns a non-A4 sheet and never invents
     * a measurement: every rejection is a typed [MeasureMeException].
     */
    fun solveWall(corners: List<Px>): WallCheck.Ok = solveReference(corners, ReferenceObject.A4_SHEET)

    /** Strict still-photo gate for an automatic A4/A5/wallet candidate. */
    fun solveAutoReference(corners: List<Px>): WallCheck.Ok =
        when (val check = validateAutoReference(corners)) {
            is WallCheck.Ok -> check
            WallCheck.Reject.NOT_A4 ->
                throw MeasureMeException.WallCheckRejected(WallReject.NOT_A4)
            WallCheck.Reject.DEGENERATE ->
                throw MeasureMeException.WallCheckRejected(WallReject.CORNERS_UNREADABLE)
        }

    /** Strict still-photo gate for a named physical reference. */
    fun solveReference(corners: List<Px>, reference: ReferenceObject): WallCheck.Ok =
        when (val check = validateReference(corners, reference)) {
            is WallCheck.Ok -> check
            WallCheck.Reject.NOT_A4 ->
                throw MeasureMeException.WallCheckRejected(WallReject.NOT_A4)
            WallCheck.Reject.DEGENERATE ->
                throw MeasureMeException.WallCheckRejected(WallReject.CORNERS_UNREADABLE)
        }

    /**
     * Same convention as A4Detector: descending atan2 around the centroid =
     * the A4's CCW corner loop as seen from the camera.
     */
    fun orderCorners(corners: List<Px>): List<Px> {
        if (corners.isEmpty()) return corners
        val cx = corners.sumOf { it.x.toDouble() } / corners.size
        val cy = corners.sumOf { it.y.toDouble() } / corners.size
        return corners.sortedByDescending {
            atan2(it.y - cy, it.x - cx)
        }
    }

    /**
     * The four edge lengths of [corners] in loop order, or null when the quad
     * is not four readable corners. The loop order makes edges 0/2 and 1/3
     * the opposite pairs whichever way the detector happened to list them.
     */
    private fun orderedEdgeLengths(corners: List<Px>): DoubleArray? {
        if (corners.size != 4) return null
        val ordered = orderCorners(corners)
        val edges = DoubleArray(4) { index ->
            val a = ordered[index]
            val b = ordered[(index + 1) % 4]
            val dx = (b.x - a.x).toDouble()
            val dy = (b.y - a.y).toDouble()
            sqrt(dx * dx + dy * dy)
        }
        if (edges.any { it < MIN_EDGE_PX }) return null
        return edges
    }

    /** acos(shorter / longer): 0° when an opposite pair projects equally. */
    private fun foreshorteningDeg(a: Double, b: Double): Double {
        val longer = max(a, b)
        if (longer < MIN_EDGE_PX) return 90.0
        val ratio = (min(a, b) / longer).coerceIn(-1.0, 1.0)
        return Math.toDegrees(acos(ratio))
    }

    /** Below this an edge is a detection artifact, not paper. */
    private const val MIN_EDGE_PX = 1e-3
}
