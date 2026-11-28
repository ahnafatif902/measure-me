package com.measureme.app.pipeline

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Test

class WallPoseTest {

    @Test
    fun `out of frame ankle is ignored in favor of visible knee`() {
        val pose = listOf(
            landmark(LandmarkName.LEFT_EYE, 190f, 94f),
            landmark(LandmarkName.RIGHT_EYE, 210f, 94f),
            landmark(LandmarkName.NOSE, 200f, 144f),
            landmark(LandmarkName.LEFT_MOUTH, 192f, 168f),
            landmark(LandmarkName.RIGHT_MOUTH, 208f, 168f),
            landmark(LandmarkName.LEFT_KNEE, 220f, 850f),
            // Occluded-foot prediction beyond the 1000px image boundary.
            landmark(LandmarkName.LEFT_ANKLE, 220f, 1050f),
        )

        val span = WallPose.measure(pose, imageW = 400, imageH = 1000)

        assertNotNull(span)
        assertEquals(850f, span!!.feet.y, 0.01f)
    }

    private fun landmark(name: LandmarkName, x: Float, y: Float) =
        MappedLandmark(name = name, x = x, y = y, z = 0f, likelihood = 1f)
}
