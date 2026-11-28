package com.measureme.app.pipeline

import kotlin.math.abs
import kotlin.math.sqrt

/**
 * One MediaPipe world landmark: metric 3D coordinates, hip-centred.
 *
 * Unlike [MappedLandmark], the units are metres and do not depend on the
 * photo's pixels. The same BlazePose topology and [LandmarkName] indices are
 * used, so the mapping in PoseAnalyzer is a straight index lookup too.
 */
data class WorldLandmark(
    val name: LandmarkName,
    val x: Double,
    val y: Double,
    val z: Double,
    val likelihood: Float,
)

/** A point in MediaPipe's metric world space, in metres. */
data class WorldPoint(
    val x: Double,
    val y: Double,
    val z: Double,
) {
    /** Euclidean distance in metres. */
    fun distanceTo(other: WorldPoint): Double {
        val dx = x - other.x
        val dy = y - other.y
        val dz = z - other.z
        return sqrt(dx * dx + dy * dy + dz * dz)
    }
}

/**
 * The 3D investigation result: crown → ground-contact distance in metres,
 * plus the two anchors so the log can be audited.
 */
data class WorldHeightEstimate(
    val heightM: Double,
    /** Fitted crown → chin length, metres. Diagnostics only. */
    val headM: Double,
    val crown: WorldPoint,
    val contact: WorldPoint,
    val contactName: LandmarkName,
    /** Mean confidence of the landmarks that produced the anchors (0..1). */
    val visibility: Double,
)

/**
 * Comparison of the model's metric world-landmark height with the physical
 * A4-ratio height. [correctionFactor] is the number the world height would
 * have to be multiplied by to match the A4 ground truth.
 */
data class WorldCalibration(
    val worldHeightM: Double,
    val a4HeightM: Double,
    val correctionFactor: Double,
)

/**
 * WorldHeight, the same crown fit as [WallPose], but in MediaPipe's metric
 * 3D world space.
 *
 * MediaPipe has no crown landmark, so the crown is recovered from the
 * canonical face proportions (eyes ≈ 0.47 h, nose ≈ 0.72 h, mouth ≈ 0.84 h
 * below the crown). The fit is performed on the world y coordinate; the
 * crown's x/z come from the ear midpoint (the centre of the head), with the
 * eyes and then the nose as fallbacks.
 *
 * The lower heel is the ground contact. Studio photos often crop the shoes,
 * so the contact walks a four-tier chain of honest proxies: heel → foot
 * index → ankle → knee. Each proxy tier above the sole carries a hard-coded
 * anatomical offset that is ADDED to the crown→contact span (0 for heel and
 * toe; 5 cm for the ankle; for the knee the shank+foot estimate
 * `1.35 × hip→knee`, clamped to 25–65 cm), because a landmark above the floor
 * reads SHORT and the offset recovers the sole height. The chosen name and
 * applied offset are retained in [WorldHeightEstimate.contactName].
 *
 * Pure Kotlin, JVM-tested. It never invents a height: missing or implausible
 * anchors return null.
 */
object WorldHeight {

    private const val MIN_HEAD_M = 0.10
    private const val MAX_HEAD_M = 0.40
    private const val MIN_HEIGHT_M = 0.60
    private const val MAX_HEIGHT_M = 2.60

    /**
     * Phase 3 calibration (field-test block): the metric world landmarks
     * systematically underestimate a standing adult, even with the joint
     * compression of tall subjects the 14 cm compromise helps tall subjects
     * without overshooting short ones as badly as 18 would. Added ONCE to
     * the final crown→contact span so the 3D
     * estimator reports raw_pose_height + 14.0 cm.
     */
    const val CALIBRATION_OFFSET_M = 0.14  // +14.0 cm

    /** Face feature depth → fraction-of-head-height below the crown. */
    private val FACE_DEPTHS = listOf(
        LandmarkName.LEFT_EYE to AppConstants.FACE_DEPTH_EYES,
        LandmarkName.RIGHT_EYE to AppConstants.FACE_DEPTH_EYES,
        LandmarkName.NOSE to AppConstants.FACE_DEPTH_NOSE,
        LandmarkName.LEFT_MOUTH to AppConstants.FACE_DEPTH_MOUTH,
        LandmarkName.RIGHT_MOUTH to AppConstants.FACE_DEPTH_MOUTH,
    )

    // Sole-above-floor offsets, metres, per proxy tier. Heel and foot index
    // touch the floor on a standing adult; the ankle rides ~5 cm above it; a
    // knee needs the shank + foot below it (1.35× the hip→knee span, see
    // kneeSoleOffset). The offsets are ADDED to the crown→contact distance.
    private const val ANKLE_SOLE_OFFSET_M = 0.05
    private const val KNEE_SHANK_FACTOR = 1.35
    private const val MIN_KNEE_SOLE_OFFSET_M = 0.25
    private const val MAX_KNEE_SOLE_OFFSET_M = 0.65

