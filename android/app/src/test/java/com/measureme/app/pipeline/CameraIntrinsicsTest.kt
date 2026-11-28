package com.measureme.app.pipeline

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Camera2 calibration mapping: intrinsics arrive in sensor-active-array
 * coordinates, while the pipeline analyses a downscaled, upright bitmap.
 */
class CameraIntrinsicsTest {

    private val landscape = CameraIntrinsics(
        fx = 3200.0,
        fy = 3200.0,
        cx = 2000.0,
        cy = 1500.0,
        skew = 0.0,
        k1 = 0.12,
        k2 = -0.08,
        p1 = 0.001,
        p2 = -0.002,
        k3 = 0.01,
        referenceWidth = 4000,
        referenceHeight = 3000,
    )

    private val portrait = CameraIntrinsics(
        fx = 3000.0,
        fy = 3000.0,
        cx = 1500.0,
        cy = 2000.0,
        skew = 0.0,
        k1 = 0.0,
        k2 = 0.0,
        p1 = 0.0,
        p2 = 0.0,
        k3 = 0.0,
        referenceWidth = 3000,
        referenceHeight = 4000,
    )

    @Test
    fun `rotation zero only scales the sensor intrinsics`() {
        val frame = landscape.forFrame(width = 2000, height = 1500, rotationDegrees = 0)!!

        assertEquals(1600.0, frame.fx, 1e-9)
        assertEquals(1600.0, frame.fy, 1e-9)
        assertEquals(1000.0, frame.cx, 1e-9)
        assertEquals(750.0, frame.cy, 1e-9)
        assertEquals(2000, frame.referenceWidth)
        assertEquals(1500, frame.referenceHeight)
    }

    @Test
    fun `a 90 degree frame swaps the axes`() {
        val frame = landscape.forFrame(width = 1500, height = 2000, rotationDegrees = 90)!!

        assertEquals(1600.0, frame.fx, 1e-9)
        assertEquals(1600.0, frame.fy, 1e-9)
        // (x, y) → (sensorHeight − 1 − y, x), at half scale.
        assertEquals(749.0, frame.cx, 1e-9)
        assertEquals(1000.0, frame.cy, 1e-9)
        assertEquals(1500, frame.referenceWidth)
        assertEquals(2000, frame.referenceHeight)
    }

    @Test
    fun `a 180 degree frame mirrors both axes`() {
        val frame = portrait.forFrame(width = 1500, height = 2000, rotationDegrees = 180)!!

        assertEquals(1500.0, frame.fx, 1e-9)
        assertEquals(1500.0, frame.fy, 1e-9)
        assertEquals(749.0, frame.cx, 1e-9)
        assertEquals(999.0, frame.cy, 1e-9)
    }

    @Test
    fun `a 270 degree frame swaps the axes the other way`() {
        val frame = landscape.forFrame(width = 1500, height = 2000, rotationDegrees = 270)!!

        assertEquals(1600.0, frame.fx, 1e-9)
        assertEquals(1600.0, frame.fy, 1e-9)
        assertEquals(750.0, frame.cx, 1e-9)
        assertEquals(999.0, frame.cy, 1e-9)
    }

    @Test
    fun `a negative rotation is normalised to its positive equivalent`() {
        val negative = landscape.forFrame(width = 1500, height = 2000, rotationDegrees = -90)!!
        val positive = landscape.forFrame(width = 1500, height = 2000, rotationDegrees = 270)!!

        assertEquals(positive.cx, negative.cx, 0.0)
        assertEquals(positive.cy, negative.cy, 0.0)
    }

    @Test
    fun `distortion coefficients survive scaling and rotation unchanged`() {
        val frame = landscape.forFrame(width = 1500, height = 2000, rotationDegrees = 90)!!

        assertEquals(landscape.k1, frame.k1, 0.0)
        assertEquals(landscape.k2, frame.k2, 0.0)
        assertEquals(landscape.p1, frame.p1, 0.0)
        assertEquals(landscape.p2, frame.p2, 0.0)
        assertEquals(landscape.k3, frame.k3, 0.0)
    }

    @Test
    fun `a zero coefficient set declares no distortion`() {
        assertFalse(portrait.hasDistortion)
        assertTrue(landscape.hasDistortion)
    }

    @Test
    fun `unusable calibration or frames return null instead of guessing`() {
        assertNull(landscape.forFrame(width = 0, height = 1500, rotationDegrees = 0))
        assertNull(landscape.forFrame(width = 2000, height = 1500, rotationDegrees = 45))
        assertNull(landscape.copy(fx = 0.0).forFrame(2000, 1500, 0))
        assertNull(landscape.copy(k2 = Double.NaN).forFrame(2000, 1500, 0))
        assertNull(landscape.copy(referenceWidth = 0).forFrame(2000, 1500, 0))
        assertNull(landscape.copy(cx = 0.0).forFrame(2000, 1500, 0))
    }
}
