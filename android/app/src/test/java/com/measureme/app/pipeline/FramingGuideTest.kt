package com.measureme.app.pipeline

import org.junit.Assert.assertEquals
import org.junit.Test

/** The 55–85 % vertical fill rule and its three hints. */
class FramingGuideTest {

    @Test
    fun `the sweet spot is 55 to 85 percent inclusive`() {
        assertEquals(FramingState.GOOD, FramingGuide.evaluate(0.55))
        assertEquals(FramingState.GOOD, FramingGuide.evaluate(0.70))
        assertEquals(FramingState.GOOD, FramingGuide.evaluate(0.85))
    }

    @Test
    fun `below the band asks for a closer frame`() {
        assertEquals(FramingState.TOO_FAR, FramingGuide.evaluate(0.54))
        assertEquals(FramingState.TOO_FAR, FramingGuide.evaluate(0.0))
        assertEquals(FramingState.TOO_FAR, FramingGuide.evaluate(Double.NaN))
        assertEquals("A little closer. Fill the frame.", FramingState.TOO_FAR.hint)
    }

    @Test
    fun `above the band asks the user to step back`() {
        assertEquals(FramingState.TOO_CLOSE, FramingGuide.evaluate(0.86))
        assertEquals(FramingState.TOO_CLOSE, FramingGuide.evaluate(1.20))
        assertEquals("Step back until your head and feet fit.", FramingState.TOO_CLOSE.hint)
    }

    @Test
    fun `a person in the sweet spot is told to hold still`() {
        assertEquals("Good. Hold still.", FramingState.GOOD.hint)
    }

    @Test
    fun `pixel anchors convert to the fill fraction`() {
        assertEquals(0.70, FramingGuide.fillFraction(100f, 800f, 1000), 1e-9)
        assertEquals(0.0, FramingGuide.fillFraction(0f, 0f, 0), 0.0)
    }
}