    private val HEELS = listOf(LandmarkName.LEFT_HEEL, LandmarkName.RIGHT_HEEL)
    private val TOES = listOf(LandmarkName.LEFT_FOOT_INDEX, LandmarkName.RIGHT_FOOT_INDEX)
    private val ANKLES = listOf(LandmarkName.LEFT_ANKLE, LandmarkName.RIGHT_ANKLE)
    private val KNEES = listOf(LandmarkName.LEFT_KNEE, LandmarkName.RIGHT_KNEE)

    /**
     * @return the metric crown → heel height, or null when the world
     *   landmarks cannot anchor both ends honestly.
     */
    fun measure(raw: List<WorldLandmark>): WorldHeightEstimate? {
        val byName = bestByLandmark(raw)
        if (byName.isEmpty()) return null

        // The crown sits above the centre of the head, not directly above the
        // nose. The ear midpoint is the most stable x/z anchor; the eyes and
        // nose are fallbacks when the ears are turned away from the camera.
        val headCenter = average(byName, LandmarkName.LEFT_EAR, LandmarkName.RIGHT_EAR)
            ?: average(byName, LandmarkName.LEFT_EYE, LandmarkName.RIGHT_EYE)
            ?: byName[LandmarkName.NOSE]?.let { WorldPoint(it.x, it.y, it.z) }
            ?: return null

        val contact = chooseContact(byName, headCenter) ?: return null

        // ---- Crown: least-squares face fit in metric y --------------------
        val samples = ArrayList<Pair<Double, Double>>(FACE_DEPTHS.size)
        var faceVisibility = 0.0
        for ((name, depth) in FACE_DEPTHS) {
            val lm = byName[name] ?: continue
            if (lm.likelihood < AppConstants.VIS_MIN) continue
            samples += depth to lm.y
            faceVisibility += lm.likelihood
        }

        var headM: Double? = null
        var crownY: Double? = null

        if (samples.size >= 2 && samples.map { it.first }.distinct().size >= 2) {
            val n = samples.size
            val depthMean = samples.sumOf { it.first } / n
            val yMean = samples.sumOf { it.second } / n
            var sxy = 0.0
            var sxx = 0.0
            for ((depth, y) in samples) {
                sxy += (depth - depthMean) * (y - yMean)
                sxx += (depth - depthMean) * (depth - depthMean)
            }
            if (sxx > 1e-9) {
                val slope = sxy / sxx
                // The sign of the slope tells us which way world-y points;
                // the intercept is the crown either way.
                if (abs(slope) in MIN_HEAD_M..MAX_HEAD_M) {
                    headM = abs(slope)
                    crownY = yMean - slope * depthMean
                }
            }
        }

        // Fallback: interpupillary distance ≈ 0.28 of head height.
        if (headM == null || crownY == null) {
            val eyeL = byName[LandmarkName.LEFT_EYE]
            val eyeR = byName[LandmarkName.RIGHT_EYE]
            if (eyeL != null && eyeR != null &&
                eyeL.likelihood >= AppConstants.VIS_MIN &&
                eyeR.likelihood >= AppConstants.VIS_MIN
            ) {
                val eyeSpacing = WorldPoint(eyeL.x, eyeL.y, eyeL.z)
                    .distanceTo(WorldPoint(eyeR.x, eyeR.y, eyeR.z))
                val fitted = eyeSpacing / AppConstants.EYE_SPACING_TO_HEAD_HEIGHT
                if (fitted in MIN_HEAD_M..MAX_HEAD_M) {
                    headM = fitted
                    val midY = (eyeL.y + eyeR.y) / 2.0
                    // The feet are always on the other side of the eyes from
                    // the crown, whichever way world-y points.
                    crownY = if (contact.point.y >= midY) {
                        midY - AppConstants.FACE_DEPTH_EYES * fitted
                    } else {
                        midY + AppConstants.FACE_DEPTH_EYES * fitted
                    }
                }
            }
        }

        val fittedHeadM = headM ?: return null
        val fittedCrownY = crownY ?: return null

        val crown = WorldPoint(headCenter.x, fittedCrownY, headCenter.z)
        // A proxy tier above the sole reads SHORT: add its sole offset
        // (see the class doc). Heel and toe carry 0, so this is a no-op there.
        // Phase 2: then the one-time +12 cm metric-scale calibration.
        val heightM = crown.distanceTo(contact.point) + contact.soleOffsetM +
            CALIBRATION_OFFSET_M
        if (!heightM.isFinite() || heightM !in MIN_HEIGHT_M..MAX_HEIGHT_M) return null

        val anchorVisibility = if (samples.isEmpty()) 0.0 else faceVisibility / samples.size
        return WorldHeightEstimate(
            heightM = heightM,
            headM = fittedHeadM,
            crown = crown,
            contact = contact.point,
            contactName = contact.name,
            visibility = ((anchorVisibility + contact.likelihood) / 2.0).coerceIn(0.0, 1.0),
        )
    }

