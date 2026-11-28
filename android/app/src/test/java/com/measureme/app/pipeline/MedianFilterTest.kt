package com.measureme.app.pipeline

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

/** Phase 2 multi-frame aggregation: a median, not a mean. */
class MedianFilterTest {

    @Test
    fun `odd counts return the middle value`() {
        assertEquals(5.0, MedianFilter.of(listOf(9.0, 1.0, 5.0, 3.0, 7.0))!!, 1e-9)
    }

    @Test
    fun `even counts average the two middle values`() {
        assertEquals(2.5, MedianFilter.of(listOf(4.0, 1.0, 3.0, 2.0))!!, 1e-9)
    }

    @Test
    fun `one bad frame cannot move the median`() {
        // A mean would read 200.8; the median ignores the 1000 px outlier.
        val clean = listOf(800.0, 801.0, 802.0, 803.0, 1000.0)
        assertEquals(802.0, MedianFilter.of(clean)!!, 1e-9)
    }

    @Test
    fun `non-finite samples are discarded before sorting`() {
        val values = listOf(Double.NaN, 10.0, Double.POSITIVE_INFINITY, 12.0)
        assertEquals(11.0, MedianFilter.of(values)!!, 1e-9)
    }

    @Test
    fun `an empty or wholly non-finite list has no median`() {
        assertNull(MedianFilter.of(emptyList()))
        assertNull(MedianFilter.of(listOf(Double.NaN, Double.NEGATIVE_INFINITY)))
    }

    @Test
    fun `integer medians round half up`() {
        assertEquals(3, MedianFilter.ofInt(listOf(5, 1, 3)))
        assertEquals(21, MedianFilter.ofInt(listOf(21, 20)))
        assertEquals(2, MedianFilter.ofInt(listOf(1, 2)))
        assertNull(MedianFilter.ofInt(emptyList()))
    }
}
