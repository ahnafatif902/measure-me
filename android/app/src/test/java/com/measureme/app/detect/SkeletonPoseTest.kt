package com.measureme.app.detect

import com.measureme.app.capture.QuadMapping
import com.measureme.app.pipeline.LandmarkName
import com.measureme.app.pipeline.MappedLandmark
import com.measureme.app.pipeline.Px
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * The live overlay's geometry: which joints are trusted, where the crown is
 * recovered from the face rows, and that the guide stays screen-vertical once
 * the sensor frame has been mapped upright.
 *
 * All viewport coordinates here are hand-written, upright screen pixels, so the
 * expected values can be checked by eye.
 */
class SkeletonPoseTest {

    // ---- visibleJoints ----------------------------------------------------

    @Test
    fun `keeps only drawn joints at or above the visibility floor`() {
        val joints = SkeletonPose.visibleJoints(
            listOf(
                landmark(LandmarkName.NOSE, 10f, 10f, likelihood = 0.9f),
                landmark(LandmarkName.LEFT_SHOULDER, 20f, 30f, likelihood = 0.5f),
                // Below the floor: a guessed elbow must not be drawn.
                landmark(LandmarkName.LEFT_ELBOW, 30f, 40f, likelihood = 0.1f),
                // Not part of the skeleton subset at all.
                landmark(LandmarkName.LEFT_MOUTH, 40f, 50f, likelihood = 1f),
            ),
        )

        assertEquals(setOf(LandmarkName.NOSE, LandmarkName.LEFT_SHOULDER), joints.keys)
    }

    // ---- measureGuide: crown from the face rows ---------------------------

    @Test
    fun `crown is extrapolated above the eyes by the face proportions`() {
        // Upright person: eyes at y=100, nose at y=140. The eye→nose gap is
        // 0.25 of a head, so the crown sits 0.47 / 0.25 = 1.88 gaps higher:
        // 100 − 1.88 × 40 = 24.8.
        val guide = SkeletonPose.measureGuide(
            points(
                LandmarkName.LEFT_EYE to Px(200f, 100f),
                LandmarkName.RIGHT_EYE to Px(240f, 100f),
                LandmarkName.NOSE to Px(220f, 140f),
                LandmarkName.LEFT_ANKLE to Px(210f, 600f),
            ),
        )

        assertNotNull(guide)
        assertEquals(24.8f, guide!!.top.y, 0.05f)
        assertEquals(600f, guide.bottom.y, 0.05f)
    }

    @Test
    fun `without a nose the guide starts at the topmost face row`() {
        // Only the head is anchored, so the crown falls back to the topmost
        // face row and the axis falls back to the face midline (mean of the
        // two eyes = 220).
        val guide = SkeletonPose.measureGuide(
            points(
                LandmarkName.LEFT_EYE to Px(200f, 100f),
                LandmarkName.RIGHT_EYE to Px(240f, 108f),
                LandmarkName.LEFT_ANKLE to Px(220f, 700f),
            ),
        )

        assertNotNull(guide)
        assertEquals(100f, guide!!.top.y, 0.05f)
        assertEquals(220f, guide.top.x, 0.05f)
    }

    @Test
    fun `a nose above the eyes does not invert the crown fit`() {
        // A face seen from below puts the nose higher on screen than the eyes.
        // The proportions no longer hold, so the fit is skipped rather than
        // producing a crown below the feet.
        val guide = SkeletonPose.measureGuide(
            points(
                LandmarkName.LEFT_EYE to Px(200f, 140f),
                LandmarkName.RIGHT_EYE to Px(240f, 140f),
                LandmarkName.NOSE to Px(220f, 100f),
                LandmarkName.LEFT_ANKLE to Px(220f, 600f),
            ),
        )

        assertNotNull(guide)
        assertEquals(100f, guide!!.top.y, 0.05f)
    }

    // ---- measureGuide: axis and endpoints ---------------------------------

    @Test
    fun `guide runs down the shoulder and hip midline`() {
        // Shoulder midline x = 200, hip midline x = 240 → axis x = 220.
        val guide = SkeletonPose.measureGuide(
            points(
                LandmarkName.NOSE to Px(180f, 100f),
                LandmarkName.LEFT_SHOULDER to Px(180f, 160f),
                LandmarkName.RIGHT_SHOULDER to Px(220f, 160f),
                LandmarkName.LEFT_HIP to Px(220f, 320f),
                LandmarkName.RIGHT_HIP to Px(260f, 320f),
                LandmarkName.LEFT_ANKLE to Px(200f, 700f),
                LandmarkName.RIGHT_ANKLE to Px(260f, 690f),
            ),
        )

        assertNotNull(guide)
        assertEquals(220f, guide!!.top.x, 0.05f)
        assertEquals(220f, guide.bottom.x, 0.05f)
        // The lowest ground contact wins, not the average.
        assertEquals(700f, guide.bottom.y, 0.05f)
    }

