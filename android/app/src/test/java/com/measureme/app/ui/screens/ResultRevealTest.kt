package com.measureme.app.ui.screens

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * The hero reading counts up to the measured value. The mapping is pure math,
 * so it is tested here rather than through a Compose UI test.
 */
class ResultRevealTest {

    @Test
    fun `no progress shows zero`() {
        assertEquals(0, countUpCm(targetCm = 175, progress = 0f))
    }

    @Test
    fun `full progress shows the exact measurement`() {
        assertEquals(175, countUpCm(targetCm = 175, progress = 1f))
    }

    @Test
    fun `past the end never overshoots the measurement`() {
        assertEquals(175, countUpCm(targetCm = 175, progress = 1.4f))
    }

    @Test
    fun `halfway rounds to the nearest centimetre`() {
        // 175 * 0.5 = 87.5, which must land on 88 rather than truncating to 87.
        assertEquals(88, countUpCm(targetCm = 175, progress = 0.5f))
    }

    @Test
    fun `the reveal is monotonic so digits never tick backwards`() {
        var previous = 0
        for (step in 0..100) {
            val shown = countUpCm(targetCm = 183, progress = step / 100f)
            assertTrue("ticked down at step $step: $shown after $previous", shown >= previous)
            assertTrue("overshot at step $step: $shown", shown <= 183)
            previous = shown
        }
        assertEquals(183, previous)
    }

    @Test
    fun `a nonsense progress holds at zero instead of drawing garbage`() {
        assertEquals(0, countUpCm(targetCm = 170, progress = Float.NaN))
        assertEquals(0, countUpCm(targetCm = 170, progress = -0.5f))
    }

    @Test
    fun `no measurement shows zero`() {
        assertEquals(0, countUpCm(targetCm = 0, progress = 1f))
    }
}
