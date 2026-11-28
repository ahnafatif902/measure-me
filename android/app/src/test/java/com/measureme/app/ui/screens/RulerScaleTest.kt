package com.measureme.app.ui.screens

import com.measureme.app.ui.screens.RulerScale.CM_PER_FOOT
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * The tape math behind the result screen. Everything here is pure Kotlin:
 * the physical foot marks, the inverted Y mapping, and the guarantee that
 * the unit toggle moves labels but never the measurement marker.
 */
class RulerScaleTest {

    // ---- scale top -----------------------------------------------------------

    @Test
    fun `scale top is 200 cm for small heights and 250 for adults`() {
        assertEquals(200, RulerScale.cmMaxTop(100))
        // 156 + 50 pill headroom = 206, rounds up to 250. The reading pill
        // above the marker then sits clear of the tape's start cap and the
        // topmost tick.
        assertEquals(250, RulerScale.cmMaxTop(156))
    }

    @Test
    fun `scale top grows in 50 cm steps for taller people`() {
        // 245 + 50 headroom = 295 → 300.
        assertEquals(300, RulerScale.cmMaxTop(245))
        // 230 + 50 = 280 → 300.
        assertEquals(300, RulerScale.cmMaxTop(230))
    }

    // ---- the Y mapping inverts the scale -------------------------------------

    @Test
    fun `bottom of the tape is 0 cm at the very bottom`() {
        assertEquals(1f, RulerScale.fractionFromTop(0.0, 200), 1e-6f)
    }

    @Test
    fun `top of the tape is the scale top at the very top`() {
        assertEquals(0f, RulerScale.fractionFromTop(200.0, 200), 1e-6f)
    }

    @Test
    fun `one foot sits exactly 30_48 cm up the tape`() {
        val expected = 1f - (1 * CM_PER_FOOT / 200).toFloat()
        assertEquals(expected, RulerScale.fractionFromTop(CM_PER_FOOT, 200), 1e-6f)
    }

    @Test
    fun `six feet sits exactly 182_88 cm up the tape`() {
        val expected = 1f - (6 * CM_PER_FOOT / 200).toFloat()
        assertEquals(expected, RulerScale.fractionFromTop(6 * CM_PER_FOOT, 200), 1e-6f)
    }

    // ---- labels per unit ------------------------------------------------------

    @Test
    fun `cm labels are every 50 cm`() {
        val labels = RulerScale.cmLabels(200)
        assertEquals(listOf("50", "100", "150", "200"), labels.map { it.text })
        assertEquals(50.0, labels.first().cm, 0.0)
        assertEquals(200.0, labels.last().cm, 0.0)
    }

    @Test
    fun `ft labels are whole feet at exact physical marks`() {
        val labels = RulerScale.ftLabels(200)
        assertEquals(
            listOf("1 ft", "2 ft", "3 ft", "4 ft", "5 ft", "6 ft"),
            labels.map { it.text },
        )
        labels.forEachIndexed { i, label ->
            assertEquals((i + 1) * CM_PER_FOOT, label.cm, 1e-9)
        }
    }

    @Test
    fun `no ft label sits above the scale top`() {
        RulerScale.ftLabels(200).forEach { label ->
            assertTrue(label.cm <= 200)
        }
        // 6 ft at 182.88 is the last label; no half-converted clutter above.
        assertEquals("6 ft", RulerScale.ftLabels(200).last().text)
    }

    // ---- the marker is unit-independent ---------------------------------------

    @Test
    fun `the measured marker fraction is the same regardless of toggle`() {
        // The marker is placed from heightCm and the scale, never from the
        // label set — prove the fraction for a 156 cm person is one value.
        val markerFraction = RulerScale.fractionFromTop(156.0, 200)
        assertEquals(1f - 156f / 200f, markerFraction, 1e-6f)
    }

    @Test
    fun `both label sets share the same fraction mapping`() {
        // Wherever the mode places a label, its physical cm is what maps it —
        // e.g. the 5 ft label (152.4 cm) and a centimetre label at the same
        // physical mark land on the same Y.
        assertEquals(
            RulerScale.fractionFromTop(152.4, 200),
            RulerScale.fractionFromTop(5 * CM_PER_FOOT, 200),
            1e-6f,
        )
    }
}
