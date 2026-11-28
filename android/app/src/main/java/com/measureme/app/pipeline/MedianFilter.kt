package com.measureme.app.pipeline

/**
 * Phase 2 multi-frame smoothing.
 *
 * A median is deliberately used instead of a mean: one bad frame out of five
 * (a blink, a shadow, a false sheet corner) moves the mean but cannot move the
 * middle value. Non-finite samples are discarded before sorting, so a broken
 * detector run cannot poison the aggregate.
 */
object MedianFilter {

    /** Median of the finite values, or null when none are usable. */
    fun of(values: Iterable<Double>): Double? {
        val sorted = values.filter { it.isFinite() }.sorted()
        if (sorted.isEmpty()) return null
        val middle = sorted.size / 2
        return if (sorted.size % 2 == 1) {
            sorted[middle]
        } else {
            (sorted[middle - 1] + sorted[middle]) / 2.0
        }
    }

    /** Integer median, rounded half-up (e.g. 20 and 21 → 21). */
    fun ofInt(values: Iterable<Int>): Int? {
        val sorted = values.sorted()
        if (sorted.isEmpty()) return null
        val middle = sorted.size / 2
        return if (sorted.size % 2 == 1) {
            sorted[middle]
        } else {
            ((sorted[middle - 1].toLong() + sorted[middle].toLong() + 1L) / 2L).toInt()
        }
    }
}
