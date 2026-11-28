package com.measureme.app.pipeline

/**
 * A point in image pixels (origin top-left).
 * Deliberately NOT android.graphics.PointF: the pipeline package is pure
 * Kotlin and stays JVM-testable with fake points.
 */
data class Px(val x: Float, val y: Float)

/** Landmarks used by the wall path. Values match MediaPipe BlazePose indices. */
enum class LandmarkName(val index: Int) {
    NOSE(0),
    LEFT_EYE(2), RIGHT_EYE(5),
    LEFT_EAR(7), RIGHT_EAR(8),
    LEFT_MOUTH(9), RIGHT_MOUTH(10),
    LEFT_SHOULDER(11), RIGHT_SHOULDER(12),
    LEFT_ELBOW(13), RIGHT_ELBOW(14),
    LEFT_WRIST(15), RIGHT_WRIST(16),
    LEFT_HIP(23), RIGHT_HIP(24),
    LEFT_KNEE(25), RIGHT_KNEE(26),
    LEFT_ANKLE(27), RIGHT_ANKLE(28),
    LEFT_HEEL(29), RIGHT_HEEL(30),
    LEFT_FOOT_INDEX(31), RIGHT_FOOT_INDEX(32)
}

/** One pose landmark, already converted to image pixels (origin top-left). */
data class MappedLandmark(
    val name: LandmarkName,
    val x: Float,
    val y: Float,
    val z: Float,
    val likelihood: Float,
)

/** Non-pose image statistics measured from the downscaled bitmap. */
data class ImageStats(
    val width: Int,
    val height: Int,
    val meanLuma: Double,
    val lumaStdDev: Double,
)
