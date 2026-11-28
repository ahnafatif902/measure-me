package com.measureme.app.pipeline

import kotlin.math.abs
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.sqrt

/**
 * The pixel measurement the wall ratio actually needs:
 *
 *     crown (top of head) → lowest ground-contact point
 *
 * MediaPipe has no crown landmark, so the crown is recovered from the
 * canonical face proportions (eyes ≈ 0.47 h, nose ≈ 0.72 h, mouth ≈ 0.84 h
 * below the crown). With at least two observed feature rows the fit solves
 * crown-y and head-height together; with only the eyes it falls back to the
 * population interpupillary ratio. This is the same face-fit idea the old
 * head-count model used for its prior, here it only locates a pixel, never
 * a height.
 *
 * Pure Kotlin. No Android types, no MediaPipe classes, so the JVM tests can
 * drive it with fake landmarks.
 */
data class PersonSpan(
    val crown: Px,
    val feet: Px,
    /** Euclidean crown→feet length. Rotation invariant. */
    val personPx: Double,
    /** Fitted crown→chin length, for diagnostics only. */
    val headPx: Float,
    /** Mean visibility of the landmarks that produced the two anchors (0..1). */
    val visibility: Double,
)

object WallPose {

    /**
     * @return the two anchors, or null when the face/feet cannot be anchored
     *   honestly. The caller turns null into a specific, friendly failure.
     */
    fun measure(
        raw: List<MappedLandmark>,
        imageW: Int,
        imageH: Int,
    ): PersonSpan? {
        if (imageW <= 0 || imageH <= 0) return null

        // Keep the highest-likelihood sample per landmark name.
        val byName = HashMap<LandmarkName, MappedLandmark>()
        for (lm in raw) {
            val previous = byName[lm.name]
            if (previous == null || lm.likelihood > previous.likelihood) {
                byName[lm.name] = lm
            }
        }

        // ---- Crown: least-squares face fit --------------------------------
        val faceSamples = mutableListOf<Pair<Double, Double>>() // depth, y-px
        val faceVisibilities = mutableListOf<Float>()
        fun addFace(name: LandmarkName, depth: Double) {
            val lm = byName[name] ?: return
            if (lm.likelihood < AppConstants.VIS_MIN) return
            faceSamples += depth to lm.y.toDouble()
            faceVisibilities += lm.likelihood
        }
        addFace(LandmarkName.LEFT_EYE, AppConstants.FACE_DEPTH_EYES)
        addFace(LandmarkName.RIGHT_EYE, AppConstants.FACE_DEPTH_EYES)
        addFace(LandmarkName.NOSE, AppConstants.FACE_DEPTH_NOSE)
        addFace(LandmarkName.LEFT_MOUTH, AppConstants.FACE_DEPTH_MOUTH)
        addFace(LandmarkName.RIGHT_MOUTH, AppConstants.FACE_DEPTH_MOUTH)

        val noseX = byName[LandmarkName.NOSE]?.x
            ?: averageX(byName, LandmarkName.LEFT_EYE, LandmarkName.RIGHT_EYE)

        var headPx: Float? = null
        var crownY: Float? = null
        var usedFaceVisibility: Double? = null

        if (faceSamples.size >= 2 && faceSamples.map { it.first }.distinct().size >= 2) {
            val n = faceSamples.size
            val depthMean = faceSamples.sumOf { it.first } / n
            val yMean = faceSamples.sumOf { it.second } / n
            var sxy = 0.0
            var sxx = 0.0
            for ((depth, y) in faceSamples) {
                sxy += (depth - depthMean) * (y - yMean)
                sxx += (depth - depthMean) * (depth - depthMean)
            }
            if (sxx > 1e-6) {
                val slope = sxy / sxx
                val intercept = yMean - slope * depthMean
                if (slope > 1.0) {
                    headPx = slope.toFloat()
                    crownY = intercept.toFloat()
                    usedFaceVisibility = faceVisibilities.average()
                }
            }
        }

        // Interpupillary fallback: adult IPD ≈ 0.28 of head height.
        if (headPx == null || crownY == null) {
            val eyeL = byName[LandmarkName.LEFT_EYE]
            val eyeR = byName[LandmarkName.RIGHT_EYE]
            if (eyeL != null && eyeR != null &&
                eyeL.likelihood >= AppConstants.VIS_MIN &&
                eyeR.likelihood >= AppConstants.VIS_MIN
            ) {
                val eyeSpacing = hypot(
                    (eyeL.x - eyeR.x).toDouble(),
                    (eyeL.y - eyeR.y).toDouble(),
                )
                if (eyeSpacing > 1.0) {
                    val fitted = (eyeSpacing / AppConstants.EYE_SPACING_TO_HEAD_HEIGHT).toFloat()
                    val midY = (eyeL.y + eyeR.y) / 2f
                    headPx = fitted
                    crownY = midY - (AppConstants.FACE_DEPTH_EYES * fitted).toFloat()
                    usedFaceVisibility = ((eyeL.likelihood + eyeR.likelihood) / 2.0)
                }
            }
        }

        val fittedHeadPx = headPx ?: return null
        val fittedCrownY = crownY ?: return null
        val crownX = noseX ?: return null

        // ---- Feet: lowest visible ground-contact point --------------------
        // Knees sit at the end of the chain on purpose: when the shoes are
        // cropped out of frame, the knee is the last honest pixel anchor. The
        // span then reads tall, which degrades the A4 coplanarity CHECK (not
        // the measurement, the displayed height comes from the metric world
        // landmarks) and widens its claimed interval.
        val footNames = listOf(
            LandmarkName.LEFT_ANKLE, LandmarkName.RIGHT_ANKLE,
            LandmarkName.LEFT_HEEL, LandmarkName.RIGHT_HEEL,
            LandmarkName.LEFT_FOOT_INDEX, LandmarkName.RIGHT_FOOT_INDEX,
            LandmarkName.LEFT_KNEE, LandmarkName.RIGHT_KNEE,
        )
        val foot = footNames
            .mapNotNull { name ->
                val lm = byName[name] ?: return@mapNotNull null
                if (lm.likelihood < AppConstants.VIS_LOW) return@mapNotNull null
                // Pose models can extrapolate an occluded ankle below the image
                // boundary. Ignore that point and keep the lowest visible in-frame
                // proxy (typically the knee) instead of rejecting the whole pose.
                if (lm.y < 0f || lm.y > imageH * 1.02f) return@mapNotNull null
                lm
            }
            .maxByOrNull { it.y }
            ?: return null

        // ---- Honest frame checks ------------------------------------------
        val crown = Px(crownX, fittedCrownY)
        val feet = Px(foot.x, foot.y)
        if (feet.y <= crown.y + 1f) return null
        if (crown.y < 0f || crown.y > imageH * 0.85f) return null
        if (feet.y > imageH * 1.02f) return null

        val personPx = hypot(
            (feet.x - crown.x).toDouble(),
            (feet.y - crown.y).toDouble(),
        )
        if (personPx < imageH * 0.10) return null

        val visibility = (
            (usedFaceVisibility ?: 0.0) +
                0.5 * foot.likelihood +
                0.5 * averageLikelihood(byName, footNames)
            ) / 2.0

        return PersonSpan(
            crown = crown,
            feet = feet,
            personPx = personPx,
            headPx = fittedHeadPx,
            visibility = visibility.coerceIn(0.0, 1.0),
        )
    }

