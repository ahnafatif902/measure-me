package com.measureme.app.pipeline

import kotlin.math.abs

/**
 * Phase 2 camera calibration, extracted from Camera2's
 * `LENS_INTRINSIC_CALIBRATION` and `LENS_DISTORTION`.
 *
 * Calibration is reported in the sensor's active-array coordinate system,
 * while the pipeline analyses a downscaled, upright bitmap. [forFrame] maps
 * the intrinsics into that bitmap's coordinate system: it scales by the
 * bitmap/sensor ratio and applies the same 90°/180°/270° rotation the image
 * decoder applied. Without this mapping, undistorting a portrait bitmap with
 * landscape sensor intrinsics would warp the photo instead of fixing it.
 *
 * The distortion coefficients are dimensionless and therefore survive both
 * scaling and image-plane rotation unchanged.
 */
data class CameraIntrinsics(
    val fx: Double,
    val fy: Double,
    val cx: Double,
    val cy: Double,
    val skew: Double,
    val k1: Double,
    val k2: Double,
    val p1: Double,
    val p2: Double,
    val k3: Double,
    /** Width/height of the sensor array the intrinsics refer to. */
    val referenceWidth: Int,
    val referenceHeight: Int,
) {

    /** True when there is a real lens warp to remove. */
    val hasDistortion: Boolean
        get() = listOf(k1, k2, p1, p2, k3).any { abs(it) > 1e-9 }

    /**
     * Intrinsics for a [width] × [height] frame that was rotated clockwise by
     * [rotationDegrees] after capture. Returns null when the calibration or
     * the requested frame is unusable, so callers can skip undistortion and
     * keep the original bitmap rather than guessing.
     */
    fun forFrame(width: Int, height: Int, rotationDegrees: Int): CameraIntrinsics? {
        if (width <= 0 || height <= 0 || referenceWidth <= 0 || referenceHeight <= 0) return null
        if (!fx.isFinite() || !fy.isFinite() || fx <= 0.0 || fy <= 0.0) return null
        if (!cx.isFinite() || !cy.isFinite() || cx <= 0.0 || cy <= 0.0) return null
        if (listOf(k1, k2, p1, p2, k3).any { !it.isFinite() }) return null

        val rotation = ((rotationDegrees % 360) + 360) % 360
        if (rotation !in setOf(0, 90, 180, 270)) return null

        // Undo the decoder's rotation to recover the sensor-oriented frame.
        val sensorWidth = if (rotation == 90 || rotation == 270) height else width
        val sensorHeight = if (rotation == 90 || rotation == 270) width else height
        val scaleX = sensorWidth.toDouble() / referenceWidth
        val scaleY = sensorHeight.toDouble() / referenceHeight

        val sfx = fx * scaleX
        val sfy = fy * scaleY
        val scx = cx * scaleX
        val scy = cy * scaleY

        return when (rotation) {
            0 -> copy(
                fx = sfx,
                fy = sfy,
                cx = scx,
                cy = scy,
                skew = 0.0,
                referenceWidth = width,
                referenceHeight = height,
            )

            90 -> copy(
                // (x, y) → (sensorHeight − 1 − y, x)
                fx = sfy,
                fy = sfx,
                cx = (sensorHeight - 1) - scy,
                cy = scx,
                skew = 0.0,
                referenceWidth = width,
                referenceHeight = height,
            )

            180 -> copy(
                fx = sfx,
                fy = sfy,
                cx = (sensorWidth - 1) - scx,
                cy = (sensorHeight - 1) - scy,
                skew = 0.0,
                referenceWidth = width,
                referenceHeight = height,
            )

            else -> copy(
                // 270° clockwise: (x, y) → (y, sensorWidth − 1 − x)
                fx = sfy,
                fy = sfx,
                cx = scy,
                cy = (sensorWidth - 1) - scx,
                skew = 0.0,
                referenceWidth = width,
                referenceHeight = height,
            )
        }
    }
}
