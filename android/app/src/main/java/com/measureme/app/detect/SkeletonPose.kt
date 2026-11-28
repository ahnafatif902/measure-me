package com.measureme.app.detect

import com.measureme.app.pipeline.AppConstants
import com.measureme.app.pipeline.LandmarkName
import com.measureme.app.pipeline.MappedLandmark
import com.measureme.app.pipeline.Px

/**
 * The measurement guide the camera overlay draws: a screen-vertical line from
 * the top of the head down to the lowest ground-contact point.
 */
data class MeasureGuide(val top: Px, val bottom: Px)

/**
 * SkeletonPose, the geometry behind the live body-skeleton overlay.
 *
 * Two separate concerns, both pure Kotlin so the JVM tests can drive them with
 * fake landmarks:
 *
 *  - **Topology**: which joints get a node and which pairs get a bone. This is
 *    the BlazePose subset the guide needs (nose, shoulders, elbows, wrists,
 *    hips, knees, ankles), not the full 33-point mesh.
 *  - **The measurement guide**: the crown is recovered from the canonical face
 *    proportions exactly like [com.measureme.app.pipeline.WallPose] does for
 *    the still pipeline, so the live line points at the same pixel the final
 *    measurement anchors on.
 *
 * All inputs are in VIEWPORT pixels, i.e. after
 * [com.measureme.app.capture.QuadMapping] has rotated the sensor frame upright
 * and cover-fitted it. That matters: the guide is deliberately screen-vertical,
 * so it can only be built once the body has been mapped into screen space.
 * MediaPipe's raw landmarks are normalized in sensor orientation, where a
 * standing person lies sideways.
 */
object SkeletonPose {

    /** Joints drawn as nodes, the subset the request names, nothing more. */
    val JOINTS: List<LandmarkName> = listOf(
        LandmarkName.NOSE,
        LandmarkName.LEFT_SHOULDER, LandmarkName.RIGHT_SHOULDER,
        LandmarkName.LEFT_ELBOW, LandmarkName.RIGHT_ELBOW,
        LandmarkName.LEFT_WRIST, LandmarkName.RIGHT_WRIST,
        LandmarkName.LEFT_HIP, LandmarkName.RIGHT_HIP,
        LandmarkName.LEFT_KNEE, LandmarkName.RIGHT_KNEE,
        LandmarkName.LEFT_ANKLE, LandmarkName.RIGHT_ANKLE,
    )

    /** Bones connecting the joints above: limbs, collar and torso outline. */
    val BONES: List<Pair<LandmarkName, LandmarkName>> = listOf(
        LandmarkName.LEFT_SHOULDER to LandmarkName.RIGHT_SHOULDER,
        LandmarkName.LEFT_SHOULDER to LandmarkName.LEFT_ELBOW,
        LandmarkName.LEFT_ELBOW to LandmarkName.LEFT_WRIST,
        LandmarkName.RIGHT_SHOULDER to LandmarkName.RIGHT_ELBOW,
        LandmarkName.RIGHT_ELBOW to LandmarkName.RIGHT_WRIST,
        LandmarkName.LEFT_SHOULDER to LandmarkName.LEFT_HIP,
        LandmarkName.RIGHT_SHOULDER to LandmarkName.RIGHT_HIP,
        LandmarkName.LEFT_HIP to LandmarkName.RIGHT_HIP,
        LandmarkName.LEFT_HIP to LandmarkName.LEFT_KNEE,
        LandmarkName.LEFT_KNEE to LandmarkName.LEFT_ANKLE,
        LandmarkName.RIGHT_HIP to LandmarkName.RIGHT_KNEE,
        LandmarkName.RIGHT_KNEE to LandmarkName.RIGHT_ANKLE,
    )

    /** Face rows used to place the crown, head features only. */
    private val FACE_ROWS = listOf(
        LandmarkName.LEFT_EYE, LandmarkName.RIGHT_EYE,
        LandmarkName.LEFT_EAR, LandmarkName.RIGHT_EAR,
        LandmarkName.NOSE,
    )

    /** Ground-contact rows, the same set the still pipeline anchors its feet on. */
    private val FOOT_ROWS = listOf(
        LandmarkName.LEFT_ANKLE, LandmarkName.RIGHT_ANKLE,
        LandmarkName.LEFT_HEEL, LandmarkName.RIGHT_HEEL,
        LandmarkName.LEFT_FOOT_INDEX, LandmarkName.RIGHT_FOOT_INDEX,
    )

