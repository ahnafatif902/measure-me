package com.measureme.app.pipeline

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.cos
import kotlin.math.sin

/**
 * Document-check geometry ([ReferenceGeometry]) on synthetic quads — no
 * emulator, no OpenCV: the gate is pure math.
 *
 * The sheet is a ruler in ANY orientation: the shorter projected edge pair is
 * always the 21 cm side, so there is no "sideways" rejection to test.
 */
class ReferenceGeometryWallTest {

    // ------------------------------------------------------------------
    // Helpers
    // ------------------------------------------------------------------

    /**
     * A w×h rectangle centred at (cx, cy), rotated in-plane by [tiltDeg]
     * (clockwise in y-down image coords). Any cyclic corner order works —
     * the gate re-sorts defensively.
     */
    private fun rectangle(
        cx: Float,
        cy: Float,
        w: Float,
        h: Float,
        tiltDeg: Double = 0.0,
    ): List<Px> {
        val hw = w / 2f // horizontal side when upright
        val hh = h / 2f // vertical side when upright
        val horizontal = Math.toRadians(tiltDeg)        // 0° = +x
        val vertical = Math.toRadians(tiltDeg + 90.0)   // 90° = +y (down)
        val ax = cos(vertical).toFloat(); val ay = sin(vertical).toFloat()
        val bx = cos(horizontal).toFloat(); val by = sin(horizontal).toFloat()
        return listOf(
            Px(cx + ax * hh + bx * hw, cy + ay * hh + by * hw),
            Px(cx - ax * hh + bx * hw, cy - ay * hh + by * hw),
            Px(cx - ax * hh - bx * hw, cy - ay * hh - by * hw),
            Px(cx + ax * hh - bx * hw, cy + ay * hh - by * hw),
        )
    }

    // ------------------------------------------------------------------
    // The fronto-parallel A4
    // ------------------------------------------------------------------

    @Test
    fun `fronto-parallel portrait A4 returns the two edge-pair lengths`() {
        val quad = rectangle(cx = 300f, cy = 400f, w = 100f, h = 141.42f)

        val wall = ReferenceGeometry.validateWall(quad)

        assertTrue(wall is WallCheck.Ok)
        wall as WallCheck.Ok
        assertEquals(100.0, wall.shortEdgePx, 0.01)
        assertEquals(141.42, wall.longEdgePx, 0.01)
    }

    @Test
    fun `a landscape A4 is accepted without changing the 21 cm ruler`() {
        // Same sheet, long side horizontal: the shorter pair is still the
        // 21 cm pair, so orientation is irrelevant.
        val wall = ReferenceGeometry.validateWall(
            rectangle(300f, 400f, 141.42f, 100f),
        )

        assertTrue(wall is WallCheck.Ok)
        wall as WallCheck.Ok
        assertEquals(100.0, wall.shortEdgePx, 0.01)
        assertEquals(141.42, wall.longEdgePx, 0.01)
    }

    @Test
    fun `scrambled corner order changes nothing`() {
        val wall = ReferenceGeometry.validateWall(
            rectangle(300f, 400f, 100f, 141.42f).reversed(),
        )

        assertTrue(wall is WallCheck.Ok)
        assertEquals(100.0, (wall as WallCheck.Ok).shortEdgePx, 0.01)
    }

    // ------------------------------------------------------------------
    // Orientation is not a gate
    // ------------------------------------------------------------------

    @Test
    fun `every in-plane roll is accepted`() {
        listOf(0.0, 39.0, 41.0, 90.0, 135.0).forEach { tilt ->
            val wall = ReferenceGeometry.validateWall(
                rectangle(300f, 400f, 100f, 141.42f, tiltDeg = tilt),
            )

            assertTrue("roll=$tilt was $wall", wall is WallCheck.Ok)
            assertEquals(
                "roll=$tilt",
                100.0,
                (wall as WallCheck.Ok).shortEdgePx,
                0.05,
            )
        }
    }

    // ------------------------------------------------------------------
    // The A4 ratio gate
    // ------------------------------------------------------------------

    @Test
    fun `a square is not an A4 sheet`() {
        val quad = rectangle(300f, 400f, 100f, 100f)

        assertEquals(WallCheck.Reject.NOT_A4, ReferenceGeometry.validateWall(quad))
    }

    @Test
    fun `ratio below the A4 window is not an A4`() {
        val quad = rectangle(300f, 400f, 100f, 118f) // 1.18 < 1.20

        assertEquals(WallCheck.Reject.NOT_A4, ReferenceGeometry.validateWall(quad))
    }

    @Test
    fun `a 1 point 62 sheet is inside the window`() {
        val quad = rectangle(300f, 400f, 100f, 162f)

        assertTrue(ReferenceGeometry.validateWall(quad) is WallCheck.Ok)
    }

    @Test
    fun `ratio above the A4 window is not an A4`() {
        val quad = rectangle(300f, 400f, 100f, 260f) // 2.6 > 1.65

        assertEquals(WallCheck.Reject.NOT_A4, ReferenceGeometry.validateWall(quad))
    }

