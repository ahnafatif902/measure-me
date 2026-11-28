package com.measureme.app.capture

import com.measureme.app.pipeline.Px
import org.junit.Assert.assertEquals
import org.junit.Test

/**
 * The analysis-frame → viewport mapping behind the Wall Check brackets.
 * Hand-derived corner cases: a 90° clockwise turn sends the sensor frame's
 * top-left corner to the upright frame's top-right corner, then FILL_CENTER
 * covers and centre-crops into the viewport.
 */
class QuadMappingTest {

    /** 640×480 sensor frame, quarter-turned upright → 480×640. */
    private val sensorW = 640
    private val sensorH = 480

    @Test
    fun `90 degree turn maps sensor corners onto the upright frame corners`() {
        val view = QuadMapping.mapToViewport(
            listOf(
                Px(0f, 0f), Px(640f, 0f), Px(640f, 480f), Px(0f, 480f), Px(320f, 240f),
            ),
            sensorW, sensorH, rotationDegrees = 90,
            viewWidth = 480f, viewHeight = 640f,
        )

        // Rotating the sensor image clockwise: top-left → top-right,
        // bottom-right → bottom-left of the upright portrait frame.
        assertEquals(Px(480f, 0f), view[0])   // sensor top-left → upright top-right
        assertEquals(Px(480f, 640f), view[1]) // sensor top-right → upright bottom-right
        assertEquals(Px(0f, 640f), view[2])   // sensor bottom-right → upright bottom-left
        assertEquals(Px(0f, 0f), view[3])     // sensor bottom-left → upright top-left
        assertEquals(Px(240f, 320f), view[4]) // centre stays the centre
    }

    @Test
    fun `centre maps to the viewport centre regardless of crop`() {
        // Tall phone viewport: FILL_CENTER upscales and crops left/right.
        val view = QuadMapping.mapToViewport(
            listOf(Px(320f, 240f)),
            sensorW, sensorH, rotationDegrees = 90,
            viewWidth = 480f, viewHeight = 854f,
        )

        assertEquals(240f, view[0].x, 0.01f)
        assertEquals(854f / 2f, view[0].y, 0.5f)
    }

    @Test
    fun `cover scaling fills the viewport exactly`() {
        // Viewport half the upright frame in both axes: pure 0.5 scale.
        val view = QuadMapping.mapToViewport(
            listOf(Px(0f, 0f), Px(640f, 480f)),
            sensorW, sensorH, rotationDegrees = 90,
            viewWidth = 240f, viewHeight = 320f,
        )

        assertEquals(Px(240f, 0f), view[0])
        assertEquals(Px(0f, 320f), view[1])
    }

    @Test
    fun `no rotation keeps the frame axes`() {
        val view = QuadMapping.mapToViewport(
            listOf(Px(0f, 0f), Px(640f, 480f)),
            sensorW, sensorH, rotationDegrees = 0,
            viewWidth = 640f, viewHeight = 480f,
        )

        assertEquals(Px(0f, 0f), view[0])
        assertEquals(Px(640f, 480f), view[1])
    }

    @Test
    fun `180 degree turn runs through the centre`() {
        val view = QuadMapping.mapToViewport(
            listOf(Px(0f, 0f)),
            sensorW, sensorH, rotationDegrees = 180,
            viewWidth = 640f, viewHeight = 480f,
        )

        assertEquals(Px(640f, 480f), view[0])
    }

    @Test
    fun `270 degree turn mirrors the 90 case`() {
        val view = QuadMapping.mapToViewport(
            listOf(Px(0f, 0f), Px(640f, 480f)),
            sensorW, sensorH, rotationDegrees = 270,
            viewWidth = 480f, viewHeight = 640f,
        )

        // cw 270 = ccw 90: sensor top-left → upright bottom-left.
        assertEquals(Px(0f, 640f), view[0])
        assertEquals(Px(480f, 0f), view[1])
    }
}