    /**
     * Compare the raw world-landmark height with the A4-ratio ground truth.
     * Returns null for non-finite or non-positive inputs.
     */
    fun calibrate(worldHeightM: Double, a4HeightCm: Double): WorldCalibration? {
        if (!worldHeightM.isFinite() || worldHeightM <= 0.0) return null
        if (!a4HeightCm.isFinite() || a4HeightCm <= 0.0) return null
        val a4HeightM = a4HeightCm / 100.0
        val correctionFactor = a4HeightM / worldHeightM
        if (!correctionFactor.isFinite() || correctionFactor <= 0.0) return null
        return WorldCalibration(
            worldHeightM = worldHeightM,
            a4HeightM = a4HeightM,
            correctionFactor = correctionFactor,
        )
    }

    // ------------------------------------------------------------------
    // Helpers
    // ------------------------------------------------------------------

    private fun bestByLandmark(raw: List<WorldLandmark>): Map<LandmarkName, WorldLandmark> {
        val byName = HashMap<LandmarkName, WorldLandmark>()
        for (lm in raw) {
            if (!lm.x.isFinite() || !lm.y.isFinite() || !lm.z.isFinite()) continue
            val previous = byName[lm.name]
            if (previous == null || lm.likelihood > previous.likelihood) {
                byName[lm.name] = lm
            }
        }
        return byName
    }

    private fun average(
        byName: Map<LandmarkName, WorldLandmark>,
        a: LandmarkName,
        b: LandmarkName,
    ): WorldPoint? {
        val left = byName[a] ?: return null
        val right = byName[b] ?: return null
        if (left.likelihood < AppConstants.VIS_MIN ||
            right.likelihood < AppConstants.VIS_MIN
        ) {
            return null
        }
        return WorldPoint(
            x = (left.x + right.x) / 2.0,
            y = (left.y + right.y) / 2.0,
            z = (left.z + right.z) / 2.0,
        )
    }

    /**
     * Pick the ground-contact anchor. The head centre gives a stable
     * reference: the farther of the pair is the one on the floor. The tiers
     * below walk heel → toe → ankle → knee, so a photo whose shoes are
     * cropped out of frame still measures. Each tier carries the hard-coded
     * sole offset that [measure] subtracts.
     */
    private fun chooseContact(
        byName: Map<LandmarkName, WorldLandmark>,
        headCenter: WorldPoint,
    ): Contact? {
        for (tier in listOf(HEELS, TOES, ANKLES, KNEES)) {
            val offset = when (tier) {
                ANKLES -> ANKLE_SOLE_OFFSET_M
                KNEES -> kneeSoleOffset(byName)
                else -> 0.0
            }
            val candidates = tier.mapNotNull { name ->
                val lm = byName[name] ?: return@mapNotNull null
                if (lm.likelihood < AppConstants.VIS_LOW) return@mapNotNull null
                Contact(
                    name = name,
                    point = WorldPoint(lm.x, lm.y, lm.z),
                    likelihood = lm.likelihood,
                    soleOffsetM = offset,
                )
            }
            if (candidates.isNotEmpty()) {
                return candidates.maxByOrNull { headCenter.distanceTo(it.point) }
            }
        }
        return null
    }

    /**
     * Sole height under the knee: shank + foot, estimated from that leg's own
     * hip→knee span (a standing adult's sole height ≈ 1.35 × the hip→knee
     * distance). Clamped so a bent or mis-tracked hip cannot produce an
     * absurd offset. With no visible hip landmark at all, a mid-P95 standing
     * value (0.45 m) stands in, at this tier the estimate is already coarse
     * and the ±12 cm pose-only margin carries the imprecision.
     */
    private fun kneeSoleOffset(byName: Map<LandmarkName, WorldLandmark>): Double {
        val knee = (byName[LandmarkName.LEFT_KNEE]
            ?: byName[LandmarkName.RIGHT_KNEE])
            ?: return DEFAULT_KNEE_SOLE_OFFSET_M
        val hip = byName[LandmarkName.LEFT_HIP] ?: byName[LandmarkName.RIGHT_HIP]
            ?: return DEFAULT_KNEE_SOLE_OFFSET_M
        val hipToKnee = WorldPoint(knee.x, knee.y, knee.z)
            .distanceTo(WorldPoint(hip.x, hip.y, hip.z))
        val estimated = hipToKnee * KNEE_SHANK_FACTOR
        return if (estimated in MIN_KNEE_SOLE_OFFSET_M..MAX_KNEE_SOLE_OFFSET_M) {
            estimated
        } else {
            DEFAULT_KNEE_SOLE_OFFSET_M
        }
    }

    private const val DEFAULT_KNEE_SOLE_OFFSET_M = 0.45

    private data class Contact(
        val name: LandmarkName,
        val point: WorldPoint,
        val likelihood: Float,
        /** Sole height under a proxy-tier anchor; 0 for heel and toe. */
        val soleOffsetM: Double = 0.0,
    )
}