    private fun averageX(
        byName: Map<LandmarkName, MappedLandmark>,
        a: LandmarkName,
        b: LandmarkName,
    ): Float? {
        val left = byName[a] ?: return null
        val right = byName[b] ?: return null
        return (left.x + right.x) / 2f
    }

    private fun averageLikelihood(
        byName: Map<LandmarkName, MappedLandmark>,
        names: List<LandmarkName>,
    ): Double {
        val values = names.mapNotNull { byName[it]?.likelihood?.toDouble() }
        return if (values.isEmpty()) 0.0 else values.average()
    }
}

/**
 * A small, deterministic photo-quality score in 0..[WallCalibration.qualityCeiling].
 * It widens the interval; it never changes the measured height.
 */
object WallQuality {

    fun score(
        stats: ImageStats,
        personPx: Double,
        visibility: Double,
    ): Int {
        val calibration = WallCalibration.current
        var score = calibration.qualityCeiling

        val maxDim = max(stats.width, stats.height)
        score -= when {
            maxDim < AppConstants.MIN_IMAGE_DIM -> 30
            maxDim < 720 -> 18
            maxDim < 1000 -> 9
            maxDim < 1280 -> 3
            else -> 0
        }

        score -= when {
            stats.meanLuma < AppConstants.BRIGHTNESS_MIN ||
                stats.meanLuma > AppConstants.BRIGHTNESS_MAX -> 24
            stats.meanLuma < 60.0 || stats.meanLuma > 215.0 -> 12
            else -> 0
        }

        score -= when {
            stats.lumaStdDev < 12.0 -> 12
            stats.lumaStdDev < 20.0 -> 6
            else -> 0
        }

        score -= ((1.0 - visibility.coerceIn(0.0, 1.0)) * 30.0).toInt()

        score -= when {
            personPx < 250.0 -> 18
            personPx < 400.0 -> 8
            personPx < 550.0 -> 3
            else -> 0
        }

        return score.coerceIn(20, calibration.qualityCeiling)
    }
}