    /**
     * One pose's landmarks as a name → pixel map, dropping anything the model
     * is not confident about. A joint below [minLikelihood] is a guess, and a
     * guessed limb in a guide is worse than no limb.
     */
    fun visibleJoints(
        landmarks: List<MappedLandmark>,
        minLikelihood: Float = AppConstants.VIS_LOW,
    ): Map<LandmarkName, Px> {
        val out = HashMap<LandmarkName, Px>(landmarks.size)
        for (landmark in landmarks) {
            if (landmark.name !in JOINTS) continue
            if (landmark.likelihood < minLikelihood) continue
            out[landmark.name] = Px(landmark.x, landmark.y)
        }
        return out
    }

    /**
     * The crown → feet guide in viewport pixels, or null when the two anchors
     * cannot be placed honestly (no face, no feet, or feet above the head).
     *
     * The line is screen-vertical: its [MeasureGuide.top] and
     * [MeasureGuide.bottom] share the body's midline x, so it reads as a
     * stadiometer stick that follows the person instead of a slanted limb.
     */
    fun measureGuide(points: Map<LandmarkName, Px>): MeasureGuide? {
        val crown = crownY(points) ?: return null
        val footY = FOOT_ROWS.mapNotNull { points[it]?.y }.maxOrNull() ?: return null
        if (footY <= crown + 1f) return null
        val axisX = bodyAxisX(points) ?: return null
        return MeasureGuide(top = Px(axisX, crown), bottom = Px(axisX, footY))
    }

    /**
     * Crown y from the face rows.
     *
     * MediaPipe has no crown landmark. The eyes sit [AppConstants.FACE_DEPTH_EYES]
     * (0.47) of a head height below the crown and the nose
     * [AppConstants.FACE_DEPTH_NOSE] (0.72), so the observed eye→nose gap is
     * 0.25 of a head and the crown is a further 0.47 / 0.25 head-heights above
     * the eyes. With no eyes or no nose the topmost visible feature is used as
     * a conservative stand-in (the line then starts at the brow, never above a
     * guessed crown).
     */
    private fun crownY(points: Map<LandmarkName, Px>): Float? {
        val eyes = listOf(LandmarkName.LEFT_EYE, LandmarkName.RIGHT_EYE)
            .mapNotNull { points[it]?.y }
        val noseY = points[LandmarkName.NOSE]?.y

        if (eyes.isNotEmpty() && noseY != null) {
            val eyeY = eyes.average()
            if (noseY > eyeY + 1f) {
                val headsAboveEyes =
                    AppConstants.FACE_DEPTH_EYES / (AppConstants.FACE_DEPTH_NOSE - AppConstants.FACE_DEPTH_EYES)
                return (eyeY - (noseY - eyeY) * headsAboveEyes).toFloat()
            }
        }
        return FACE_ROWS.mapNotNull { points[it]?.y }.minOrNull()
    }

    /**
     * The body's midline x: the mean of the shoulder and hip midpoints, so a
     * raised arm cannot drag the line off the torso. Falls back to whichever
     * pair is present, then to the nose, and finally to the face midline so a
     * frame that only holds the head still gets a guide down the body.
     */
    private fun bodyAxisX(points: Map<LandmarkName, Px>): Float? {
        val shoulders = pairMidX(points, LandmarkName.LEFT_SHOULDER, LandmarkName.RIGHT_SHOULDER)
        val hips = pairMidX(points, LandmarkName.LEFT_HIP, LandmarkName.RIGHT_HIP)
        if (shoulders != null && hips != null) return (shoulders + hips) / 2f
        if (shoulders != null) return shoulders
        if (hips != null) return hips
        points[LandmarkName.NOSE]?.let { return it.x }
        val faceXs = FACE_ROWS.mapNotNull { points[it]?.x }
        return if (faceXs.isEmpty()) null else faceXs.average().toFloat()
    }

    /** Midpoint x of a left/right pair; one-sided input uses the side present. */
    private fun pairMidX(points: Map<LandmarkName, Px>, a: LandmarkName, b: LandmarkName): Float? {
        val left = points[a]
        val right = points[b]
        return when {
            left != null && right != null -> (left.x + right.x) / 2f
            left != null -> left.x
            right != null -> right.x
            else -> null
        }
    }
}
