package com.measureme.app.ui.screens

import kotlin.math.roundToInt

/**
 * The hero reading, part-way through its reveal.
 *
 * The result screen animates one 0–1 progress value that drives both the ruler
 * needle and this function, so the digits and the needle arrive on the same
 * frame instead of the number appearing a beat early. Pure math, no Compose, so
 * [ResultRevealTest] covers it without a UI test.
 *
 * @param targetCm the measured height the reveal is heading for.
 * @param progress 0 before the reveal starts, 1 when it has settled.
 * @return centimetres to draw right now: always within `0..targetCm`, and
 *   monotonic in [progress] so the digits never tick backwards.
 */
internal fun countUpCm(targetCm: Int, progress: Float): Int {
    if (targetCm <= 0) return 0
    if (!progress.isFinite() || progress <= 0f) return 0
    if (progress >= 1f) return targetCm
    return (targetCm * progress).roundToInt()
}
