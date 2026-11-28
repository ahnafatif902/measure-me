package com.measureme.app.capture

import com.measureme.app.pipeline.Px
import com.measureme.app.pipeline.WallCalibration
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * The live shutter gate and its lock machine, on the JVM.
 *
 * This is the regression suite for B1, "the impossible lock": the old
 * co-planarity check compared the projected area against
 * `((short + long) / 2)² × √2` and therefore rejected a perfectly
 * fronto-parallel A4 (its area is ~71 % of that expectation). These tests run
 * the real gate end to end, so they fail if that model ever comes back.
 */
class PreviewRefGateTest {

    private val frameWidth = 640
    private val frameHeight = 480
    private val rotation = 90

    /** An axis-aligned sheet centred in the analysis frame. */
    private fun sheet(
        widthPx: Float = 100f,
        heightPx: Float = 141.42f,
        cx: Float = 320f,
        cy: Float = 240f,
    ): List<Px> {
        val hw = widthPx / 2f
        val hh = heightPx / 2f
        return listOf(
            Px(cx - hw, cy - hh),
            Px(cx + hw, cy - hh),
            Px(cx + hw, cy + hh),
            Px(cx - hw, cy + hh),
        )
    }

    private fun classify(quad: List<Px>?): RefVerdict =
        classifyRefQuad(quad, frameWidth, frameHeight, rotation)

    // ------------------------------------------------------------------
    // B1: a perfect A4 must pass the gate and lock
    // ------------------------------------------------------------------

    @Test
    fun `a perfect fronto-parallel A4 passes the lock gate`() {
        val verdict = classify(sheet())

        assertTrue("expected a hit, got $verdict", verdict is RefVerdict.Hit)
    }

    @Test
    fun `a perfect fronto-parallel A4 locks after three passing frames`() {
        val quad = sheet()
        val lock = RefLockState()

        repeat(2) { lock.onVerdict(classify(quad)) }
        assertTrue(
            "two frames must not arm the shutter, got ${lock.current}",
            lock.current is RefState.Searching,
        )

        lock.onVerdict(classify(quad))
        val locked = lock.current as RefState.Locked
        assertEquals(quad, locked.quadPx)
        assertEquals(frameWidth, locked.analysisWidth)
        assertEquals(frameHeight, locked.analysisHeight)
        assertEquals(rotation, locked.rotationDeg)
    }

    @Test
    fun `the gate is invariant to corner order`() {
        val verdict = classify(sheet().reversed())

        assertTrue("expected a hit, got $verdict", verdict is RefVerdict.Hit)
    }

    @Test
    fun `a landscape A4 locks without being turned upright`() {
        val verdict = classify(sheet(widthPx = 141.42f, heightPx = 100f))

        assertTrue("expected a hit, got $verdict", verdict is RefVerdict.Hit)
    }

    // ------------------------------------------------------------------
    // The replacement co-planarity check
    // ------------------------------------------------------------------

    @Test
    fun `a yawed A4 is rejected as tilted`() {
        // Long edges 105 px and 125 px → acos(105 / 125) ≈ 33° of yaw,
        // well outside the 15° band. The A4 ratio and size still pass, so
        // TILTED is the only reason this frame can fail.
        val quad = listOf(
            Px(150f, 97.5f),
            Px(240f, 87.5f),
            Px(240f, 212.5f),
            Px(150f, 202.5f),
        )

        assertEquals(
            RefVerdict.Weak(RefState.WeakReason.TILTED),
            classify(quad),
        )
    }

    @Test
    fun `the lock survives one weak frame and drops on the second`() {
        val lock = RefLockState()
        repeat(3) { lock.onVerdict(classify(sheet())) }
        assertTrue(lock.current is RefState.Locked)

        val tilted = listOf(
            Px(150f, 97.5f),
            Px(240f, 87.5f),
            Px(240f, 212.5f),
            Px(150f, 202.5f),
        )

        lock.onVerdict(classify(tilted))
        assertTrue(
            "one noisy frame must not drop a lock, got ${lock.current}",
            lock.current is RefState.Locked,
        )

        lock.onVerdict(classify(tilted))
        assertEquals(
            RefState.Weak(RefState.WeakReason.TILTED),
            lock.current,
        )
    }

    @Test
    fun `a passing frame between weak frames keeps the lock`() {
        val lock = RefLockState()
        repeat(3) { lock.onVerdict(classify(sheet())) }

        val tilted = listOf(
            Px(150f, 97.5f),
            Px(240f, 87.5f),
            Px(240f, 212.5f),
            Px(150f, 202.5f),
        )

        lock.onVerdict(classify(tilted))
        lock.onVerdict(classify(sheet()))
        lock.onVerdict(classify(tilted))

        assertTrue(
            "failures must be consecutive to unlock, got ${lock.current}",
            lock.current is RefState.Locked,
        )
    }

    // ------------------------------------------------------------------
    // The other gates still do their jobs
    // ------------------------------------------------------------------

    @Test
    fun `a square is rejected as not A4`() {
        assertEquals(
            RefVerdict.Weak(RefState.WeakReason.NOT_A4),
            classify(sheet(widthPx = 100f, heightPx = 100f)),
        )
    }

    @Test
    fun `a sheet too small to divide by is rejected`() {
        // Sized from the calibrated floor rather than hard-coded, so this test
        // keeps testing the behaviour (below the floor → too small) instead of
        // a number that moves when the floor is retuned. 90 % of the minimum
        // edge fraction is genuinely too small, and the √2 ratio keeps shape
        // out of it — the shape tests live above.
        val tooSmall = (frameWidth * WallCalibration.current.minSheetWidthFraction * 0.9).toFloat()
        assertEquals(
            RefVerdict.Weak(RefState.WeakReason.TOO_SMALL),
            classify(sheet(widthPx = tooSmall, heightPx = tooSmall * 1.41421f)),
        )
    }

    @Test
    fun `a sheet looming too large is rejected`() {
        assertEquals(
            RefVerdict.Weak(RefState.WeakReason.TOO_LARGE),
            classify(sheet(widthPx = 250f, heightPx = 353.55f)),
        )
    }

    @Test
    fun `no quad is a miss`() {
        assertEquals(RefVerdict.Miss, classify(null))
    }
}