    @Test
    fun `a raised arm cannot drag the guide off the torso`() {
        val guide = SkeletonPose.measureGuide(
            points(
                LandmarkName.LEFT_EYE to Px(200f, 100f),
                LandmarkName.NOSE to Px(200f, 140f),
                LandmarkName.LEFT_SHOULDER to Px(180f, 160f),
                LandmarkName.RIGHT_SHOULDER to Px(220f, 160f),
                LandmarkName.LEFT_HIP to Px(180f, 320f),
                LandmarkName.RIGHT_HIP to Px(220f, 320f),
                // Waved far out to the side.
                LandmarkName.LEFT_WRIST to Px(20f, 60f),
                LandmarkName.LEFT_ANKLE to Px(200f, 700f),
            ),
        )

        assertNotNull(guide)
        assertEquals(200f, guide!!.top.x, 0.05f)
    }

    @Test
    fun `no ground contact means no guide`() {
        assertNull(
            SkeletonPose.measureGuide(
                points(
                    LandmarkName.LEFT_EYE to Px(200f, 100f),
                    LandmarkName.NOSE to Px(200f, 140f),
                ),
            ),
        )
    }

    @Test
    fun `no face means no guide`() {
        assertNull(
            SkeletonPose.measureGuide(
                points(
                    LandmarkName.LEFT_SHOULDER to Px(180f, 160f),
                    LandmarkName.LEFT_ANKLE to Px(200f, 700f),
                ),
            ),
        )
    }

    @Test
    fun `feet above the extruded crown means no guide`() {
        assertNull(
            SkeletonPose.measureGuide(
                points(
                    LandmarkName.LEFT_EYE to Px(200f, 100f),
                    LandmarkName.NOSE to Px(200f, 140f),
                    // Crown lands at y = 24.8, so this contact is above it.
                    LandmarkName.LEFT_ANKLE to Px(200f, 10f),
                ),
            ),
        )
    }

    // ---- sensor frame → viewport ------------------------------------------

    @Test
    fun `a sideways sensor frame maps to a screen-vertical guide`() {
        // The critical mapping the overlay depends on: a portrait phone hands
        // MediaPipe a landscape sensor buffer, so the person lies on their side
        // in the raw landmark coordinates. After QuadMapping rotates the frame
        // upright and cover-fits it, the guide must be vertical on screen.
        val sensorW = 640
        val sensorH = 480

        // Person lying along the sensor-x axis: crown near x=80, feet at
        // x=520, face rows stacked by x (crown < eyes < nose < shoulders).
        val raw = listOf(
            landmark(LandmarkName.LEFT_EYE, x = 150f, y = 220f),
            landmark(LandmarkName.RIGHT_EYE, x = 150f, y = 260f),
            landmark(LandmarkName.NOSE, x = 210f, y = 240f),
            landmark(LandmarkName.LEFT_SHOULDER, x = 260f, y = 180f),
            landmark(LandmarkName.RIGHT_SHOULDER, x = 260f, y = 300f),
            landmark(LandmarkName.LEFT_HIP, x = 400f, y = 190f),
            landmark(LandmarkName.RIGHT_HIP, x = 400f, y = 290f),
            landmark(LandmarkName.LEFT_ANKLE, x = 520f, y = 200f),
            landmark(LandmarkName.RIGHT_ANKLE, x = 520f, y = 280f),
        )

        val mapped = SkeletonPose.visibleJoints(raw).mapValues { (_, px) ->
            QuadMapping.mapToViewport(
                points = listOf(px),
                analysisWidth = sensorW,
                analysisHeight = sensorH,
                rotationDegrees = 90,
                viewWidth = 480f,
                viewHeight = 854f,
            ).first()
        }

        val guide = SkeletonPose.measureGuide(mapped)
        assertNotNull(guide)
        // Screen-vertical: one x for both ends.
        assertEquals(guide!!.top.x, guide.bottom.x, 0.01f)
        assertTrue("crown must sit above the feet", guide.top.y < guide.bottom.y)
        // The 90° turn puts the sensor's crown end (low x) at the top of the
        // screen, so the mapped guide spans most of the portrait height.
        assertTrue(
            "guide should span the mapped body",
            guide.bottom.y - guide.top.y > 200f,
        )
    }

    // ---- helpers ----------------------------------------------------------

    private fun landmark(
        name: LandmarkName,
        x: Float,
        y: Float,
        likelihood: Float = 1f,
    ) = MappedLandmark(name = name, x = x, y = y, z = 0f, likelihood = likelihood)

    private fun points(vararg pairs: Pair<LandmarkName, Px>): Map<LandmarkName, Px> =
        pairs.toMap()
}
