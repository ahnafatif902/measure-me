package com.measureme.app.pipeline

import kotlin.math.abs
import kotlin.math.ceil
import kotlin.math.roundToInt

/**
 * How flat the reference sheet reads, graded from its projected long/short
 * aspect ratio.
 *
 * This replaces the old binary "is it an A4" test: a slightly bent sheet is
 * still measurable, it just buys a wider interval, and only a sheet curling
 * enough to make the 21 cm ruler meaningless is refused.
 */
enum class PaperQuality(
    /** Multiplier applied to the displayed error margin. */
    val marginMultiplier: Double,
    /** Copy shown on the result card, or null when no warning is due. */
    val warning: String?,
) {
    /** 1.40–1.43: the sheet is flat, no extra warning. */
    GOOD(marginMultiplier = 1.0, warning = null),

    /** 1.35–1.40: slightly bent; the math runs under a 1.5× margin. */
    SOFT(
        marginMultiplier = 1.5,
        warning = "The sheet was a little bent, so your range is wider. " +
            "Flatter paper gives you a tighter one.",
    ),

    /** Outside 1.35–1.43: too curled to be a fair reading. */
    HARD(marginMultiplier = 1.0, warning = null);

    /** True when the sheet must be refused instead of measured. */
    val blocksMeasurement: Boolean get() = this == HARD
}

/**
 * The paper check as one 0..100 score instead of a boolean.
 *
 * Score bands line up exactly with [PaperQuality]:
 *  - 86–100 → [PaperQuality.GOOD] (ratio 1.40–1.43)
 *  - 55–85  → [PaperQuality.SOFT] (ratio 1.35–1.40)
 *  - 0–54   → [PaperQuality.HARD] (outside 1.35–1.43)
 *
 * A curled sheet reads LOW: folding the long edges toward the camera shortens
 * the projected long side, so the ratio falls. Real wallets are a different
 * object, not a curled A4, so shapes below [SHEET_MIN_RATIO] keep the
 * classifier's own handling instead of being refused as curl.
 *
 * Pure Kotlin: the still path and the live camera gate share one truth.
 */
object PaperCheck {

    /** Ratio band that needs no warning at all. */
    const val GOOD_MIN_RATIO = 1.40
    const val GOOD_MAX_RATIO = 1.43

    /** Lower edge of the still-measurable band. */
    const val SOFT_MIN_RATIO = 1.35

    /** A4 long/short, 297 mm / 210 mm. */
    const val A4_LONG_SHORT_RATIO = 1.41421356

    /**
     * Ratios below this are not a curled A4, they are the wallet/A5 family
     * the detector also supports, and their own validator decides.
     */
    const val SHEET_MIN_RATIO = 1.30

    /** Tier for one projected aspect ratio. */
    fun tier(ratio: Double): PaperQuality = when {
        !ratio.isFinite() -> PaperQuality.HARD
        ratio in GOOD_MIN_RATIO..GOOD_MAX_RATIO -> PaperQuality.GOOD
        ratio >= SOFT_MIN_RATIO && ratio < GOOD_MIN_RATIO -> PaperQuality.SOFT
        else -> PaperQuality.HARD
    }

    /**
     * Tier for a detected reference. Below [SHEET_MIN_RATIO] the shape is a
     * wallet/A5, not a curled A4, so it is left to the width classifier.
     */
    fun forDetectedSheet(ratio: Double): PaperQuality =
        if (ratio.isFinite() && ratio >= SHEET_MIN_RATIO) tier(ratio) else PaperQuality.GOOD

    /**
     * The 0..100 score. Monotone inside each band and continuous at the
     * bounds, so a smoother sheet always scores higher.
     */
    fun score(ratio: Double): Int = when (tier(ratio)) {
        PaperQuality.GOOD ->
            (100.0 - abs(ratio - A4_LONG_SHORT_RATIO) /
                (GOOD_MAX_RATIO - A4_LONG_SHORT_RATIO) * 14.0)
                .roundToInt().coerceIn(86, 100)

        PaperQuality.SOFT ->
            (55.0 + (ratio - SOFT_MIN_RATIO) / (GOOD_MIN_RATIO - SOFT_MIN_RATIO) * 30.0)
                .roundToInt().coerceIn(55, 85)

        PaperQuality.HARD -> {
            val distance = if (ratio < SOFT_MIN_RATIO) {
                SOFT_MIN_RATIO - ratio
            } else {
                ratio - GOOD_MAX_RATIO
            }
            (40.0 - distance * 400.0).roundToInt().coerceIn(0, 54)
        }
    }

    /** The displayed margin after the paper tier's multiplier, in whole cm. */
    fun widenedMargin(marginCm: Int, quality: PaperQuality): Int {
        if (quality != PaperQuality.SOFT) return marginCm
        return ceil(marginCm * quality.marginMultiplier).toInt().coerceAtLeast(marginCm)
    }
}