    @Test
    fun `A4 and A5 canonical aspect ratios pass their selected gates`() {
        val a4 = rectangle(300f, 400f, 100f, 141.42f)
        val a5 = rectangle(300f, 400f, 100f, 141.89f)

        assertTrue(ReferenceGeometry.validateReference(a4, ReferenceObject.A4_SHEET) is WallCheck.Ok)
        assertTrue(ReferenceGeometry.validateReference(a5, ReferenceObject.NOTEBOOK_A5) is WallCheck.Ok)
    }

    @Test
    fun `wallet shapes from 1 point 1 through 1 point 6 pass while paper rejects wallet shape`() {
        val thinWallet = rectangle(300f, 400f, 100f, 110f)
        val wideWallet = rectangle(300f, 400f, 100f, 160f)

        assertTrue(ReferenceGeometry.validateReference(thinWallet, ReferenceObject.WALLET) is WallCheck.Ok)
        assertTrue(ReferenceGeometry.validateReference(wideWallet, ReferenceObject.WALLET) is WallCheck.Ok)
        assertEquals(WallCheck.Reject.NOT_A4, ReferenceGeometry.validateWall(thinWallet))
    }

    // ------------------------------------------------------------------
    // Scale-free tilt estimate
    // ------------------------------------------------------------------

    @Test
    fun `a perfect fronto-parallel A4 has zero yaw and pitch`() {
        val tilt = ReferenceGeometry.measureTilt(
            rectangle(300f, 400f, 100f, 141.42f),
        )

        assertNotNull(tilt)
        tilt!!
        assertEquals(0.0, tilt.yawDeg, 0.01)
        assertEquals(0.0, tilt.pitchDeg, 0.01)
        assertEquals(0.0, tilt.worstDeg, 0.01)
    }

    @Test
    fun `differential long-edge foreshortening reads as yaw`() {
        // Same A4 loop, right long edge 125 px against the left edge's 105 px:
        // acos(105 / 125) ≈ 32.9°, far outside the 15° band.
        val quad = listOf(
            Px(150f, 97.5f),
            Px(240f, 87.5f),
            Px(240f, 212.5f),
            Px(150f, 202.5f),
        )

        val tilt = ReferenceGeometry.measureTilt(quad)

        assertNotNull(tilt)
        assertEquals(32.9, tilt!!.yawDeg, 0.5)
        assertTrue(tilt.pitchDeg < 1.0)
    }

    @Test
    fun `differential short-edge foreshortening reads as pitch`() {
        // Long pair is exactly 120 px on both sides; the short pair is
        // 81.4 px against 101.4 px → acos(0.803) ≈ 36.6° of pitch.
        val quad = listOf(
            Px(100f, 100f),
            Px(180f, 85f),
            Px(200f, 203.32f),
            Px(100f, 220f),
        )

        val tilt = ReferenceGeometry.measureTilt(quad)

        assertNotNull(tilt)
        assertEquals(36.6, tilt!!.pitchDeg, 1.0)
        assertTrue(tilt.yawDeg < 1.0)
    }

    @Test
    fun `a degenerate quad has no tilt estimate`() {
        assertEquals(
            null,
            ReferenceGeometry.measureTilt(
                listOf(Px(0f, 0f), Px(50f, 0f), Px(0f, 0f), Px(0f, 50f)),
            ),
        )
    }

    // ------------------------------------------------------------------
    // Degenerate input
    // ------------------------------------------------------------------

    @Test
    fun `a quad with a zero-length edge is degenerate`() {
        val quad = listOf(Px(0f, 0f), Px(50f, 0f), Px(0f, 0f), Px(0f, 50f))

        assertEquals(WallCheck.Reject.DEGENERATE, ReferenceGeometry.validateWall(quad))
    }

    @Test
    fun `fewer than four corners is degenerate`() {
        assertEquals(
            WallCheck.Reject.DEGENERATE,
            ReferenceGeometry.validateWall(listOf(Px(0f, 0f), Px(50f, 0f), Px(50f, 70f))),
        )
    }

    // ------------------------------------------------------------------
    // The strict still-photo gate never returns a substitute
    // ------------------------------------------------------------------

    @Test
    fun `strict solve accepts a portrait A4`() {
        val wall = ReferenceGeometry.solveWall(
            rectangle(300f, 400f, 100f, 141.42f),
        )

        assertEquals(100.0, wall.shortEdgePx, 0.01)
        assertEquals(141.42, wall.longEdgePx, 0.01)
    }

    @Test
    fun `strict solve accepts a landscape A4`() {
        val wall = ReferenceGeometry.solveWall(
            rectangle(300f, 400f, 141.42f, 100f),
        )

        assertEquals(100.0, wall.shortEdgePx, 0.01)
    }

    @Test
    fun `strict solve throws the typed not-A4 rejection`() {
        val thrown = runCatching {
            ReferenceGeometry.solveWall(rectangle(300f, 400f, 100f, 260f))
        }.exceptionOrNull()

        assertTrue(thrown is MeasureMeException.WallCheckRejected)
        assertEquals(
            WallReject.NOT_A4,
            (thrown as MeasureMeException.WallCheckRejected).rejection,
        )
    }
}
